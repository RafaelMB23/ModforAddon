package com.example.engine.converter

import com.example.domain.model.AnalysisReport
import com.example.domain.model.ConversionConfig
import kotlinx.coroutines.currentCoroutineContext
import kotlinx.coroutines.ensureActive
import org.json.JSONArray
import org.json.JSONObject
import java.io.File

data class ResourcePackOutput(
    val rpDir: File,
    val headerUuid: String,
    val headerVersion: List<Int>,
    val blockTextureKeys: Map<String, String>,
    val itemTextureKeys: Map<String, String>,
    val customBlockGeometries: Map<String, String>,
    val generatedFiles: List<String>,
    val blockMaterialTextures: Map<String, Map<String, String>> = emptyMap(),
    val blockRenderMethods: Map<String, String> = emptyMap(),
    val itemResolvedTexKeys: Map<String, String> = emptyMap(),
    val geckoEntityModels: Map<String, String> = emptyMap(),
    val attachablesCount: Int = 0,
    /** Vanilla entities whose CEM/EMF model+animations were converted. */
    val cemConvertedEntities: List<String> = emptyList(),
    /** CEM models present in the source pack (.jem count). */
    val cemModelCount: Int = 0,
    /** Approximations/skips while converting CEM animations. */
    val cemWarnings: List<String> = emptyList(),
    /** Models actually converted (adult entities + baby variants). */
    val cemConvertedModels: Int = 0,
    /** Human-readable CEM coverage, e.g. "124 de 189 modelos...". */
    val cemCoverageSummary: String = "",
)

class ResourcePackGenerator {

