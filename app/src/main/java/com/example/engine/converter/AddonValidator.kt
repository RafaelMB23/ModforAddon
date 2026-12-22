package com.example.engine.converter

import com.example.domain.model.ValidationIssue
import com.example.domain.model.ValidationReport
import com.example.domain.model.ValidationSeverity
import org.json.JSONArray
import org.json.JSONObject
import org.json.JSONTokener
import java.io.File

object AddonValidator {
    private val UUID_REGEX = Regex("^[0-9a-fA-F]{8}-[0-9a-fA-F]{4}-[0-9a-fA-F]{4}-[0-9a-fA-F]{4}-[0-9a-fA-F]{12}$")
    private val IDENTIFIER_REGEX = Regex("^[a-z0-9_.-]+:[a-z0-9_./-]+$")

    fun validate(bpDir: File?, rpDir: File): ValidationReport {
        val issues = mutableListOf<ValidationIssue>()
        var checkedFiles = 0

        // 1. Validate manifests
        val bpManifestFile = bpDir?.let { File(it, "manifest.json") }
        val rpManifestFile = File(rpDir, "manifest.json")

        val bpHeaderUuid = bpManifestFile?.let {
            validateManifest(it, "BP/manifest.json", expectType = "data", issues)
        }
        val rpHeaderUuid = validateManifest(rpManifestFile, "RP/manifest.json", expectType = "resources", issues)

        if (bpDir != null && bpManifestFile != null && bpManifestFile.exists()) {
            runCatching {
                val bpJson = JSONObject(bpManifestFile.readText())
                val modules = bpJson.optJSONArray("modules") ?: JSONArray()
                var hasScriptModule = false
                var scriptEntry = "scripts/main.js"
                for (i in 0 until modules.length()) {
                    val m = modules.optJSONObject(i) ?: continue
                    if (m.optString("type") == "script") {
                        hasScriptModule = true
                        scriptEntry = m.optString("entry", "scripts/main.js")
                    }
                }
                if (hasScriptModule) {
                    val scriptFile = File(bpDir, scriptEntry)
                    if (!scriptFile.exists() || scriptFile.length() == 0L) {
                        issues.add(
                            ValidationIssue(
                                ValidationSeverity.ERROR,
                                "BP/$scriptEntry",
                                "Script API",
                                "Módulo script declarado no manifest.json, mas o arquivo $scriptEntry está ausente ou vazio.",
                            )
                        )
                    } else {
                        checkedFiles++
                        val text = scriptFile.readText()
                        if ("@minecraft/server" !in text) {
                            issues.add(
                                ValidationIssue(
                                    ValidationSeverity.WARNING,
                                    "BP/$scriptEntry",
                                    "Script API",
                                    "Script não importa @minecraft/server explicitamente.",
                                )
                            )
                        }
                    }
                }

                // Check RP dependency link
                val deps = bpJson.optJSONArray("dependencies") ?: JSONArray()
                var rpLinked = false
                for (i in 0 until deps.length()) {
                    val dep = deps.optJSONObject(i) ?: continue
                    if (rpHeaderUuid != null && dep.optString("uuid") == rpHeaderUuid) {
                        rpLinked = true
                    }
                }
                if (!rpLinked && rpHeaderUuid != null) {
                    issues.add(
                        ValidationIssue(
                            ValidationSeverity.WARNING,
                            "BP/manifest.json",
                            "Dependências",
                            "Behavior Pack não referencia o UUID do Resource Pack nas dependências.",
                        )
                    )
                }
            }
        }

        // 2. Validate JSON syntax across all .json files in BP and RP
        val jsonFiles = ((bpDir?.walkTopDown()?.filter { it.isFile && it.extension.equals("json", true) }?.toList() ?: emptyList()) +
            rpDir.walkTopDown().filter { it.isFile && it.extension.equals("json", true) }.toList())

        for (jf in jsonFiles) {
            checkedFiles++
            val label = if (bpDir != null && jf.absolutePath.startsWith(bpDir.absolutePath)) {
                "BP/${jf.relativeTo(bpDir).path}"
            } else {
                "RP/${jf.relativeTo(rpDir).path}"
            }
            val parsed = runCatching {
                val tokener = JSONTokener(jf.readText())
                tokener.nextValue()
            }
            if (parsed.isFailure) {
                issues.add(
                    ValidationIssue(
                        ValidationSeverity.ERROR,
                        label,
                        "Sintaxe JSON",
                        "JSON inválido: ${parsed.exceptionOrNull()?.message}",
                    )
                )
            }
        }

        // 3. Collect known texture keys & geometry identifiers in RP
        val declaredItemTexKeys = collectTextureKeys(File(rpDir, "textures/item_texture.json"), rpDir, issues, "RP/textures/item_texture.json")
        val declaredTerrainTexKeys = collectTextureKeys(File(rpDir, "textures/terrain_texture.json"), rpDir, issues, "RP/textures/terrain_texture.json")
        val declaredGeos = collectGeometryIdentifiers(rpDir)

        // 4. Validate BP items (identifiers + texture refs)
        bpDir?.let { File(it, "items") }?.listFiles()?.filter { it.isFile && it.extension == "json" }?.forEach { itemFile ->
            runCatching {
                val root = JSONObject(itemFile.readText()).optJSONObject("minecraft:item") ?: return@runCatching
                val id = root.optJSONObject("description")?.optString("identifier").orEmpty()
                if (!IDENTIFIER_REGEX.matches(id)) {
                    issues.add(
                        ValidationIssue(
                            ValidationSeverity.ERROR,
                            "BP/items/${itemFile.name}",
                            "Identificador",
                            "Identificador de item inválido: '$id'",
                        )
                    )
                }
                val iconObj = root.optJSONObject("components")?.optJSONObject("minecraft:icon")
                val texKey = iconObj?.optJSONObject("textures")?.optString("default").orEmpty()
                if (texKey.isNotBlank() && texKey !in declaredItemTexKeys && texKey !in declaredTerrainTexKeys && texKey != "apple") {
                    issues.add(
                        ValidationIssue(
                            ValidationSeverity.WARNING,
                            "BP/items/${itemFile.name}",
                            "Referência de Textura",
                            "Chave de textura '$texKey' não declarada em item_texture.json.",
                        )
                    )
                }
            }
        }

        // 5. Validate BP blocks (identifiers + geometry refs)
        bpDir?.let { File(it, "blocks") }?.listFiles()?.filter { it.isFile && it.extension == "json" }?.forEach { blockFile ->
            runCatching {
                val root = JSONObject(blockFile.readText()).optJSONObject("minecraft:block") ?: return@runCatching
                val id = root.optJSONObject("description")?.optString("identifier").orEmpty()
                if (!IDENTIFIER_REGEX.matches(id)) {
                    issues.add(
                        ValidationIssue(
                            ValidationSeverity.ERROR,
                            "BP/blocks/${blockFile.name}",
                            "Identificador",
                            "Identificador de bloco inválido: '$id'",
                        )
                    )
                }
                val geo = root.optJSONObject("components")?.optString("minecraft:geometry").orEmpty()
                if (geo.isNotBlank() && !geo.startsWith("minecraft:") && geo !in declaredGeos) {
                    issues.add(
                        ValidationIssue(
                            ValidationSeverity.ERROR,
                            "BP/blocks/${blockFile.name}",
                            "Referência de Modelo",
                            "Geometria '$geo' não encontrada em RP/models/.",
                        )
                    )
                }
                val perms = root.optJSONArray("permutations")
                if (perms != null) {
                    for (i in 0 until perms.length()) {
                        val pGeo = perms.optJSONObject(i)?.optJSONObject("components")?.optString("minecraft:geometry").orEmpty()
                        if (pGeo.isNotBlank() && !pGeo.startsWith("minecraft:") && pGeo !in declaredGeos) {
                            issues.add(
                                ValidationIssue(
                                    ValidationSeverity.ERROR,
                                    "BP/blocks/${blockFile.name}",
                                    "Permutação",
                                    "Geometria '$pGeo' na permutação $i não encontrada em RP/models/.",
                                )
                            )
                        }
                    }
                }
            }
        }

        // 6. Validate BP .mcstructure binary headers
        bpDir?.let { File(it, "structures") }?.walkTopDown()
            ?.filter { it.isFile && it.extension.equals("mcstructure", true) }
            ?.forEach { structFile ->
                checkedFiles++
                val bytes = structFile.readBytes()
                val textProbe = String(bytes, Charsets.ISO_8859_1)
                if (bytes.size < 24 || bytes[0] != 0x0A.toByte() || "block_palette" !in textProbe) {
                    issues.add(
                        ValidationIssue(
                            ValidationSeverity.ERROR,
                            "BP/${structFile.relativeTo(bpDir).path}",
                            "Estrutura",
                            "Arquivo .mcstructure inválido ou sem cabeçalho NBT Little-Endian esperado.",
                        )
                    )
                }
            }

        // 7. Validate BP spawn_rules
        bpDir?.let { File(it, "spawn_rules") }?.listFiles()
            ?.filter { it.isFile && it.extension.equals("json", true) }
            ?.forEach { ruleFile ->
                runCatching {
                    val sr = JSONObject(ruleFile.readText()).optJSONObject("minecraft:spawn_rules")
                    val id = sr?.optJSONObject("description")?.optString("identifier").orEmpty()
                    if (!IDENTIFIER_REGEX.matches(id)) {
                        issues.add(
                            ValidationIssue(
                                ValidationSeverity.WARNING,
                                "BP/spawn_rules/${ruleFile.name}",
                                "Spawn Rules",
                                "Identificador inválido em spawn_rules: '$id'",
                            )
                        )
                    }
                }
            }

        // 8. Validate RP attachables
        File(rpDir, "attachables").listFiles()
            ?.filter { it.isFile && it.extension.equals("json", true) }
            ?.forEach { attFile ->
                runCatching {
                    val att = JSONObject(attFile.readText()).optJSONObject("minecraft:attachable")
                    val id = att?.optJSONObject("description")?.optString("identifier").orEmpty()
                    if (!IDENTIFIER_REGEX.matches(id)) {
                        issues.add(
                            ValidationIssue(
                                ValidationSeverity.ERROR,
                                "RP/attachables/${attFile.name}",
                                "Attachable",
                                "Identificador de attachable inválido: '$id'",
                            )
                        )
                    }
                }
            }

        val hasErrors = issues.any { it.severity == ValidationSeverity.ERROR }
        return ValidationReport(
            isValid = !hasErrors,
            checkedFileCount = checkedFiles,
            issues = issues,
        )
    }

