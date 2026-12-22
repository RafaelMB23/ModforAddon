package com.example.engine.ai

import android.util.Log
import com.example.domain.model.AnalysisReport
import com.google.firebase.Firebase
import com.google.firebase.ai.GenerativeModel
import com.google.firebase.ai.ai
import com.google.firebase.ai.type.QuotaExceededException
import com.google.firebase.ai.type.RequestTimeoutException
import com.google.firebase.ai.type.Schema
import com.google.firebase.ai.type.ServerException
import com.google.firebase.ai.type.ThinkingLevel
import com.google.firebase.ai.type.content
import com.google.firebase.ai.type.generationConfig
import com.google.firebase.ai.type.thinkingConfig
import kotlinx.coroutines.CancellationException
import kotlinx.coroutines.TimeoutCancellationException
import kotlinx.coroutines.currentCoroutineContext
import kotlinx.coroutines.ensureActive
import kotlinx.coroutines.withTimeout
import org.json.JSONObject

private const val TAG = "AiModInterpreter"
private const val PRIMARY_TIMEOUT_MS = 25_000L
private const val FALLBACK_TIMEOUT_MS = 35_000L

private val TRANSIENT_HTTP_STATUS_REGEX = Regex("\\b(?:429|503|504)\\b")
private val NON_TRANSIENT_HTTP_STATUS_REGEX = Regex("\\b(?:400|401|403)\\b")
private val TRANSIENT_SERVER_ERROR_PHRASES = listOf(
    "unavailable",
    "overloaded",
    "high demand",
    "resource exhausted",
    "resource_exhausted",
    "quota",
    "rate limit",
    "too many requests",
    "deadline exceeded",
)

data class AiReconstructionResult(
    val scriptApiPatch: String?,
    val insights: List<String>,
    val incompatibleNotes: List<String>,
    val errorMessage: String? = null,
)

class AiModInterpreter {

    private val interpretationSchema = Schema.obj(
        properties = mapOf(
            "insights" to Schema.array(
                items = Schema.string(),
                description = "Lista objetiva em português com equivalentes Bedrock recomendados para as classes Java analisadas.",
            ),
            "incompatibleNotes" to Schema.array(
                items = Schema.string(),
                description = "Lista honesta de recursos Java sem equivalente direto no Bedrock, explicando o motivo e alternativa quando houver.",
            ),
            "scriptApiSnippet" to Schema.string(
                description = "Trecho JavaScript ES válido compatível com @minecraft/server 1.14.0 (sem import duplicado) para reconstruir habilidades, cultivos ou ticks, ou string vazia se não aplicável.",
            ),
        ),
        optionalProperties = listOf("scriptApiSnippet"),
    )

    private fun buildSystemInstruction() = content {
        text(
            """
            Você é um engenheiro especialista em arquitetura Minecraft Java Edition (Forge/Fabric/NeoForge) e Minecraft Bedrock Edition (Behavior Packs, Resource Packs, Geometry v1.12.0, Molang e @minecraft/server 1.14.0).
            Regras estritas:
            1. Nunca afirme que um recurso impossível (como Mixins JVM, OpenGL/Shaders ou GUIs Swing/LWJGL) foi convertido.
            2. Quando um recurso não tiver equivalente direto, explique claramente o motivo técnico e sugira uma alternativa realista via Script API ou Behavior Components quando existir.
            3. Se gerar scriptApiSnippet, use apenas APIs reais estáveis de @minecraft/server (ex.: world.afterEvents, world.beforeEvents, system.runInterval, Entity.addEffect) assumindo que `world` e `system` já foram importados no escopo.
            4. Responda em Português do Brasil técnico e direto.
            """.trimIndent()
        )
    }

    private fun createModel(modelName: String, level: ThinkingLevel): GenerativeModel =
        Firebase.ai.generativeModel(
            modelName = modelName,
            systemInstruction = buildSystemInstruction(),
            generationConfig = generationConfig {
                responseMimeType = "application/json"
                responseSchema = interpretationSchema
                maxOutputTokens = 4096
                thinkingConfig = thinkingConfig {
                    thinkingLevel = level
                }
            },
        )

    private val primaryModel by lazy {
        createModel("gemini-4-hydrogen", ThinkingLevel.LOW)
    }

    private val fallbackModel by lazy {
        createModel("gemini-3.5-flash-lite", ThinkingLevel.MINIMAL)
    }

    private fun isTransientAiFailure(e: Exception): Boolean {
        if (e is RequestTimeoutException || e is QuotaExceededException) {
            return true
        }
        if (e is ServerException) {
            val message = e.message.orEmpty().lowercase()
            if ("app check" in message || NON_TRANSIENT_HTTP_STATUS_REGEX.containsMatchIn(message)) {
                return false
            }
            return TRANSIENT_HTTP_STATUS_REGEX.containsMatchIn(message) ||
                TRANSIENT_SERVER_ERROR_PHRASES.any { it in message }
        }
        return false
    }

