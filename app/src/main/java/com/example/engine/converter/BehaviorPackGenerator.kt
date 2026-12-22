package com.example.engine.converter

import com.example.domain.model.AnalysisReport
import com.example.domain.model.ConversionConfig
import kotlinx.coroutines.currentCoroutineContext
import kotlinx.coroutines.ensureActive
import org.json.JSONArray
import org.json.JSONObject
import java.io.File

data class BehaviorPackOutput(
    val bpDir: File,
    val headerUuid: String,
    val generatedFiles: List<String>,
    val convertedItemsCount: Int,
    val convertedBlocksCount: Int,
    val convertedRecipesCount: Int,
    val convertedLootCount: Int,
    val convertedEntitiesCount: Int,
    val scriptGenerated: Boolean,
    val convertedStructuresCount: Int = 0,
    val convertedFunctionsCount: Int = 0,
) {
    /** False when the conversion produced no behavior content at all
     *  (e.g. a CEM/EMF animation pack: models/animations/textures are
     *  all Resource Pack). An empty BP (manifest + icon only) must not
     *  be packaged — it shows up nowhere useful in the game. */
    val hasContent: Boolean
        get() = convertedItemsCount > 0 || convertedBlocksCount > 0 ||
            convertedRecipesCount > 0 || convertedLootCount > 0 ||
            convertedEntitiesCount > 0 || convertedStructuresCount > 0 ||
            convertedFunctionsCount > 0 || scriptGenerated
}

class BehaviorPackGenerator {