    private fun validateManifest(
        file: File,
        label: String,
        expectType: String,
        issues: MutableList<ValidationIssue>,
    ): String? {
        if (!file.exists()) {
            issues.add(ValidationIssue(ValidationSeverity.ERROR, label, "Estrutura", "Arquivo manifest.json ausente."))
            return null
        }
        return runCatching {
            val json = JSONObject(file.readText())
            if (json.optInt("format_version", 0) < 2) {
                issues.add(ValidationIssue(ValidationSeverity.ERROR, label, "Manifest", "format_version deve ser 2."))
            }
            val header = json.optJSONObject("header")
            if (header == null) {
                issues.add(ValidationIssue(ValidationSeverity.ERROR, label, "Manifest", "Bloco 'header' ausente."))
                return@runCatching null
            }
            val uuid = header.optString("uuid")
            if (!UUID_REGEX.matches(uuid)) {
                issues.add(ValidationIssue(ValidationSeverity.ERROR, label, "Manifest", "UUID do header inválido: '$uuid'"))
            }
            val modules = json.optJSONArray("modules")
            if (modules == null || modules.length() == 0) {
                issues.add(ValidationIssue(ValidationSeverity.ERROR, label, "Manifest", "Nenhum módulo declarado."))
            } else {
                var foundExpected = false
                for (i in 0 until modules.length()) {
                    val m = modules.optJSONObject(i) ?: continue
                    if (m.optString("type") == expectType) foundExpected = true
                    val mUuid = m.optString("uuid")
                    if (!UUID_REGEX.matches(mUuid)) {
                        issues.add(ValidationIssue(ValidationSeverity.ERROR, label, "Manifest", "UUID de módulo inválido: '$mUuid'"))
                    }
                }
                if (!foundExpected) {
                    issues.add(ValidationIssue(ValidationSeverity.ERROR, label, "Manifest", "Módulo esperado '$expectType' não encontrado."))
                }
            }
            uuid
        }.getOrElse { e ->
            issues.add(ValidationIssue(ValidationSeverity.ERROR, label, "Manifest", "Erro ao ler manifest: ${e.message}"))
            null
        }
    }