    private suspend fun <T> runWithFallback(
        block: suspend (GenerativeModel) -> T,
    ): T {
        try {
            return withTimeout(PRIMARY_TIMEOUT_MS) { block(primaryModel) }
        } catch (e: TimeoutCancellationException) {
            currentCoroutineContext().ensureActive()
            Log.w(TAG, "Primary model timed out after ${PRIMARY_TIMEOUT_MS}ms; falling back", e)
        } catch (e: CancellationException) {
            throw e
        } catch (e: Exception) {
            if (!isTransientAiFailure(e)) {
                throw e
            }
            Log.w(TAG, "Primary model transient failure; falling back", e)
        }
        return withTimeout(FALLBACK_TIMEOUT_MS) { block(fallbackModel) }
    }

    suspend fun interpretModForBedrock(report: AnalysisReport): AiReconstructionResult {
        val relevantClasses = report.classSummaries
            .filter { it.inferredRole != "LOGIC_HELPER" }
            .take(18)
            .joinToString("\n") { cls ->
                val hints = if (cls.numericHints.isNotEmpty()) ", const=${cls.numericHints.take(5).joinToString(",")}" else ""
                "- ${cls.className} [papel=${cls.inferredRole}, super=${cls.superClassName.substringAfterLast('.')}, métodos=${cls.methods.take(5).joinToString(",")}$hints]"
            }

        val featureSummary = report.features.joinToString("\n") { feat ->
            "- ${feat.name} [${feat.status.label}]: ${feat.explanation}"
        }

        val prompt = """
            Analise este mod Minecraft Java para reconstrução no Bedrock Edition:
            Mod: ${report.modName} (id=${report.modId}, loader=${report.loader.displayName}, MC Java=${report.javaMinecraftVersion})
            Assets: ${report.assetCatalog.textures.size} texturas, ${report.assetCatalog.models.size + report.assetCatalog.geoModels.size} modelos, ${report.assetCatalog.recipes.size} receitas, ${report.assetCatalog.sounds.size} sons, ${report.assetCatalog.structures.size} estruturas, ${report.assetCatalog.functions.size} funções.
            
            Classes Java relevantes detectadas no bytecode:
            ${relevantClasses.ifBlank { "Nenhuma classe Java especializada detectada; mod baseado em dados/assets." }}
            
            Recursos classificados localmente:
            $featureSummary
            
            Gere insights objetivos, notas honestas de incompatibilidade e, se houver mecânicas/habilidades/máquinas/cultivos que possam ser simulados em @minecraft/server, forneça um trecho JS limpo em scriptApiSnippet.
        """.trimIndent()

        return try {
            val jsonText = runWithFallback { model ->
                val buffer = StringBuilder()
                model.generateContentStream(prompt).collect { chunk ->
                    buffer.append(chunk.text.orEmpty())
                }
                buffer.toString()
            }
            if (jsonText.isBlank()) {
                return AiReconstructionResult(
                    scriptApiPatch = null,
                    insights = emptyList(),
                    incompatibleNotes = emptyList(),
                    errorMessage = "O modelo de IA retornou uma resposta vazia.",
                )
            }

            val obj = JSONObject(jsonText)
            val insightsArr = obj.optJSONArray("insights")
            val insights = buildList {
                if (insightsArr != null) {
                    for (i in 0 until insightsArr.length()) {
                        insightsArr.optString(i).takeIf { it.isNotBlank() }?.let(::add)
                    }
                }
            }
            val incompArr = obj.optJSONArray("incompatibleNotes")
            val incomp = buildList {
                if (incompArr != null) {
                    for (i in 0 until incompArr.length()) {
                        incompArr.optString(i).takeIf { it.isNotBlank() }?.let(::add)
                    }
                }
            }
            val script = obj.optString("scriptApiSnippet")
                .takeIf { it.isNotBlank() && !it.contains("import ") }

            AiReconstructionResult(
                scriptApiPatch = script,
                insights = insights,
                incompatibleNotes = incomp,
            )
        } catch (e: TimeoutCancellationException) {
            Log.e(TAG, "AI interpretation timed out", e)
            AiReconstructionResult(
                scriptApiPatch = null,
                insights = emptyList(),
                incompatibleNotes = emptyList(),
                errorMessage = "Tempo limite excedido na consulta à IA. Conversão local mantida.",
            )
        } catch (e: CancellationException) {
            throw e
        } catch (e: Exception) {
            Log.e(TAG, "AI interpretation failed", e)
            AiReconstructionResult(
                scriptApiPatch = null,
                insights = emptyList(),
                incompatibleNotes = emptyList(),
                errorMessage = e.localizedMessage ?: "Falha ao consultar Firebase AI Logic.",
            )
        }
    }
}