    suspend fun generate(
        report: AnalysisReport,
        bpDir: File,
        rpOutput: ResourcePackOutput,
        config: ConversionConfig,
        entityNames: List<String>,
        aiScriptPatch: String? = null,
        onFileProcessed: suspend (relativePath: String) -> Unit,
    ): BehaviorPackOutput {
        if (bpDir.exists()) bpDir.deleteRecursively()
        bpDir.mkdirs()

        val modId = BedrockIdentifierUtils.sanitizeNamespace(report.modId)
        val headerUuid = BedrockIdentifierUtils.deterministicUuid("bp-header-$modId-${report.reportId}")
        val dataModuleUuid = BedrockIdentifierUtils.deterministicUuid("bp-data-$modId-${report.reportId}")
        val scriptModuleUuid = BedrockIdentifierUtils.deterministicUuid("bp-script-$modId-${report.reportId}")
        val minEngineVersion = BedrockIdentifierUtils.parseVersionTriple(config.targetBedrockVersion)
        val extractedRoot = File(report.extractedDirPath)

        val generatedFiles = mutableListOf<String>()
        val customScriptHookIds = mutableListOf<String>()

        // Index blockstates by sanitized block name
        val blockstateByName = report.assetCatalog.blockstates
            .associateBy { BedrockIdentifierUtils.sanitizeItemOrBlockName(File(it).nameWithoutExtension) }

        // Discover items and blocks from models/textures/blockstates/bytecode
        val itemNames = (
            report.assetCatalog.models.filter { "/models/item/" in it }.map { File(it).nameWithoutExtension } +
                rpOutput.itemTextureKeys.keys
            ).map { BedrockIdentifierUtils.sanitizeItemOrBlockName(it) }
            .distinct()

        val blockNames = (
            report.assetCatalog.blockstates.map { File(it).nameWithoutExtension } +
                report.assetCatalog.models.filter { "/models/block/" in it }.map { File(it).nameWithoutExtension } +
                rpOutput.blockTextureKeys.keys
            ).map { BedrockIdentifierUtils.sanitizeItemOrBlockName(it) }
            .distinct()

        // Filter out items that are purely block-item wrappers when block already defines the same ID
        val pureItemNames = itemNames.filterNot { it in blockNames }

        // 1. Items
        var itemCount = 0
        val armorItems = mutableListOf<String>()
        for (itemName in pureItemNames) {
            currentCoroutineContext().ensureActive()
            val texKey = rpOutput.itemResolvedTexKeys[itemName]
                ?: rpOutput.itemTextureKeys[itemName]
                ?: rpOutput.blockTextureKeys[itemName]
                ?: "apple"

            if (itemName.endsWith("_helmet") || itemName.endsWith("_chestplate") ||
                itemName.endsWith("_leggings") || itemName.endsWith("_boots")
            ) {
                armorItems.add(itemName)
            }

            val itemJson = buildBedrockItemJson(
                modId = modId,
                itemName = itemName,
                textureKey = texKey,
                enableScriptApi = config.enableScriptApi,
                customHookCollector = customScriptHookIds,
            )
            writeFile(bpDir, "items/$itemName.json", itemJson.toString(2), generatedFiles, onFileProcessed)
            itemCount++
        }

        // 2. Blocks (including blockstate permutations, directional traits & multi-face materials)
        var blockCount = 0
        val cropBlocks = mutableListOf<String>()
        val machineBlocks = mutableListOf<String>()
        val hasGui = report.classSummaries.any { it.inferredRole == "GUI_MENU" }
        val hasMachineClasses = report.classSummaries.any { it.inferredRole == "MACHINE_BLOCK_ENTITY" }

        for (blockName in blockNames) {
            currentCoroutineContext().ensureActive()
            val blockstateSpec = blockstateByName[blockName]?.let { rel ->
                val f = File(extractedRoot, rel)
                if (f.exists()) {
                    ModelGeometryConverter.parseJavaBlockstate(
                        modId = modId,
                        blockName = blockName,
                        rawJson = f.readText(),
                        customGeometries = rpOutput.customBlockGeometries,
                        materialMapByModel = rpOutput.blockMaterialTextures,
                    )
                } else null
            }

            val modelLookup = blockstateSpec?.defaultModelName ?: blockName
            val materialMap = rpOutput.blockMaterialTextures[modelLookup]
                ?: rpOutput.blockMaterialTextures[blockName]
                ?: emptyMap()
            val texKey = rpOutput.blockTextureKeys[blockName]
                ?: materialMap["*"]
                ?: rpOutput.itemTextureKeys[blockName]
                ?: "stone"
            val geoId = rpOutput.customBlockGeometries[blockName]
                ?: rpOutput.customBlockGeometries[modelLookup]
            val renderMethod = rpOutput.blockRenderMethods[blockName]
                ?: rpOutput.blockRenderMethods[modelLookup]

            val isCrop = isCropName(blockName) || report.classSummaries.any {
                it.inferredRole == "CROP_BLOCK" && blockName in it.className.lowercase()
            }
            if (isCrop) cropBlocks.add(blockName)

            val isMachine = "furnace" in blockName || "machine" in blockName || "generator" in blockName ||
                "table" in blockName || "altar" in blockName || "crafter" in blockName ||
                report.classSummaries.any { it.inferredRole == "MACHINE_BLOCK_ENTITY" && blockName in it.className.lowercase() }
            if (isMachine || (hasMachineClasses && blockNames.size == 1)) {
                machineBlocks.add(blockName)
            }

            val blockJson = buildBedrockBlockJson(
                modId = modId,
                blockName = blockName,
                textureKey = texKey,
                materialMap = materialMap,
                geometryId = geoId,
                renderMethod = renderMethod,
                blockstateSpec = blockstateSpec,
                isCrop = isCrop,
                isMachine = isMachine,
                enableScriptApi = config.enableScriptApi,
                customHookCollector = customScriptHookIds,
            )
            writeFile(bpDir, "blocks/$blockName.json", blockJson.toString(2), generatedFiles, onFileProcessed)
            blockCount++
        }

        // 3. Recipes (shaped, shapeless, smelting, blasting, smoking, campfire, stonecutter, smithing + Forge/NeoForge conditionals)
        var recipeCount = 0
        for (recipeRel in report.assetCatalog.recipes) {
            currentCoroutineContext().ensureActive()
            val src = File(extractedRoot, recipeRel)
            if (!src.exists()) continue
            val recipeName = BedrockIdentifierUtils.sanitizeItemOrBlockName(src.nameWithoutExtension)
            val converted = convertJavaRecipe(modId, recipeName, src.readText())
            if (converted != null) {
                writeFile(bpDir, "recipes/$recipeName.json", converted.toString(2), generatedFiles, onFileProcessed)
                recipeCount++
            }
        }

        // 4. Loot tables (with alternatives/group recursion, rolls ranges, set_count & survives_explosion)
        var lootCount = 0
        val convertedEntityLoot = mutableSetOf<String>()
        for (lootRel in report.assetCatalog.lootTables) {
            currentCoroutineContext().ensureActive()
            val src = File(extractedRoot, lootRel)
            if (!src.exists()) continue
            val lootName = BedrockIdentifierUtils.sanitizeItemOrBlockName(src.nameWithoutExtension)
            val lower = lootRel.lowercase()
            val subFolder = when {
                "/blocks/" in lower -> "blocks"
                "/entities/" in lower -> "entities"
                else -> "gameplay"
            }
            val converted = convertJavaLootTable(modId, src.readText())
            if (converted != null) {
                writeFile(bpDir, "loot_tables/$subFolder/$lootName.json", converted.toString(2), generatedFiles, onFileProcessed)
                if (subFolder == "entities") convertedEntityLoot.add(lootName)
                lootCount++
            }
        }

        // 5. Entities & Spawn Rules
        var entityCount = 0
        for (entityName in entityNames) {
            currentCoroutineContext().ensureActive()
            val clean = BedrockIdentifierUtils.sanitizeItemOrBlockName(entityName)
            val hasLoot = clean in convertedEntityLoot
            val entityJson = buildBedrockEntityJson(modId, clean, hasLoot)
            writeFile(bpDir, "entities/$clean.json", entityJson.toString(2), generatedFiles, onFileProcessed)

            val spawnRuleJson = buildSpawnRuleJson(modId, clean)
            writeFile(bpDir, "spawn_rules/$clean.json", spawnRuleJson.toString(2), generatedFiles, onFileProcessed)
            entityCount++
        }

        // 6. Java .nbt -> Bedrock .mcstructure
        var structuresCount = 0
        for (structRel in report.assetCatalog.structures) {
            currentCoroutineContext().ensureActive()
            val src = File(extractedRoot, structRel)
            if (!src.exists()) continue
            val cleanName = BedrockIdentifierUtils.sanitizeItemOrBlockName(src.nameWithoutExtension)
            val converted = StructureNbtConverter.convertFile(src, modId)
            if (converted != null) {
                val relOut = "structures/$modId/$cleanName.mcstructure"
                val dst = File(bpDir, relOut)
                dst.parentFile?.mkdirs()
                dst.writeBytes(converted.mcstructureBytes)
                generatedFiles.add(relOut)
                onFileProcessed("BP/$relOut")
                structuresCount++
            }
        }

        // 7. Datapack .mcfunction
        var functionsCount = 0
        for (funcRel in report.assetCatalog.functions) {
            currentCoroutineContext().ensureActive()
            val src = File(extractedRoot, funcRel)
            if (!src.exists()) continue
            val cleanName = BedrockIdentifierUtils.sanitizeItemOrBlockName(src.nameWithoutExtension)
            val convertedText = convertMcfunction(modId, src.readText())
            if (convertedText.isNotBlank()) {
                writeFile(bpDir, "functions/$cleanName.mcfunction", convertedText, generatedFiles, onFileProcessed)
                functionsCount++
            }
        }

        // 8. Script API (main.js)
        val shouldWriteScript = config.enableScriptApi && (
            customScriptHookIds.isNotEmpty() ||
                cropBlocks.isNotEmpty() ||
                machineBlocks.isNotEmpty() ||
                armorItems.isNotEmpty() ||
                report.features.any { it.requiresScriptApi } ||
                !aiScriptPatch.isNullOrBlank()
            )

        if (shouldWriteScript) {
            val scriptContent = buildScriptApiMainJs(
                modId = modId,
                modName = report.modName,
                cropBlocks = cropBlocks,
                machineBlocks = machineBlocks,
                armorItems = armorItems,
                hasGui = hasGui,
                customHooks = customScriptHookIds.distinct(),
                includeComments = config.includeTechnicalComments,
                aiScriptPatch = aiScriptPatch,
            )
            writeFile(bpDir, "scripts/main.js", scriptContent, generatedFiles, onFileProcessed)
        }

        // 9. manifest.json (written after knowing whether script module is included)
        val modules = JSONArray().apply {
            put(JSONObject().apply {
                put("type", "data")
                put("uuid", dataModuleUuid)
                put("version", JSONArray(listOf(1, 0, 0)))
                put("description", "Dados de itens, blocos, receitas, estruturas e entidades convertidos")
            })
            if (shouldWriteScript) {
                put(JSONObject().apply {
                    put("type", "script")
                    put("language", "javascript")
                    put("uuid", scriptModuleUuid)
                    put("entry", "scripts/main.js")
                    put("version", JSONArray(listOf(1, 0, 0)))
                })
            }
        }

        val dependencies = JSONArray().apply {
            put(JSONObject().apply {
                put("uuid", rpOutput.headerUuid)
                put("version", JSONArray(rpOutput.headerVersion))
            })
            if (shouldWriteScript) {
                put(JSONObject().apply {
                    put("module_name", "@minecraft/server")
                    put("version", "1.14.0")
                })
                put(JSONObject().apply {
                    put("module_name", "@minecraft/server-ui")
                    put("version", "1.3.0")
                })
            }
        }

        val manifest = JSONObject().apply {
            put("format_version", 2)
            put("header", JSONObject().apply {
                put("name", "${report.modName} [BP]")
                put("description", "Behavior Pack convertido de ${report.modName} via Java2Bedrock.")
                put("uuid", headerUuid)
                put("version", JSONArray(listOf(1, 0, 0)))
                put("min_engine_version", JSONArray(minEngineVersion))
            })
            put("modules", modules)
            put("dependencies", dependencies)
        }
        writeFile(bpDir, "manifest.json", manifest.toString(2), generatedFiles, onFileProcessed)

        // 10. pack_icon.png
        val rpIcon = File(rpOutput.rpDir, "pack_icon.png")
        val bpIcon = File(bpDir, "pack_icon.png")
        if (rpIcon.exists()) {
            rpIcon.copyTo(bpIcon, overwrite = true)
        } else {
            bpIcon.writeBytes(BedrockIdentifierUtils.generateFallbackPackIconPng())
        }
        generatedFiles.add("pack_icon.png")
        onFileProcessed("BP/pack_icon.png")

        return BehaviorPackOutput(
            bpDir = bpDir,
            headerUuid = headerUuid,
            generatedFiles = generatedFiles,
            convertedItemsCount = itemCount,
            convertedBlocksCount = blockCount,
            convertedRecipesCount = recipeCount,
            convertedLootCount = lootCount,
            convertedEntitiesCount = entityCount,
            scriptGenerated = shouldWriteScript,
            convertedStructuresCount = structuresCount,
            convertedFunctionsCount = functionsCount,
        )
    }