    suspend fun generate(
        report: AnalysisReport,
        rpDir: File,
        config: ConversionConfig,
        entityNames: List<String>,
        onFileProcessed: suspend (relativePath: String) -> Unit,
    ): ResourcePackOutput {
        if (rpDir.exists()) rpDir.deleteRecursively()
        rpDir.mkdirs()

        val modId = BedrockIdentifierUtils.sanitizeNamespace(report.modId)
        val headerUuid = BedrockIdentifierUtils.deterministicUuid("rp-header-$modId-${report.reportId}")
        val moduleUuid = BedrockIdentifierUtils.deterministicUuid("rp-module-$modId-${report.reportId}")
        val minEngineVersion = BedrockIdentifierUtils.parseVersionTriple(config.targetBedrockVersion)
        val extractedRoot = File(report.extractedDirPath)

        val generatedFiles = mutableListOf<String>()
        val terrainTextureData = JSONObject()
        val itemTextureData = JSONObject()
        val blockTextureKeys = mutableMapOf<String, String>()
        val itemTextureKeys = mutableMapOf<String, String>()
        val customGeometries = mutableMapOf<String, String>()
        val blockMaterialTextures = mutableMapOf<String, Map<String, String>>()
        val blockRenderMethods = mutableMapOf<String, String>()
        val itemResolvedTexKeys = mutableMapOf<String, String>()
        val armorTexturesCopied = mutableListOf<String>()

        // 1. manifest.json
        val manifest = JSONObject().apply {
            put("format_version", 2)
            put("header", JSONObject().apply {
                put("name", "${report.modName} [RP]")
                put("description", "Resource Pack convertido de ${report.modName} (${report.loader.displayName}) via Java2Bedrock.")
                put("uuid", headerUuid)
                put("version", JSONArray(listOf(1, 0, 0)))
                put("min_engine_version", JSONArray(minEngineVersion))
            })
            put("modules", JSONArray().put(JSONObject().apply {
                put("type", "resources")
                put("uuid", moduleUuid)
                put("version", JSONArray(listOf(1, 0, 0)))
                put("description", "Texturas, modelos 3D, armaduras, sons e idiomas convertidos")
            }))
        }
        writeFile(rpDir, "manifest.json", manifest.toString(2), generatedFiles, onFileProcessed)

        // 2. pack_icon.png
        val iconOut = File(rpDir, "pack_icon.png")
        val sourceIcon = report.assetCatalog.iconPath?.let { File(extractedRoot, it) }
            ?.takeIf { it.exists() && it.extension.equals("png", ignoreCase = true) }
        if (sourceIcon != null) {
            sourceIcon.copyTo(iconOut, overwrite = true)
        } else {
            iconOut.writeBytes(BedrockIdentifierUtils.generateFallbackPackIconPng())
        }
        generatedFiles.add("pack_icon.png")
        onFileProcessed("RP/pack_icon.png")

        // 3. Textures (blocks, items, armor, entities) across all mod namespaces
        for (relTex in report.assetCatalog.textures) {
            currentCoroutineContext().ensureActive()
            val src = File(extractedRoot, relTex)
            if (!src.exists()) continue

            val cleanBase = BedrockIdentifierUtils.sanitizeItemOrBlockName(src.nameWithoutExtension)
            val texKey = "${modId}_$cleanBase"
            val lower = relTex.lowercase()

            when {
                "/textures/block/" in lower || "/textures/blocks/" in lower -> {
                    val destRel = "textures/blocks/$modId/$cleanBase.png"
                    copyBinary(src, File(rpDir, destRel))
                    generatedFiles.add(destRel)
                    terrainTextureData.put(
                        texKey,
                        JSONObject().put("textures", destRel.removeSuffix(".png"))
                    )
                    blockTextureKeys[cleanBase] = texKey
                    onFileProcessed("RP/$destRel")
                }
                "/textures/item/" in lower || "/textures/items/" in lower -> {
                    val destRel = "textures/items/$modId/$cleanBase.png"
                    copyBinary(src, File(rpDir, destRel))
                    generatedFiles.add(destRel)
                    itemTextureData.put(
                        texKey,
                        JSONObject().put("textures", destRel.removeSuffix(".png"))
                    )
                    itemTextureKeys[cleanBase] = texKey
                    onFileProcessed("RP/$destRel")
                }
                "/textures/models/armor/" in lower -> {
                    val destRel = "textures/models/armor/$cleanBase.png"
                    copyBinary(src, File(rpDir, destRel))
                    generatedFiles.add(destRel)
                    armorTexturesCopied.add(destRel.removeSuffix(".png"))
                    onFileProcessed("RP/$destRel")
                }
                "/textures/entity/" in lower -> {
                    val destRel = CemEntityConverter.vanillaEntityTextureDestination(src.name)
                        ?: "textures/entity/$modId/$cleanBase.png"
                    copyBinary(src, File(rpDir, destRel))
                    generatedFiles.add(destRel)
                    onFileProcessed("RP/$destRel")
                }
                else -> {
                    val destRel = "textures/misc/$modId/$cleanBase.png"
                    copyBinary(src, File(rpDir, destRel))
                    generatedFiles.add(destRel)
                    onFileProcessed("RP/$destRel")
                }
            }
        }

        // 4. Flipbook textures from .png.mcmeta
        val flipbooks = JSONArray()
        for (metaRel in report.assetCatalog.animatedTextureMetas) {
            val metaFile = File(extractedRoot, metaRel)
            if (!metaFile.exists()) continue
            val baseTexName = BedrockIdentifierUtils.sanitizeItemOrBlockName(
                metaRel.removeSuffix(".png.mcmeta")
            )
            val texKey = "${modId}_$baseTexName"
            val metaObj = runCatching { JSONObject(metaFile.readText()) }.getOrNull()
            val anim = metaObj?.optJSONObject("animation")
            val ticksPerFrame = anim?.optInt("frametime", 2) ?: 2
            val destTexPath = if ("/block/" in metaRel.lowercase()) {
                "textures/blocks/$modId/$baseTexName"
            } else {
                "textures/items/$modId/$baseTexName"
            }
            flipbooks.put(
                JSONObject().apply {
                    put("flipbook_texture", destTexPath)
                    put("atlas_tile", texKey)
                    put("ticks_per_frame", ticksPerFrame.coerceAtLeast(1))
                    put("replicate", 1)
                }
            )
        }
        if (flipbooks.length() > 0) {
            writeFile(rpDir, "textures/flipbook_textures.json", flipbooks.toString(2), generatedFiles, onFileProcessed)
        }

        // 5. Convert 3D Java block models (with full parent inheritance + per-face UV + material instances)
        for (modelRel in report.assetCatalog.models) {
            currentCoroutineContext().ensureActive()
            val lower = modelRel.lowercase()
            val modelFile = File(extractedRoot, modelRel)
            if (!modelFile.exists()) continue

            if ("/models/block/" in lower) {
                val modelName = BedrockIdentifierUtils.sanitizeItemOrBlockName(modelFile.nameWithoutExtension)
                val convertedGeo = ModelGeometryConverter.resolveAndConvertBlockModel(
                    extractedRoot = extractedRoot,
                    primaryModId = modId,
                    modelFile = modelFile,
                    knownBlockTexKeys = blockTextureKeys,
                    knownItemTexKeys = itemTextureKeys,
                )
                if (convertedGeo != null) {
                    if (convertedGeo.bedrockGeoJson.isNotBlank() && convertedGeo.cubeCount > 0) {
                        val destGeo = "models/blocks/$modelName.geo.json"
                        writeFile(rpDir, destGeo, convertedGeo.bedrockGeoJson, generatedFiles, onFileProcessed)
                        customGeometries[modelName] = convertedGeo.geometryIdentifier
                    }
                    if (convertedGeo.materialTextures.isNotEmpty()) {
                        blockMaterialTextures[modelName] = convertedGeo.materialTextures
                    }
                    convertedGeo.renderMethod?.let { blockRenderMethods[modelName] = it }
                }
            } else if ("/models/item/" in lower) {
                val itemName = BedrockIdentifierUtils.sanitizeItemOrBlockName(modelFile.nameWithoutExtension)
                val resolvedTexKey = ModelGeometryConverter.resolveItemModelTextureKey(
                    extractedRoot = extractedRoot,
                    primaryModId = modId,
                    itemModelFile = modelFile,
                    knownItemTexKeys = itemTextureKeys,
                    knownBlockTexKeys = blockTextureKeys,
                )
                if (resolvedTexKey != null) {
                    itemResolvedTexKeys[itemName] = resolvedTexKey
                    if (!itemTextureData.has(resolvedTexKey) && !terrainTextureData.has(resolvedTexKey)) {
                        // Should exist in either atlas; ensure mapping is consistent
                        itemTextureKeys.putIfAbsent(itemName, resolvedTexKey)
                    }
                }
            }
        }

        // Write terrain_texture.json and item_texture.json after resolution
        val terrainJson = JSONObject().apply {
            put("resource_pack_name", modId)
            put("texture_name", "atlas.terrain")
            put("padding", 8)
            put("num_mip_levels", 4)
            put("texture_data", terrainTextureData)
        }
        writeFile(rpDir, "textures/terrain_texture.json", terrainJson.toString(2), generatedFiles, onFileProcessed)

        val itemAtlasJson = JSONObject().apply {
            put("resource_pack_name", modId)
            put("texture_name", "atlas.items")
            put("texture_data", itemTextureData)
        }
        writeFile(rpDir, "textures/item_texture.json", itemAtlasJson.toString(2), generatedFiles, onFileProcessed)

        // 5b. Convert GeckoLib / Blockbench .geo.json & .animation.json files
        val geckoGeoByBase = mutableMapOf<String, String>()
        for (geoRel in report.assetCatalog.geoModels) {
            currentCoroutineContext().ensureActive()
            val file = File(extractedRoot, geoRel)
            if (!file.exists()) continue
            val res = GeckoLibConverter.normalizeGeoJson(modId, file.nameWithoutExtension, file.readText()) ?: continue
            val destRel = "models/entity/${res.cleanName}.geo.json"
            writeFile(rpDir, destRel, res.bedrockJson, generatedFiles, onFileProcessed)
            geckoGeoByBase[res.cleanName] = res.geometryIdentifier
        }

        val geckoAnimByBase = mutableMapOf<String, GeckoLibConverter.NormalizedAnimResult>()
        for (animRel in report.assetCatalog.animationFiles) {
            currentCoroutineContext().ensureActive()
            val file = File(extractedRoot, animRel)
            if (!file.exists()) continue
            val res = GeckoLibConverter.normalizeAnimationJson(modId, file.nameWithoutExtension, file.readText()) ?: continue
            writeFile(rpDir, "animations/${res.cleanName}.animation.json", res.bedrockJson, generatedFiles, onFileProcessed)
            if (res.controllerJson != null) {
                writeFile(
                    rpDir,
                    "animation_controllers/${res.cleanName}.animation_controllers.json",
                    res.controllerJson,
                    generatedFiles,
                    onFileProcessed,
                )
            }
            geckoAnimByBase[res.cleanName] = res
        }

        // 6. RP/blocks.json for block sound & texture linkage
        val blocksRp = JSONObject().apply {
            put("format_version", JSONArray(listOf(1, 1, 0)))
        }
        val allBlockNamesForRp = (blockTextureKeys.keys + blockMaterialTextures.keys).distinct()
        for (blockName in allBlockNamesForRp) {
            val matMap = blockMaterialTextures[blockName]
            val texEntry: Any = if (matMap != null && matMap.size > 1 && ("up" in matMap || "north" in matMap)) {
                JSONObject().apply {
                    put("up", matMap["up"] ?: matMap["*"] ?: blockTextureKeys[blockName] ?: "stone")
                    put("down", matMap["down"] ?: matMap["up"] ?: matMap["*"] ?: "stone")
                    put("north", matMap["north"] ?: matMap["*"] ?: "stone")
                    put("south", matMap["south"] ?: matMap["*"] ?: "stone")
                    put("east", matMap["east"] ?: matMap["*"] ?: "stone")
                    put("west", matMap["west"] ?: matMap["*"] ?: "stone")
                }
            } else {
                blockTextureKeys[blockName] ?: matMap?.get("*") ?: "stone"
            }
            blocksRp.put(
                "$modId:$blockName",
                JSONObject().apply {
                    put("sound", if ("wood" in blockName || "log" in blockName || "plank" in blockName) "wood" else "stone")
                    put("textures", texEntry)
                }
            )
        }
        writeFile(rpDir, "blocks.json", blocksRp.toString(2), generatedFiles, onFileProcessed)

        // 6b. Generate Armor Attachables (RP/attachables/*.json)
        val armorCandidateNames = (
            report.assetCatalog.models.filter { "/models/item/" in it }.map { File(it).nameWithoutExtension } +
                itemTextureKeys.keys
            ).map { BedrockIdentifierUtils.sanitizeItemOrBlockName(it) }
            .distinct()
            .filter {
                it.endsWith("_helmet") || it.endsWith("_chestplate") ||
                    it.endsWith("_leggings") || it.endsWith("_boots")
            }

        var attachablesCount = 0
        for (armorItem in armorCandidateNames) {
            currentCoroutineContext().ensureActive()
            val slotSuffix = when {
                armorItem.endsWith("_helmet") -> "helmet"
                armorItem.endsWith("_chestplate") -> "chestplate"
                armorItem.endsWith("_leggings") -> "leggings"
                else -> "boots"
            }
            val materialSetName = armorItem.removeSuffix("_$slotSuffix")
            val isLeggings = slotSuffix == "leggings"
            val matchedArmorTex = findArmorLayerTexture(
                materialName = materialSetName,
                isLeggings = isLeggings,
                copiedArmorTextures = armorTexturesCopied,
            )
            val parentSetupVar = when (slotSuffix) {
                "helmet" -> "variable.helmet_layer_visible = 0.0;"
                "chestplate" -> "variable.chest_layer_visible = 0.0;"
                "leggings" -> "variable.leg_layer_visible = 0.0;"
                else -> "variable.boot_layer_visible = 0.0;"
            }
            val attachableJson = JSONObject().apply {
                put("format_version", "1.10.0")
                put(
                    "minecraft:attachable",
                    JSONObject().apply {
                        put(
                            "description",
                            JSONObject().apply {
                                put("identifier", "$modId:$armorItem")
                                put(
                                    "materials",
                                    JSONObject().apply {
                                        put("default", "armor")
                                        put("enchanted", "armor_enchanted")
                                    }
                                )
                                put(
                                    "textures",
                                    JSONObject().apply {
                                        put("default", matchedArmorTex)
                                        put("enchanted", "textures/misc/enchanted_actor_glint")
                                    }
                                )
                                put(
                                    "geometry",
                                    JSONObject().put("default", "geometry.humanoid.armor.$slotSuffix")
                                )
                                put(
                                    "scripts",
                                    JSONObject().put("parent_setup", parentSetupVar)
                                )
                                put("render_controllers", JSONArray().put("controller.render.armor"))
                            }
                        )
                    }
                )
            }
            writeFile(rpDir, "attachables/$armorItem.json", attachableJson.toString(2), generatedFiles, onFileProcessed)
            attachablesCount++
        }

        // 7. Sounds & sound_definitions.json
        val soundDefs = JSONObject()
        for (soundRel in report.assetCatalog.sounds) {
            val src = File(extractedRoot, soundRel)
            if (!src.exists()) continue
            val cleanSound = BedrockIdentifierUtils.sanitizeItemOrBlockName(src.nameWithoutExtension)
            val ext = src.extension.lowercase().ifBlank { "ogg" }
            val destRel = "sounds/$modId/$cleanSound.$ext"
            copyBinary(src, File(rpDir, destRel))
            generatedFiles.add(destRel)
            soundDefs.put(
                "$modId.$cleanSound",
                JSONObject().apply {
                    put("category", "neutral")
                    put("sounds", JSONArray().put("sounds/$modId/$cleanSound"))
                }
            )
            onFileProcessed("RP/$destRel")
        }
        if (soundDefs.length() > 0) {
            val wrapper = JSONObject().apply {
                put("format_version", "1.14.0")
                put("sound_definitions", soundDefs)
            }
            writeFile(rpDir, "sounds/sound_definitions.json", wrapper.toString(2), generatedFiles, onFileProcessed)
        }

        // 8. Languages -> texts/en_US.lang & pt_BR.lang
        val langEntriesEn = linkedMapOf<String, String>()
        val langEntriesPt = linkedMapOf<String, String>()
        for (langRel in report.assetCatalog.langFiles) {
            val src = File(extractedRoot, langRel)
            if (!src.exists()) continue
            val fileName = src.name.lowercase()
            val targetMap = if ("pt_br" in fileName) langEntriesPt else langEntriesEn
            if (fileName.endsWith(".json")) {
                runCatching {
                    val obj = JSONObject(src.readText())
                    obj.keys().forEach { key ->
                        val convertedKey = convertLangKeyToBedrock(key, modId, report.assetCatalog.namespaces)
                        targetMap[convertedKey] = obj.optString(key)
                    }
                }
            } else {
                src.readLines().forEach { line ->
                    if ('=' in line && !line.trimStart().startsWith("#")) {
                        val k = line.substringBefore('=').trim()
                        val v = line.substringAfter('=').trim()
                        targetMap[convertLangKeyToBedrock(k, modId, report.assetCatalog.namespaces)] = v
                    }
                }
            }
        }
        if (langEntriesPt.isEmpty()) langEntriesPt.putAll(langEntriesEn)
        if (langEntriesEn.isEmpty()) {
            langEntriesEn["pack.name"] = report.modName
            langEntriesPt["pack.name"] = report.modName
        }

        val enText = langEntriesEn.entries.joinToString("\n") { "${it.key}=${it.value}" }
        val ptText = langEntriesPt.entries.joinToString("\n") { "${it.key}=${it.value}" }
        writeFile(rpDir, "texts/en_US.lang", enText, generatedFiles, onFileProcessed)
        writeFile(rpDir, "texts/pt_BR.lang", ptText, generatedFiles, onFileProcessed)
        writeFile(
            rpDir,
            "texts/languages.json",
            JSONArray(listOf("en_US", "pt_BR")).toString(2),
            generatedFiles,
            onFileProcessed,
        )

        // 8b. OptiFine/EMF Custom Entity Models (.jem/.jpm) -> Bedrock
        // geometry + Molang animations + vanilla client_entity.
        val cemConverted = mutableListOf<String>()
        val cemWarnings = mutableListOf<String>()
        val cemResults = mutableListOf<CemEntityConverter.CemConversionResult>()
        val jemPaths = report.assetCatalog.cemModels.filter { it.lowercase().endsWith(".jem") }
        val jpmByName = report.assetCatalog.cemModels
            .filter { it.lowercase().endsWith(".jpm") }
            .associateBy { File(it).name.lowercase() }
        val jemByName = jemPaths.associateBy {
            CemEntityConverter.entityNameFromJemPath(it)
        }
        val coverage = CemEntityConverter.coverageOf(jemByName.keys)
        var cemConvertedModels = 0
        val adultEntityJson = mutableMapOf<String, String>()

        fun convertOne(
            modelName: String,
            entityName: String,
            variant: String?,
        ): CemEntityConverter.CemConversionResult? {
            val jemRel = jemByName[modelName] ?: return null
            val jemFile = File(extractedRoot, jemRel)
            if (!jemFile.exists()) return null
            val copiedTex = CemEntityConverter.chooseCopiedEntityTexture(
                entityName, generatedFiles, baby = variant == "baby",
            )
            val result = CemEntityConverter.convert(
                entityName = entityName,
                jemJsonText = jemFile.readText(),
                jpmResolver = { ref ->
                    val refName = ref.substringAfterLast('/').lowercase()
                        .let { if (it.endsWith(".jpm")) it else "$it.jpm" }
                    jpmByName[refName]?.let { rel ->
                        File(extractedRoot, rel).takeIf { it.exists() }?.readText()
                    }
                },
                texturePathOverride = copiedTex?.removeSuffix(".png"),
                variant = variant,
            )
            if (result == null) {
                cemWarnings.add("Modelo CEM de '$modelName' não pôde ser convertido (JSON inválido ou sem cubos).")
            }
            return result
        }

        for (entityName in coverage.entities) {
            currentCoroutineContext().ensureActive()
            val result = convertOne(entityName, entityName, null) ?: continue
            for ((relPath, content) in result.files) {
                writeFile(rpDir, relPath, content, generatedFiles, onFileProcessed)
            }
            adultEntityJson[entityName] =
                result.files.getValue("entity/$entityName.entity.json")
            cemConverted.add(entityName)
            cemResults.add(result)
            cemConvertedModels++
            cemWarnings.addAll(result.warnings.map { "[$entityName] $it" })
        }
        for (babyName in coverage.babyVariants) {
            currentCoroutineContext().ensureActive()
            val base = CemEntityConverter.classifyCemModel(babyName).baseEntity ?: continue
            val adultJson = adultEntityJson[base]
            if (adultJson == null) {
                cemWarnings.add(
                    "Modelo de filhote '$babyName' sem modelo adulto de '$base' no pacote; não aplicado."
                )
                continue
            }
            val result = convertOne(babyName, base, "baby") ?: continue
            val merged = CemEntityConverter.mergeVariantClientEntity(
                adultJson,
                result.files.getValue("entity/$base.entity.json"),
            )
            adultEntityJson[base] = merged
            for ((relPath, content) in result.files) {
                if (relPath == "entity/$base.entity.json") continue
                writeFile(rpDir, relPath, content, generatedFiles, onFileProcessed)
            }
            writeFile(
                rpDir, "entity/$base.entity.json", merged,
                generatedFiles, onFileProcessed,
            )
            cemResults.add(result.copy(files = result.files +
                ("entity/$base.entity.json" to merged)))
            cemConvertedModels++
            cemWarnings.addAll(result.warnings.map { "[$babyName] $it" })
        }
        if (coverage.variants.isNotEmpty()) {
            cemWarnings.add(
                "${coverage.variants.size} camada(s)/variante(s) CEM da entidade principal " +
                    "não têm client_entity próprio no Bedrock: " +
                    coverage.variants.joinToString(", ") + "."
            )
        }
        if (coverage.notApplicable.isNotEmpty()) {
            cemWarnings.add(
                "${coverage.notApplicable.size} modelo(s) CEM não aplicáveis ao Bedrock " +
                    "(jogador, armadura/attachable, projétil ou block entity): " +
                    coverage.notApplicable.joinToString(", ") + "."
            )
        }
        if (coverage.unknown.isNotEmpty()) {
            cemWarnings.add(
                "${coverage.unknown.size} modelo(s) CEM sem mapeamento Java->Bedrock; pulados: " +
                    coverage.unknown.joinToString(", ") + "."
            )
        }
        if (cemResults.isNotEmpty()) {
            val geometryIds = mutableSetOf<String>()
            val animationIds = mutableSetOf<String>()
            val controllerIds = mutableSetOf<String>()
            val renderControllerIds = mutableSetOf<String>()
            for (result in cemResults) {
                for ((relPath, content) in result.files) {
                    val json = runCatching { JSONObject(content) }.getOrNull() ?: continue
                    when {
                        relPath.startsWith("models/entity/") ->
                            json.optJSONArray("minecraft:geometry")?.let { arr ->
                                for (i in 0 until arr.length()) {
                                    arr.optJSONObject(i)?.optJSONObject("description")
                                        ?.optString("identifier")?.takeIf { it.isNotBlank() }
                                        ?.let { geometryIds.add(it) }
                                }
                            }
                        relPath.startsWith("animations/") ->
                            json.optJSONObject("animations")?.keys()?.forEach { animationIds.add(it) }
                        relPath.startsWith("animation_controllers/") ->
                            json.optJSONObject("animation_controllers")?.keys()
                                ?.forEach { controllerIds.add(it) }
                        relPath.startsWith("render_controllers/") ->
                            json.optJSONObject("render_controllers")?.keys()
                                ?.forEach { renderControllerIds.add(it) }
                    }
                }
            }
            for (result in cemResults) {
                val entityJson = result.files["entity/${result.entityName}.entity.json"] ?: continue
                cemWarnings.addAll(
                    CemEntityConverter.validateClientEntityReferences(
                        entityJsonText = entityJson,
                        generatedFiles = generatedFiles,
                        generatedGeometryIds = geometryIds,
                        generatedAnimationIds = animationIds,
                        generatedControllerIds = controllerIds,
                        generatedRenderControllerIds = renderControllerIds,
                    ).map { "Validação final: $it" }
                )
            }
        }
        if (jemPaths.isNotEmpty() && cemConverted.isEmpty()) {
            cemWarnings.add(
                "ATENÇÃO: ${jemPaths.size} modelo(s) CEM/EMF encontrados, mas NENHUMA entidade foi " +
                    "convertida — as animações NÃO funcionarão no Bedrock. Verifique os avisos acima."
            )
        }

        // 9. Custom entity client resources (prioritizing GeckoLib/Blockbench .geo.json & .animation.json if present!)
        val geckoMatchedEntities = mutableMapOf<String, String>()
        for (entityName in entityNames) {
            val clean = BedrockIdentifierUtils.sanitizeItemOrBlockName(entityName)
            val cleanShort = clean.removeSuffix("_entity").removeSuffix("entity").trim('_')
            val matchedGeoKey = geckoGeoByBase.keys.firstOrNull { it == clean || it == cleanShort || cleanShort in it || it in cleanShort }
            val geoId = if (matchedGeoKey != null) {
                geckoMatchedEntities[clean] = geckoGeoByBase.getValue(matchedGeoKey)
                geckoGeoByBase.getValue(matchedGeoKey)
            } else {
                val geo = ModelGeometryConverter.generateDefaultEntityGeometry(modId, clean)
                writeFile(rpDir, "models/entity/$clean.geo.json", geo.bedrockGeoJson, generatedFiles, onFileProcessed)
                geo.geometryIdentifier
            }

            val matchedAnim = geckoAnimByBase[matchedGeoKey ?: clean]
                ?: geckoAnimByBase.entries.firstOrNull { it.key == cleanShort || cleanShort in it.key || it.key in cleanShort }?.value

            val renderCtrl = JSONObject().apply {
                put("format_version", "1.8.0")
                put("render_controllers", JSONObject().apply {
                    put("controller.render.$modId.$clean", JSONObject().apply {
                        put("geometry", "Geometry.default")
                        put("materials", JSONArray().put(JSONObject().put("*", "Material.default")))
                        put("textures", JSONArray().put("Texture.default"))
                    })
                })
            }
            writeFile(rpDir, "render_controllers/$clean.render_controllers.json", renderCtrl.toString(2), generatedFiles, onFileProcessed)

            val entityTex = findCustomEntityTexture(rpDir, modId, clean, cleanShort)
                ?: "textures/entity/zombie/zombie"
            val clientEntity = JSONObject().apply {
                put("format_version", "1.10.0")
                put("minecraft:client_entity", JSONObject().apply {
                    put("description", JSONObject().apply {
                        put("identifier", "$modId:$clean")
                        put("materials", JSONObject().put("default", "entity_alphatest"))
                        put("textures", JSONObject().put("default", entityTex))
                        put("geometry", JSONObject().put("default", geoId))
                        if (matchedAnim != null && matchedAnim.controllerId != null) {
                            val animsMap = JSONObject()
                            matchedAnim.animationIds.forEachIndexed { idx, animId ->
                                animsMap.put("anim_$idx", animId)
                            }
                            animsMap.put("controller", matchedAnim.controllerId)
                            put("animations", animsMap)
                            put("scripts", JSONObject().put("animate", JSONArray().put("controller")))
                        }
                        put("render_controllers", JSONArray().put("controller.render.$modId.$clean"))
                    })
                })
            }
            writeFile(rpDir, "entity/$clean.entity.json", clientEntity.toString(2), generatedFiles, onFileProcessed)
        }

        return ResourcePackOutput(
            rpDir = rpDir,
            headerUuid = headerUuid,
            headerVersion = listOf(1, 0, 0),
            blockTextureKeys = blockTextureKeys,
            itemTextureKeys = itemTextureKeys,
            customBlockGeometries = customGeometries,
            generatedFiles = generatedFiles,
            blockMaterialTextures = blockMaterialTextures,
            blockRenderMethods = blockRenderMethods,
            itemResolvedTexKeys = itemResolvedTexKeys,
            geckoEntityModels = geckoMatchedEntities,
            attachablesCount = attachablesCount,
            cemConvertedEntities = cemConverted,
            cemModelCount = jemPaths.size,
            cemWarnings = cemWarnings,
            cemConvertedModels = cemConvertedModels,
            cemCoverageSummary = if (jemPaths.isEmpty()) "" else
                CemEntityConverter.coverageOf(jemPaths.map {
                    CemEntityConverter.entityNameFromJemPath(it)
                }).summaryText(),
        )
    }