    private fun collectTextureKeys(
        atlasFile: File,
        rpDir: File,
        issues: MutableList<ValidationIssue>,
        label: String,
    ): Set<String> {
        if (!atlasFile.exists()) return emptySet()
        val keys = mutableSetOf<String>()
        runCatching {
            val data = JSONObject(atlasFile.readText()).optJSONObject("texture_data") ?: return@runCatching
            data.keys().forEach { key ->
                keys.add(key)
                val texVal = data.optJSONObject(key)?.optString("textures").orEmpty()
                if (texVal.isNotBlank() && !File(rpDir, "$texVal.png").exists()) {
                    issues.add(
                        ValidationIssue(
                            ValidationSeverity.WARNING,
                            label,
                            "Referência de Textura",
                            "Textura '$texVal.png' referenciada por '$key' não encontrada.",
                        )
                    )
                }
            }
        }
        return keys
    }

    private fun collectGeometryIdentifiers(rpDir: File): Set<String> {
        val result = mutableSetOf<String>()
        File(rpDir, "models").walkTopDown()
            .filter { it.isFile && it.name.endsWith(".geo.json", ignoreCase = true) }
            .forEach { file ->
                runCatching {
                    val arr = JSONObject(file.readText()).optJSONArray("minecraft:geometry") ?: return@runCatching
                    for (i in 0 until arr.length()) {
                        val id = arr.optJSONObject(i)?.optJSONObject("description")?.optString("identifier")
                        if (!id.isNullOrBlank()) result.add(id)
                    }
                }
            }
        return result
    }
}