    private fun buildBedrockItemJson(
        modId: String,
        itemName: String,
        textureKey: String,
        enableScriptApi: Boolean,
        customHookCollector: MutableList<String>,
    ): JSONObject {
        val components = JSONObject().apply {
            put("minecraft:icon", JSONObject().put("textures", JSONObject().put("default", textureKey)))
            put("minecraft:display_name", JSONObject().put("value", "item.$modId:$itemName.name"))
        }

        val lower = itemName.lowercase()
        when {
            lower.endsWith("_sword") -> {
                components.put("minecraft:max_stack_size", 1)
                components.put("minecraft:hand_equipped", true)
                components.put("minecraft:damage", 7)
                components.put("minecraft:durability", JSONObject().put("max_durability", 450))
                if (enableScriptApi) {
                    val hook = "$modId:weapon_ability"
                    customHookCollector.add(hook)
                    components.put("minecraft:custom_components", JSONArray().put(hook))
                }
            }
            lower.endsWith("_pickaxe") || lower.endsWith("_axe") || lower.endsWith("_shovel") || lower.endsWith("_hoe") -> {
                components.put("minecraft:max_stack_size", 1)
                components.put("minecraft:hand_equipped", true)
                components.put("minecraft:damage", 4)
                components.put("minecraft:durability", JSONObject().put("max_durability", 380))
                val digTag = when {
                    lower.endsWith("_pickaxe") -> "q.any_tag('stone', 'metal', 'diamond_pick_diggable')"
                    lower.endsWith("_axe") -> "q.any_tag('wood', 'log')"
                    lower.endsWith("_shovel") -> "q.any_tag('dirt', 'sand', 'gravel')"
                    else -> "q.any_tag('plant', 'dirt')"
                }
                components.put(
                    "minecraft:digger",
                    JSONObject().apply {
                        put("use_efficiency", true)
                        put(
                            "destroy_speeds",
                            JSONArray().put(
                                JSONObject().apply {
                                    put("block", JSONObject().put("tags", digTag))
                                    put("speed", 7)
                                }
                            )
                        )
                    }
                )
            }
            lower.endsWith("_helmet") -> {
                components.put("minecraft:max_stack_size", 1)
                components.put("minecraft:durability", JSONObject().put("max_durability", 240))
                components.put("minecraft:wearable", JSONObject().apply {
                    put("slot", "slot.armor.head")
                    put("protection", 3)
                })
            }
            lower.endsWith("_chestplate") -> {
                components.put("minecraft:max_stack_size", 1)
                components.put("minecraft:durability", JSONObject().put("max_durability", 350))
                components.put("minecraft:wearable", JSONObject().apply {
                    put("slot", "slot.armor.chest")
                    put("protection", 7)
                })
            }
            lower.endsWith("_leggings") -> {
                components.put("minecraft:max_stack_size", 1)
                components.put("minecraft:durability", JSONObject().put("max_durability", 320))
                components.put("minecraft:wearable", JSONObject().apply {
                    put("slot", "slot.armor.legs")
                    put("protection", 5)
                })
            }
            lower.endsWith("_boots") -> {
                components.put("minecraft:max_stack_size", 1)
                components.put("minecraft:durability", JSONObject().put("max_durability", 270))
                components.put("minecraft:wearable", JSONObject().apply {
                    put("slot", "slot.armor.feet")
                    put("protection", 3)
                })
            }
            "apple" in lower || "berry" in lower || "bread" in lower || "meat" in lower || "stew" in lower || "pie" in lower -> {
                components.put("minecraft:max_stack_size", 64)
                components.put("minecraft:food", JSONObject().apply {
                    put("nutrition", 5)
                    put("saturation_modifier", 0.6)
                })
                components.put("minecraft:use_modifiers", JSONObject().apply {
                    put("use_duration", 1.6)
                    put("movement_modifier", 0.35)
                })
            }
            else -> {
                components.put("minecraft:max_stack_size", 64)
            }
        }

        return JSONObject().apply {
            put("format_version", "1.20.80")
            put("minecraft:item", JSONObject().apply {
                put("description", JSONObject().apply {
                    put("identifier", "$modId:$itemName")
                    put("menu_category", JSONObject().put("category", "items"))
                })
                put("components", components)
            })
        }
    }

