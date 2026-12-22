package com.example.engine.converter

import com.example.domain.model.AnalysisReport
import com.example.domain.model.AnalyzedFeature
import com.example.domain.model.CompatibilityRating
import com.example.domain.model.ConversionConfig
import com.example.domain.model.ConversionProgress
import com.example.domain.model.ConversionResult
import com.example.domain.model.ConvertibilityStatus
import com.example.domain.model.FeatureCategory
import com.example.engine.ai.AiModInterpreter
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.currentCoroutineContext
import kotlinx.coroutines.ensureActive
import kotlinx.coroutines.withContext
import java.io.File
import java.util.UUID

class ConversionPipelineEngine(
    private val aiInterpreter: AiModInterpreter = AiModInterpreter(),
    private val resourcePackGenerator: ResourcePackGenerator = ResourcePackGenerator(),
    private val behaviorPackGenerator: BehaviorPackGenerator = BehaviorPackGenerator(),
) {

    suspend fun convert(
        report: AnalysisReport,
        config: ConversionConfig,
        workspacesRootDir: File,
        addonsOutputDir: File,
        onProgress: suspend (ConversionProgress) -> Unit,
    ): ConversionResult = withContext(Dispatchers.IO) {
        val conversionId = UUID.randomUUID().toString().take(12)
        val workspaceDir = File(workspacesRootDir, "build_$conversionId").apply { mkdirs() }
        val rpDir = File(workspaceDir, "RP")
        val bpDir = File(workspaceDir, "BP")

        val convertedComponentsLog = mutableListOf<String>()
        val errorsLog = mutableListOf<String>()
        val logs = mutableListOf<String>()

        suspend fun emit(
            fraction: Float,
            currentFile: String,
            phase: String,
            newLog: String? = null,
        ) {
            currentCoroutineContext().ensureActive()
            if (newLog != null) logs.add(newLog)
            onProgress(
                ConversionProgress(
                    progressFraction = fraction.coerceIn(0f, 1f),
                    currentFile = currentFile,
                    currentPhase = phase,
                    convertedCount = convertedComponentsLog.size,
                    errorCount = errorsLog.size,
                    convertedComponents = convertedComponentsLog.toList(),
                    errors = errorsLog.toList(),
                    logs = logs.toList(),
                )
            )
        }

        // Detect entity names from Java bytecode summaries
        val entityNames = report.classSummaries
            .filter { it.inferredRole == "ENTITY_MOB" }
            .map { BedrockIdentifierUtils.sanitizeItemOrBlockName(it.className.substringAfterLast('.')) }
            .distinct()

        // Step 1: Optional AI interpretation
        var aiScriptPatch: String? = null
        val aiInsights = mutableListOf<String>()
        if (config.useAiReconstruction) {
            emit(0.08f, "Firebase AI Logic", "Consultando IA para interpretação de classes Java...", "[IA] Analisando classes e gerando adaptações Bedrock...")
            val aiResult = aiInterpreter.interpretModForBedrock(report)
            if (aiResult.errorMessage != null) {
                errorsLog.add("IA: ${aiResult.errorMessage}")
                emit(0.16f, "Motor Local", "IA indisponível; prosseguindo com motor local", "[IA] Aviso: ${aiResult.errorMessage}")
            } else {
                aiScriptPatch = aiResult.scriptApiPatch
                aiInsights.addAll(aiResult.insights)
                aiInsights.addAll(aiResult.incompatibleNotes.map { "Incompatibilidade: $it" })
                emit(0.18f, "scripts/main.js", "Interpretação de IA concluída", "[IA] ${aiResult.insights.size} recomendações aplicadas.")
            }
        } else {
            aiInsights.add("Conversão executada em modo 100% local (sem uso de IA em nuvem).")
            emit(0.15f, "Motor Local", "Iniciando conversão offline", "[LOCAL] Modo offline selecionado.")
        }

        // Step 2: Generate Resource Pack
        emit(0.22f, "RP/manifest.json", "Gerando Resource Pack...", "[RP] Construindo manifesto, texturas, modelos e sons...")
        var rpCounter = 0
        val rpOutput = resourcePackGenerator.generate(
            report = report,
            rpDir = rpDir,
            config = config,
            entityNames = entityNames,
        ) { relPath ->
            rpCounter++
            convertedComponentsLog.add(relPath)
            if (rpCounter <= 6 || rpCounter % 5 == 0) {
                emit(
                    fraction = (0.22f + 0.30f * (rpCounter.coerceAtMost(40) / 40f)),
                    currentFile = relPath,
                    phase = "Gerando Resource Pack",
                )
            }
        }
        emit(0.54f, "RP/manifest.json", "Resource Pack concluído", "[RP] ${rpOutput.generatedFiles.size} arquivos gerados.")
        if (rpOutput.cemModelCount > 0) {
            emit(
                0.55f, "RP/animations/", "Animações CEM/EMF convertidas",
                "[CEM] ${rpOutput.cemCoverageSummary} Convertidos de fato: " +
                    "${rpOutput.cemConvertedModels} modelo(s) em ${rpOutput.cemConvertedEntities.size} entidade(s)" +
                    if (rpOutput.cemConvertedEntities.isNotEmpty())
                        ": ${rpOutput.cemConvertedEntities.joinToString(", ")}." else "."
            )
            rpOutput.cemWarnings.forEach { warning ->
                errorsLog.add("CEM: $warning")
                emit(0.55f, "RP/animations/", "Aviso de conversão CEM", "[CEM] $warning")
            }
        }

        // Step 3: Generate Behavior Pack
        emit(0.58f, "BP/manifest.json", "Gerando Behavior Pack e Script API...", "[BP] Construindo itens, blocos, receitas e scripts...")
        var bpCounter = 0
        val bpOutput = behaviorPackGenerator.generate(
            report = report,
            bpDir = bpDir,
            rpOutput = rpOutput,
            config = config,
            entityNames = entityNames,
            aiScriptPatch = aiScriptPatch,
        ) { relPath ->
            bpCounter++
            convertedComponentsLog.add(relPath)
            if (bpCounter <= 6 || bpCounter % 4 == 0) {
                emit(
                    fraction = (0.58f + 0.24f * (bpCounter.coerceAtMost(40) / 40f)),
                    currentFile = relPath,
                    phase = "Gerando Behavior Pack",
                )
            }
        }
        if (bpOutput.hasContent) {
            emit(0.84f, "BP/manifest.json", "Behavior Pack concluído", "[BP] ${bpOutput.generatedFiles.size} arquivos gerados.")
        } else {
            // Animation/model/texture packs are 100% Resource Pack. An
            // empty BP (manifest + icon) imports as a useless pack and
            // does not show in global resources — do not package it.
            emit(
                0.84f, "RP/manifest.json", "Só Resource Pack",
                "[RP] Sem conteúdo de Behavior Pack (sem itens, blocos, receitas, loot, " +
                    "entidades customizadas ou scripts): o pacote leva só o Resource Pack, " +
                    "sem Behavior Pack vazio. Modelos, animações e texturas são RP e " +
                    "aparecem nos recursos globais."
            )
        }

        // Step 4: Validate generated Add-on
        emit(0.88f, "Validador Bedrock", "Validando JSON, UUIDs, texturas e scripts...", "[VALIDADOR] Executando verificação estrutural...")
        val validationReport = AddonValidator.validate(
            bpDir = bpDir.takeIf { bpOutput.hasContent }, rpDir = rpDir,
        )
        validationReport.issues.forEach { issue ->
            if (issue.severity == com.example.domain.model.ValidationSeverity.ERROR) {
                errorsLog.add("${issue.filePath}: ${issue.message}")
            }
        }
        emit(
            0.93f,
            "Validador Bedrock",
            "Validação concluída (${validationReport.errorCount} erros, ${validationReport.warningCount} avisos)",
            "[VALIDADOR] ${validationReport.checkedFileCount} arquivos verificados."
        )

        // Step 5: Package .mcaddon and .mcpack files
        emit(0.96f, "${report.modId}.mcaddon", "Empacotando .mcaddon e .mcpack...", "[PACOTE] Gerando arquivos exportáveis...")
        val packaged = AddonPackager.packageAddon(
            addonBaseName = report.modId,
            bpDir = bpDir,
            rpDir = rpDir,
            outputDir = addonsOutputDir,
            includeBehaviorPack = bpOutput.hasContent,
        )

        // Step 6: Compute honest converted vs unconverted lists and final compatibility score
        val actuallyConverted = mutableListOf<AnalyzedFeature>()
        val actuallyUnconverted = mutableListOf<AnalyzedFeature>()

        for (feature in report.features) {
            val succeeded = when (feature.category) {
                FeatureCategory.TEXTURE -> rpOutput.blockTextureKeys.isNotEmpty() || rpOutput.itemTextureKeys.isNotEmpty() || report.assetCatalog.textures.isNotEmpty()
                FeatureCategory.MODEL_3D -> report.assetCatalog.models.isNotEmpty() || rpOutput.geckoEntityModels.isNotEmpty() || report.assetCatalog.geoModels.isNotEmpty()
                FeatureCategory.SOUND -> report.assetCatalog.sounds.isNotEmpty()
                FeatureCategory.LANGUAGE -> true
                FeatureCategory.RECIPE -> bpOutput.convertedRecipesCount > 0 || report.assetCatalog.recipes.isEmpty()
                FeatureCategory.LOOT_TABLE -> bpOutput.convertedLootCount > 0
                FeatureCategory.ITEM, FeatureCategory.TOOL_WEAPON -> bpOutput.convertedItemsCount > 0
                FeatureCategory.ARMOR -> bpOutput.convertedItemsCount > 0 || rpOutput.attachablesCount > 0
                FeatureCategory.BLOCK -> bpOutput.convertedBlocksCount > 0
                FeatureCategory.CROP_FARMING -> bpOutput.convertedBlocksCount > 0 && bpOutput.scriptGenerated
                FeatureCategory.ENTITY_MOB -> bpOutput.convertedEntitiesCount > 0 || rpOutput.cemConvertedEntities.isNotEmpty()
                FeatureCategory.EFFECT_ABILITY -> bpOutput.scriptGenerated || bpOutput.convertedFunctionsCount > 0
                FeatureCategory.MACHINE_MECHANISM, FeatureCategory.MINING_SYSTEM -> bpOutput.scriptGenerated
                FeatureCategory.STRUCTURE -> bpOutput.convertedStructuresCount > 0 || (feature.status != ConvertibilityStatus.INCOMPATIBLE && bpOutput.scriptGenerated)
                FeatureCategory.GUI_RENDERING, FeatureCategory.NETWORKING_MIXIN -> {
                    feature.status != ConvertibilityStatus.INCOMPATIBLE && bpOutput.scriptGenerated
                }
            }

            if (succeeded && feature.status != ConvertibilityStatus.INCOMPATIBLE) {
                actuallyConverted.add(feature)
            } else {
                actuallyUnconverted.add(feature)
            }
        }

        val totalCount = (actuallyConverted.size + actuallyUnconverted.size).coerceAtLeast(1)
        val weightedSum = actuallyConverted.sumOf {
            if (it.status == ConvertibilityStatus.CONVERTIBLE) 1.0 else 0.65
        }
        val rawPercent = ((weightedSum / totalCount) * 100.0).toInt().coerceIn(0, 100)
        val finalPercent = if (!validationReport.isValid) (rawPercent - 15).coerceAtLeast(10) else rawPercent
        val finalRating = when {
            finalPercent >= 72 && validationReport.isValid -> CompatibilityRating.HIGH
            finalPercent >= 38 -> CompatibilityRating.PARTIAL
            else -> CompatibilityRating.LOW
        }

        val rpIconFile = File(rpDir, "pack_icon.png")
        emit(1.0f, packaged.mcaddonFile.name, "Conversão finalizada!", "[OK] ${packaged.mcaddonFile.name} pronto (${packaged.totalSizeBytes / 1024} KB).")

        ConversionResult(
            conversionId = conversionId,
            addonName = report.modName,
            modId = report.modId,
            iconPath = rpIconFile.takeIf { it.exists() }?.absolutePath,
            workspaceDirPath = workspaceDir.absolutePath,
            behaviorPackDirPath = bpDir.absolutePath,
            resourcePackDirPath = rpDir.absolutePath,
            mcaddonPath = packaged.mcaddonFile.absolutePath,
            mcpackBpPath = packaged.mcpackBpFile?.absolutePath.orEmpty(),
            hasBehaviorPack = packaged.includesBehaviorPack,
            mcpackRpPath = packaged.mcpackRpFile.absolutePath,
            convertedComponents = actuallyConverted,
            unconvertedComponents = actuallyUnconverted,
            aiInsights = aiInsights,
            validationReport = validationReport,
            compatibilityScorePercent = finalPercent,
            compatibilityRating = finalRating,
            totalSizeBytes = packaged.totalSizeBytes,
        )
    }
}