    private fun findArmorLayerTexture(
        materialName: String,
        isLeggings: Boolean,
        copiedArmorTextures: List<String>,
    ): String {
        val layerNum = if (isLeggings) "2" else "1"
        val cleanMat = materialName.lowercase()
        val exact = copiedArmorTextures.firstOrNull { tex ->
            val base = tex.substringAfterLast('/').lowercase()
            base == "${cleanMat}_layer_$layerNum" || base == "${cleanMat}_$layerNum"
        }
        if (exact != null) return exact

        val partial = copiedArmorTextures.firstOrNull { tex ->
            val base = tex.substringAfterLast('/').lowercase()
            cleanMat in base && (base.endsWith("_$layerNum") || "layer_$layerNum" in base)
        }
        if (partial != null) return partial

        return if (isLeggings) "textures/models/armor/iron_2" else "textures/models/armor/iron_1"
    }

    private fun findCustomEntityTexture(
        rpDir: File,
        modId: String,
        clean: String,
        cleanShort: String,
    ): String? {
        val candidates = listOf(
            "textures/entity/$modId/$clean.png",
            "textures/entity/$modId/$cleanShort.png",
        )
        candidates.forEach { rel ->
            if (File(rpDir, rel).exists()) return rel.removeSuffix(".png")
        }
        val entityFolder = File(rpDir, "textures/entity/$modId")
        val fuzzy = entityFolder.listFiles()
            ?.firstOrNull { it.isFile && (cleanShort in it.nameWithoutExtension || it.nameWithoutExtension in cleanShort) }
        return fuzzy?.relativeTo(rpDir)?.path?.replace('\\', '/')?.removeSuffix(".png")
    }

    private fun convertLangKeyToBedrock(
        javaKey: String,
        primaryModId: String,
        namespaces: List<String>,
    ): String {
        val allNs = (listOf(primaryModId) + namespaces).distinct()
        for (ns in allNs) {
            when {
                javaKey.startsWith("item.$ns.") -> return "item.$primaryModId:${javaKey.removePrefix("item.$ns.")}.name"
                javaKey.startsWith("block.$ns.") -> return "tile.$primaryModId:${javaKey.removePrefix("block.$ns.")}.name"
                javaKey.startsWith("entity.$ns.") -> return "entity.$primaryModId:${javaKey.removePrefix("entity.$ns.")}.name"
            }
        }
        return javaKey
    }

    private suspend fun writeFile(
        root: File,
        relPath: String,
        content: String,
        tracker: MutableList<String>,
        onFileProcessed: suspend (String) -> Unit,
    ) {
        val target = File(root, relPath)
        target.parentFile?.mkdirs()
        target.writeText(content)
        tracker.add(relPath)
        onFileProcessed("RP/$relPath")
    }

    private fun copyBinary(src: File, dst: File) {
        dst.parentFile?.mkdirs()
        src.copyTo(dst, overwrite = true)
    }
}