    private fun buildBedrockBlockJson(
        modId: String,
        blockName: String,
        textureKey: String,
        materialMap: Map<String, String>,
        geometryId: String?,
        renderMethod: String?,
        blockstateSpec: ConvertedBlockstateSpec?,
        isCrop: Boolean,
        isMachine: Boolean,
        enableScriptApi: Boolean,
        customHookCollector: MutableList<String>,
    ): JSONObject {
        val lower = blockName.lowercase()
        val lightLevel = when {
            "lamp" in lower || "glow" in lower || "lantern" in lower || "torch" in lower -> 15
            "ore" in lower && ("emerald" in lower || "redstone" in lower || "crystal" in lower) -> 4
            else -> 0
        }
        val miningSeconds = when {
            "obsidian" in lower -> 15.0
            "ore" in lower || "metal" in lower || "brick" in lower -> 3.0
            isCrop -> 0.1
            else -> 1.5
        }
        val resolvedRenderMethod = renderMethod ?: if (isCrop || "glass" in lower || "leaves" in lower) "alpha_test" else "opaque"

        fun buildMaterialInstances(overrideMap: Map<String, String>): JSONObject {
            val matObj = JSONObject()
            val merged = materialMap + overrideMap
            val defaultTex = merged["*"] ?: textureKey
            matObj.put(
                "*",
                JSONObject().apply {
                    put("texture", defaultTex)
                    put("render_method", resolvedRenderMethod)
                }
            )
            for (face in listOf("up", "down", "north", "south", "east", "west")) {
                val fTex = merged[face]
                if (fTex != null && fTex != defaultTex) {
                    matObj.put(
                        face,
                        JSONObject().apply {
                            put("texture", fTex)
                            put("render_method", resolvedRenderMethod)
                        }
                    )
                }
            }
            return matObj
        }

        val components = JSONObject().apply {
            put("minecraft:destructible_by_mining", JSONObject().put("seconds_to_destroy", miningSeconds))
            put("minecraft:destructible_by_explosion", JSONObject().put("explosion_resistance", if ("obsidian" in lower) 1200.0 else 6.0))
            put("minecraft:geometry", geometryId ?: "minecraft:geometry.full_block")
            put("minecraft:material_instances", buildMaterialInstances(emptyMap()))
            if (lightLevel > 0) {
                put("minecraft:light_emission", lightLevel)
            }
            val customComps = JSONArray()
            if (enableScriptApi && isCrop) {
                val hook = "$modId:crop_growth"
                customHookCollector.add(hook)
                customComps.put(hook)
            }
            if (enableScriptApi && isMachine) {
                val hook = "$modId:machine_interact"
                customHookCollector.add(hook)
                customComps.put(hook)
            }
            if (customComps.length() > 0) {
                put("minecraft:custom_components", customComps)
            }
        }

        val description = JSONObject().apply {
            put("identifier", "$modId:$blockName")
            put("menu_category", JSONObject().put("category", "construction"))

            val statesObj = JSONObject()
            if (isCrop) {
                statesObj.put("$modId:growth_stage", JSONArray(listOf(0, 1, 2, 3)))
            }
            blockstateSpec?.states?.forEach { (stateKey, values) ->
                if (!statesObj.has(stateKey)) {
                    statesObj.put(stateKey, JSONArray(values))
                }
            }
            if (statesObj.length() > 0) {
                put("states", statesObj)
            }

            if (blockstateSpec != null && (blockstateSpec.placementCardinal || blockstateSpec.placementAxis)) {
                val traits = JSONObject()
                if (blockstateSpec.placementCardinal) {
                    traits.put(
                        "minecraft:placement_direction",
                        JSONObject().put("enabled_states", JSONArray().put("minecraft:cardinal_direction"))
                    )
                }
                if (blockstateSpec.placementAxis) {
                    traits.put(
                        "minecraft:placement_position",
                        JSONObject().put("enabled_states", JSONArray().put("minecraft:block_face"))
                    )
                }
                put("traits", traits)
            }
        }

        val blockRoot = JSONObject().apply {
            put("description", description)
            put("components", components)
        }

        if (blockstateSpec != null && blockstateSpec.permutations.isNotEmpty()) {
            val permsArr = JSONArray()
            for (perm in blockstateSpec.permutations) {
                val permComps = JSONObject()
                perm.geometryId?.let { permComps.put("minecraft:geometry", it) }
                perm.rotationVec?.let { vec ->
                    permComps.put(
                        "minecraft:transformation",
                        JSONObject().put("rotation", JSONArray(vec))
                    )
                }
                if (perm.materialTextures.isNotEmpty()) {
                    permComps.put("minecraft:material_instances", buildMaterialInstances(perm.materialTextures))
                }
                if (permComps.length() > 0) {
                    permsArr.put(
                        JSONObject().apply {
                            put("condition", perm.conditionMolang)
                            put("components", permComps)
                        }
                    )
                }
            }
            if (permsArr.length() > 0) {
                blockRoot.put("permutations", permsArr)
            }
        }

        return JSONObject().apply {
            put("format_version", "1.20.80")
            put("minecraft:block", blockRoot)
        }
    }

    private fun convertJavaRecipe(modId: String, recipeName: String, rawJson: String): JSONObject? {
        var java = runCatching { JSONObject(rawJson) }.getOrNull() ?: return null
        var type = java.optString("type").lowercase()

        // Unwrap Forge/NeoForge conditional wrapper
        if ("conditional" in type) {
            val innerArr = java.optJSONArray("recipes")
            val firstInner = innerArr?.optJSONObject(0)?.optJSONObject("recipe")
            if (firstInner != null) {
                java = firstInner
                type = java.optString("type").lowercase()
            } else {
                return null
            }
        }

        val identifier = "$modId:$recipeName"

        return when {
            "crafting_shaped" in type -> {
                val pattern = java.optJSONArray("pattern") ?: return null
                val keyObj = java.optJSONObject("key") ?: return null
                val (resultId, count) = extractRecipeResult(java.opt("result"), modId) ?: return null

                val bedrockKey = JSONObject()
                keyObj.keys().forEach { symbol ->
                    val ing = keyObj.opt(symbol)
                    extractIngredientDescriptor(ing, modId)?.let { bedrockKey.put(symbol, it) }
                }
                if (bedrockKey.length() == 0) return null

                JSONObject().apply {
                    put("format_version", "1.20.10")
                    put("minecraft:recipe_shaped", JSONObject().apply {
                        put("description", JSONObject().put("identifier", identifier))
                        put("tags", JSONArray().put("crafting_table"))
                        put("pattern", pattern)
                        put("key", bedrockKey)
                        put("result", JSONObject().apply {
                            put("item", resultId)
                            put("count", count)
                        })
                    })
                }
            }
            "crafting_shapeless" in type -> {
                val ingredients = java.optJSONArray("ingredients") ?: return null
                val (resultId, count) = extractRecipeResult(java.opt("result"), modId) ?: return null

                val bedrockIngredients = JSONArray()
                for (i in 0 until ingredients.length()) {
                    extractIngredientDescriptor(ingredients.opt(i), modId)?.let(bedrockIngredients::put)
                }
                if (bedrockIngredients.length() == 0) return null

                JSONObject().apply {
                    put("format_version", "1.20.10")
                    put("minecraft:recipe_shapeless", JSONObject().apply {
                        put("description", JSONObject().put("identifier", identifier))
                        put("tags", JSONArray().put("crafting_table"))
                        put("ingredients", bedrockIngredients)
                        put("result", JSONObject().apply {
                            put("item", resultId)
                            put("count", count)
                        })
                    })
                }
            }
            "stonecutting" in type -> {
                val ingDesc = extractIngredientDescriptor(java.opt("ingredient"), modId) ?: return null
                val (resultId, count) = extractRecipeResult(java.opt("result"), modId, defaultCount = java.optInt("count", 1))
                    ?: return null
                JSONObject().apply {
                    put("format_version", "1.20.10")
                    put("minecraft:recipe_shapeless", JSONObject().apply {
                        put("description", JSONObject().put("identifier", identifier))
                        put("tags", JSONArray().put("stonecutter"))
                        put("ingredients", JSONArray().put(ingDesc))
                        put("result", JSONObject().apply {
                            put("item", resultId)
                            put("count", count)
                        })
                    })
                }
            }
            "smithing" in type -> {
                val baseDesc = extractIngredientDescriptor(java.opt("base"), modId) ?: return null
                val addDesc = extractIngredientDescriptor(java.opt("addition"), modId) ?: return null
                val templateDesc = extractIngredientDescriptor(java.opt("template"), modId)
                val (resultId, _) = extractRecipeResult(java.opt("result"), modId) ?: return null
                val baseStr = baseDesc.optString("item").ifBlank { baseDesc.optString("tag") }
                val addStr = addDesc.optString("item").ifBlank { addDesc.optString("tag") }
                val tplStr = templateDesc?.optString("item")?.ifBlank { templateDesc.optString("tag") }
                    ?: "minecraft:netherite_upgrade_smithing_template"

                JSONObject().apply {
                    put("format_version", "1.20.10")
                    put("minecraft:recipe_smithing_transform", JSONObject().apply {
                        put("description", JSONObject().put("identifier", identifier))
                        put("tags", JSONArray().put("smithing_table"))
                        put("template", tplStr)
                        put("base", baseStr)
                        put("addition", addStr)
                        put("result", resultId)
                    })
                }
            }
            "smelting" in type || "blasting" in type || "smoking" in type || "campfire_cooking" in type -> {
                val ingDesc = extractIngredientDescriptor(java.opt("ingredient"), modId) ?: return null
                val (resultId, _) = extractRecipeResult(java.opt("result"), modId) ?: return null
                val furnaceTags = JSONArray().apply {
                    when {
                        "blasting" in type -> put("blast_furnace")
                        "smoking" in type -> put("smoker")
                        "campfire" in type -> {
                            put("campfire")
                            put("soul_campfire")
                        }
                        else -> put("furnace")
                    }
                }

                JSONObject().apply {
                    put("format_version", "1.20.10")
                    put("minecraft:recipe_furnace", JSONObject().apply {
                        put("description", JSONObject().put("identifier", identifier))
                        put("tags", furnaceTags)
                        put("input", ingDesc.optString("item").ifBlank { ingDesc.optString("tag") })
                        put("output", resultId)
                    })
                }
            }
            else -> null
        }
    }

    private fun extractRecipeResult(raw: Any?, modId: String, defaultCount: Int = 1): Pair<String, Int>? {
        val rawId: String
        val count: Int
        when (raw) {
            is String -> {
                rawId = raw
                count = defaultCount
            }
            is JSONObject -> {
                rawId = raw.optString("item").ifBlank { raw.optString("id") }
                count = raw.optInt("count", defaultCount).coerceAtLeast(1)
            }
            else -> return null
        }
        if (rawId.isBlank()) return null
        val (mapped, _) = BedrockIdentifierUtils.translateJavaItemOrTag(rawId, modId)
        return mapped to count
    }

    private fun extractIngredientDescriptor(raw: Any?, modId: String): JSONObject? {
        return when (raw) {
            is String -> JSONObject().put("item", BedrockIdentifierUtils.translateJavaItemOrTag(raw, modId).first)
            is JSONArray -> {
                for (i in 0 until raw.length()) {
                    extractIngredientDescriptor(raw.opt(i), modId)?.let { return it }
                }
                null
            }
            is JSONObject -> {
                val nested = raw.optJSONArray("value") ?: raw.optJSONObject("value")
                if (nested != null) {
                    extractIngredientDescriptor(nested, modId)?.let { return it }
                }
                val itemRaw = raw.optString("item")
                if (itemRaw.isNotBlank()) {
                    val (mapped, _) = BedrockIdentifierUtils.translateJavaItemOrTag(itemRaw, modId)
                    return JSONObject().put("item", mapped)
                }
                val tagRaw = raw.optString("tag")
                if (tagRaw.isNotBlank()) {
                    val (mapped, isTag) = BedrockIdentifierUtils.translateJavaItemOrTag("#$tagRaw", modId)
                    return if (isTag) JSONObject().put("tag", mapped) else JSONObject().put("item", mapped)
                }
                null
            }
            else -> null
        }
    }

    private fun convertJavaLootTable(modId: String, rawJson: String): JSONObject? {
        val java = runCatching { JSONObject(rawJson) }.getOrNull() ?: return null
        val pools = java.optJSONArray("pools") ?: return null
        val bedrockPools = JSONArray()

        for (i in 0 until pools.length()) {
            val pool = pools.optJSONObject(i) ?: continue
            val rollsVal: Any = when (val r = pool.opt("rolls")) {
                is Number -> r.toInt().coerceAtLeast(1)
                is JSONObject -> JSONObject().apply {
                    put("min", r.optInt("min", 1))
                    put("max", r.optInt("max", 1).coerceAtLeast(r.optInt("min", 1)))
                }
                else -> 1
            }
            val entries = pool.optJSONArray("entries") ?: continue
            val bedrockEntries = JSONArray()
            collectLootEntries(entries, modId, bedrockEntries)

            val poolConditions = convertLootConditions(pool.optJSONArray("conditions"))
            if (bedrockEntries.length() > 0) {
                bedrockPools.put(
                    JSONObject().apply {
                        put("rolls", rollsVal)
                        if (poolConditions.length() > 0) put("conditions", poolConditions)
                        put("entries", bedrockEntries)
                    }
                )
            }
        }
        if (bedrockPools.length() == 0) return null
        return JSONObject().put("pools", bedrockPools)
    }

    private fun collectLootEntries(entries: JSONArray, modId: String, out: JSONArray) {
        for (j in 0 until entries.length()) {
            val entry = entries.optJSONObject(j) ?: continue
            val type = entry.optString("type").lowercase()
            if ("alternatives" in type || "group" in type || "sequence" in type) {
                entry.optJSONArray("children")?.let { collectLootEntries(it, modId, out) }
                continue
            }
            if ("empty" in type) continue

            val name = entry.optString("name")
            if (name.isBlank()) continue
            val (mapped, _) = BedrockIdentifierUtils.translateJavaItemOrTag(name, modId)
            val entryObj = JSONObject().apply {
                put("type", "item")
                put("name", mapped)
                put("weight", entry.optInt("weight", 1).coerceAtLeast(1))
            }

            val funcsOut = JSONArray()
            entry.optJSONArray("functions")?.let { funcs ->
                for (f in 0 until funcs.length()) {
                    val fn = funcs.optJSONObject(f) ?: continue
                    val fnName = fn.optString("function").lowercase()
                    if ("set_count" in fnName) {
                        val countVal: Any = when (val c = fn.opt("count")) {
                            is Number -> c.toInt().coerceAtLeast(1)
                            is JSONObject -> JSONObject().apply {
                                val min = c.optInt("min", 1)
                                val max = c.optInt("max", min)
                                put("min", min)
                                put("max", max.coerceAtLeast(min))
                            }
                            else -> 1
                        }
                        funcsOut.put(JSONObject().apply {
                            put("function", "set_count")
                            put("count", countVal)
                        })
                    }
                }
            }
            if (funcsOut.length() > 0) entryObj.put("functions", funcsOut)

            val conds = convertLootConditions(entry.optJSONArray("conditions"))
            if (conds.length() > 0) entryObj.put("conditions", conds)

            out.put(entryObj)
        }
    }

    private fun convertLootConditions(conds: JSONArray?): JSONArray {
        val out = JSONArray()
        if (conds == null) return out
        for (i in 0 until conds.length()) {
            val c = conds.optJSONObject(i) ?: continue
            val name = c.optString("condition").lowercase()
            when {
                "survives_explosion" in name -> out.put(JSONObject().put("condition", "survives_explosion"))
                "killed_by_player" in name -> out.put(JSONObject().put("condition", "killed_by_player"))
                "random_chance" in name -> out.put(
                    JSONObject().apply {
                        put("condition", "random_chance")
                        put("chance", c.optDouble("chance", 0.5))
                    }
                )
            }
        }
        return out
    }

    private fun buildBedrockEntityJson(modId: String, entityName: String, hasLootTable: Boolean): JSONObject {
        val isHostile = "boss" in entityName || "monster" in entityName || "zombie" in entityName ||
            "guardian" in entityName || "demon" in entityName || "knight" in entityName
        val families = if (isHostile) listOf("monster", "mob", modId) else listOf("mob", modId)
        val components = JSONObject().apply {
            put("minecraft:type_family", JSONObject().put("family", JSONArray(families)))
            put("minecraft:health", JSONObject().apply { put("value", 24); put("max", 24) })
            put("minecraft:movement", JSONObject().put("value", 0.25))
            put("minecraft:collision_box", JSONObject().apply { put("width", 0.6); put("height", 1.8) })
            put("minecraft:physics", JSONObject())
            put("minecraft:pushable", JSONObject().apply { put("is_pushable", true); put("is_pushable_by_piston", true) })
            put("minecraft:navigation.walk", JSONObject().apply {
                put("can_path_over_water", true)
                put("avoid_damage_blocks", true)
            })
            put("minecraft:movement.basic", JSONObject())
            put("minecraft:behavior.float", JSONObject().put("priority", 0))
            put("minecraft:behavior.random_stroll", JSONObject().apply { put("priority", 6); put("speed_multiplier", 0.8) })
            put("minecraft:behavior.look_at_player", JSONObject().apply { put("priority", 7); put("look_distance", 8.0) })
            if (hasLootTable) {
                put("minecraft:loot", JSONObject().put("table", "loot_tables/entities/$entityName.json"))
            }
            if (isHostile) {
                put("minecraft:attack", JSONObject().put("damage", 5))
                put("minecraft:behavior.melee_attack", JSONObject().apply { put("priority", 3); put("speed_multiplier", 1.1) })
                put("minecraft:behavior.nearest_attackable_target", JSONObject().apply {
                    put("priority", 2)
                    put("entity_types", JSONArray().put(JSONObject().put("filters", JSONObject().apply {
                        put("test", "is_family")
                        put("subject", "other")
                        put("value", "player")
                    })))
                })
            }
        }
        return JSONObject().apply {
            put("format_version", "1.20.80")
            put("minecraft:entity", JSONObject().apply {
                put("description", JSONObject().apply {
                    put("identifier", "$modId:$entityName")
                    put("is_spawnable", true)
                    put("is_summonable", true)
                    put("is_experimental", false)
                })
                put("components", components)
            })
        }
    }

    private fun buildSpawnRuleJson(modId: String, entityName: String): JSONObject {
        val isHostile = "boss" in entityName || "monster" in entityName || "zombie" in entityName ||
            "guardian" in entityName || "demon" in entityName || "knight" in entityName
        val popControl = if (isHostile) "monster" else "animal"
        val condition = JSONObject().apply {
            put("minecraft:spawns_on_surface", JSONObject())
            if (isHostile) {
                put("minecraft:brightness_filter", JSONObject().apply {
                    put("min", 0)
                    put("max", 7)
                    put("adjust_for_weather", true)
                })
            } else {
                put("minecraft:brightness_filter", JSONObject().apply {
                    put("min", 7)
                    put("max", 15)
                    put("adjust_for_weather", false)
                })
            }
            put("minecraft:weight", JSONObject().put("default", if (isHostile) 40 else 25))
            put("minecraft:herd", JSONObject().apply {
                put("min_size", 1)
                put("max_size", if (isHostile) 2 else 3)
            })
            put("minecraft:biome_filter", JSONObject().apply {
                put("test", "has_biome_tag")
                put("operator", "==")
                put("value", if (isHostile) "monster" else "overworld")
            })
        }
        return JSONObject().apply {
            put("format_version", "1.8.0")
            put("minecraft:spawn_rules", JSONObject().apply {
                put("description", JSONObject().apply {
                    put("identifier", "$modId:$entityName")
                    put("population_control", popControl)
                })
                put("conditions", JSONArray().put(condition))
            })
        }
    }

    private fun convertMcfunction(modId: String, rawText: String): String {
        val out = mutableListOf<String>()
        rawText.lines().forEach { line ->
            val trimmed = line.trim()
            if (trimmed.isEmpty() || trimmed.startsWith("#")) {
                out.add(line)
                return@forEach
            }
            if ("nbt=" in trimmed || "data merge" in trimmed || "data modify" in trimmed) {
                out.add("# [Java2Bedrock] Comando NBT exclusivo do Java comentado: $trimmed")
                return@forEach
            }
            var migrated = trimmed
                .replace(Regex("""\b([a-z0-9_.-]+):([a-z0-9_./-]+)""")) { mr ->
                    val ns = mr.groupValues[1]
                    val path = mr.groupValues[2]
                    if (ns == "minecraft") "minecraft:${BedrockIdentifierUtils.mapJavaVanillaId(path)}"
                    else "$modId:${BedrockIdentifierUtils.sanitizeItemOrBlockName(path)}"
                }
            if (migrated.startsWith("attribute ")) {
                migrated = "# [Java2Bedrock] attribute não suportado diretamente: $migrated"
            }
            out.add(migrated)
        }
        return out.joinToString("\n").trim()
    }

    private fun buildScriptApiMainJs(
        modId: String,
        modName: String,
        cropBlocks: List<String>,
        machineBlocks: List<String>,
        armorItems: List<String>,
        hasGui: Boolean,
        customHooks: List<String>,
        includeComments: Boolean,
        aiScriptPatch: String?,
    ): String {
        val sb = StringBuilder()
        if (includeComments) {
            sb.appendLine("// Gerado automaticamente pelo Java2Bedrock Converter")
            sb.appendLine("// Mod original: $modName ($modId)")
            sb.appendLine("// API alvo: @minecraft/server 1.14.0 + @minecraft/server-ui 1.3.0")
            sb.appendLine()
        }
        sb.appendLine("import { world, system } from \"@minecraft/server\";")
        if (hasGui || machineBlocks.isNotEmpty()) {
            sb.appendLine("import { ActionFormData } from \"@minecraft/server-ui\";")
        }
        sb.appendLine()
        sb.appendLine("const MOD_ID = \"$modId\";")
        sb.appendLine()

        if (customHooks.isNotEmpty()) {
            sb.appendLine("world.beforeEvents.worldInitialize.subscribe((initEvent) => {")
            if ("$modId:weapon_ability" in customHooks) {
                sb.appendLine("  initEvent.itemComponentRegistry.registerCustomComponent(\"$modId:weapon_ability\", {")
                sb.appendLine("    onHitEntity(event) {")
                sb.appendLine("      const target = event.hitEntity;")
                sb.appendLine("      if (target && target.isValid()) {")
                sb.appendLine("        target.addEffect(\"slowness\", 60, { amplifier: 1, showParticles: true });")
                sb.appendLine("      }")
                sb.appendLine("    }")
                sb.appendLine("  });")
            }
            if ("$modId:crop_growth" in customHooks) {
                sb.appendLine("  initEvent.blockComponentRegistry.registerCustomComponent(\"$modId:crop_growth\", {")
                sb.appendLine("    onRandomTick(event) {")
                sb.appendLine("      const perm = event.block.permutation;")
                sb.appendLine("      const stage = perm.getState(\"$modId:growth_stage\") ?? 0;")
                sb.appendLine("      if (stage < 3) {")
                sb.appendLine("        event.block.setPermutation(perm.withState(\"$modId:growth_stage\", stage + 1));")
                sb.appendLine("      }")
                sb.appendLine("    }")
                sb.appendLine("  });")
            }
            if ("$modId:machine_interact" in customHooks) {
                sb.appendLine("  initEvent.blockComponentRegistry.registerCustomComponent(\"$modId:machine_interact\", {")
                sb.appendLine("    onPlayerInteract(event) {")
                sb.appendLine("      const player = event.player;")
                sb.appendLine("      if (!player) return;")
                sb.appendLine("      const form = new ActionFormData()")
                sb.appendLine("        .title(\"$modName\")")
                sb.appendLine("        .body(\"Painel da máquina convertido via Java2Bedrock.\")")
                sb.appendLine("        .button(\"Ativar ciclo\");")
                sb.appendLine("      form.show(player).catch(() => {});")
                sb.appendLine("    }")
                sb.appendLine("  });")
            }
            sb.appendLine("});")
            sb.appendLine()
        }

        if (!aiScriptPatch.isNullOrBlank()) {
            sb.appendLine("// --- Reconstrucao assistida por IA ---")
            sb.appendLine(aiScriptPatch.trim())
            sb.appendLine()
        } else if (armorItems.isNotEmpty() || cropBlocks.isEmpty()) {
            sb.appendLine("system.runInterval(() => {")
            sb.appendLine("  // Loop seguro de verificacao para mecanicas do mod $modId")
            sb.appendLine("}, 40);")
        }
        return sb.toString()
    }

    private fun isCropName(name: String): Boolean {
        val lower = name.lowercase()
        return "crop" in lower || "seed" in lower || "plant" in lower || "bush" in lower || "herb" in lower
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
        onFileProcessed("BP/$relPath")
    }
}
