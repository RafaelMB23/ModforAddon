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
) {
    /** False when the conversion produced no behavior content at all
     *  (e.g. a CEM/EMF animation pack: models/animations/textures are
     *  all Resource Pack). An empty BP (manifest + icon only) must not
     *  be packaged — it shows up nowhere useful in the game. */
    val hasContent: Boolean
        get() = convertedItemsCount > 0 || convertedBlocksCount > 0 ||
            convertedRecipesCount > 0 || convertedLootCount > 0 ||
            convertedEntitiesCount > 0 || scriptGenerated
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

        // Discover items and blocks from models/textures/bytecode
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
        for (itemName in pureItemNames) {
            currentCoroutineContext().ensureActive()
            val texKey = rpOutput.itemTextureKeys[itemName]
                ?: rpOutput.blockTextureKeys[itemName]
                ?: "apple"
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

        // 2. Blocks
        var blockCount = 0
        val cropBlocks = mutableListOf<String>()
        for (blockName in blockNames) {
            currentCoroutineContext().ensureActive()
            val texKey = rpOutput.blockTextureKeys[blockName]
                ?: rpOutput.itemTextureKeys[blockName]
                ?: "stone"
            val geoId = rpOutput.customBlockGeometries[blockName]
            val isCrop = isCropName(blockName) || report.classSummaries.any {
                it.inferredRole == "CROP_BLOCK" && blockName in it.className.lowercase()
            }
            if (isCrop) cropBlocks.add(blockName)

            val blockJson = buildBedrockBlockJson(
                modId = modId,
                blockName = blockName,
                textureKey = texKey,
                geometryId = geoId,
                isCrop = isCrop,
                enableScriptApi = config.enableScriptApi,
            )
            writeFile(bpDir, "blocks/$blockName.json", blockJson.toString(2), generatedFiles, onFileProcessed)
            blockCount++
        }

        // 3. Recipes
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

        // 4. Loot tables
        var lootCount = 0
        for (lootRel in report.assetCatalog.lootTables) {
            currentCoroutineContext().ensureActive()
            val src = File(extractedRoot, lootRel)
            if (!src.exists()) continue
            val lootName = BedrockIdentifierUtils.sanitizeItemOrBlockName(src.nameWithoutExtension)
            val subFolder = when {
                "/blocks/" in lootRel -> "blocks"
                "/entities/" in lootRel -> "entities"
                else -> "gameplay"
            }
            val converted = convertJavaLootTable(modId, src.readText())
            if (converted != null) {
                writeFile(bpDir, "loot_tables/$subFolder/$lootName.json", converted.toString(2), generatedFiles, onFileProcessed)
                lootCount++
            }
        }

        // 5. Entities
        var entityCount = 0
        for (entityName in entityNames) {
            currentCoroutineContext().ensureActive()
            val clean = BedrockIdentifierUtils.sanitizeItemOrBlockName(entityName)
            val entityJson = buildBedrockEntityJson(modId, clean)
            writeFile(bpDir, "entities/$clean.json", entityJson.toString(2), generatedFiles, onFileProcessed)
            entityCount++
        }

        // 6. Script API (main.js)
        val shouldWriteScript = config.enableScriptApi && (
            customScriptHookIds.isNotEmpty() ||
                cropBlocks.isNotEmpty() ||
                report.features.any { it.requiresScriptApi } ||
                !aiScriptPatch.isNullOrBlank()
            )

        if (shouldWriteScript) {
            val scriptContent = buildScriptApiMainJs(
                modId = modId,
                modName = report.modName,
                cropBlocks = cropBlocks,
                customHooks = customScriptHookIds,
                includeComments = config.includeTechnicalComments,
                aiScriptPatch = aiScriptPatch,
            )
            writeFile(bpDir, "scripts/main.js", scriptContent, generatedFiles, onFileProcessed)
        }

        // 7. manifest.json (written after knowing whether script module is included)
        val modules = JSONArray().apply {
            put(JSONObject().apply {
                put("type", "data")
                put("uuid", dataModuleUuid)
                put("version", JSONArray(listOf(1, 0, 0)))
                put("description", "Dados de itens, blocos, receitas e entidades convertidos")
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

        // 8. pack_icon.png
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
        geometryId: String?,
        isCrop: Boolean,
        enableScriptApi: Boolean,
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

        val components = JSONObject().apply {
            put("minecraft:destructible_by_mining", JSONObject().put("seconds_to_destroy", miningSeconds))
            put("minecraft:destructible_by_explosion", JSONObject().put("explosion_resistance", if ("obsidian" in lower) 1200.0 else 6.0))
            put("minecraft:geometry", geometryId ?: "minecraft:geometry.full_block")
            put(
                "minecraft:material_instances",
                JSONObject().put(
                    "*",
                    JSONObject().apply {
                        put("texture", textureKey)
                        put("render_method", if (isCrop || "glass" in lower || "leaves" in lower) "alpha_test" else "opaque")
                    }
                )
            )
            if (lightLevel > 0) {
                put("minecraft:light_emission", lightLevel)
            }
            if (enableScriptApi && isCrop) {
                put("minecraft:custom_components", JSONArray().put("$modId:crop_growth"))
            }
        }

        val description = JSONObject().apply {
            put("identifier", "$modId:$blockName")
            put("menu_category", JSONObject().put("category", "construction"))
            if (isCrop) {
                put("states", JSONObject().put("$modId:growth_stage", JSONArray(listOf(0, 1, 2, 3))))
            }
        }

        val blockRoot = JSONObject().apply {
            put("description", description)
            put("components", components)
        }

        return JSONObject().apply {
            put("format_version", "1.20.80")
            put("minecraft:block", blockRoot)
        }
    }

    private fun convertJavaRecipe(modId: String, recipeName: String, rawJson: String): JSONObject? {
        val java = runCatching { JSONObject(rawJson) }.getOrNull() ?: return null
        val type = java.optString("type").lowercase()
        val identifier = "$modId:$recipeName"

        return when {
            "crafting_shaped" in type -> {
                val pattern = java.optJSONArray("pattern") ?: return null
                val keyObj = java.optJSONObject("key") ?: return null
                val resultObj = java.optJSONObject("result") ?: return null
                val resultIdRaw = resultObj.optString("item").ifBlank { resultObj.optString("id") }
                if (resultIdRaw.isBlank()) return null
                val (resultId, _) = BedrockIdentifierUtils.translateJavaItemOrTag(resultIdRaw, modId)
                val count = resultObj.optInt("count", 1).coerceAtLeast(1)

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
                val resultObj = java.optJSONObject("result") ?: return null
                val resultIdRaw = resultObj.optString("item").ifBlank { resultObj.optString("id") }
                if (resultIdRaw.isBlank()) return null
                val (resultId, _) = BedrockIdentifierUtils.translateJavaItemOrTag(resultIdRaw, modId)
                val count = resultObj.optInt("count", 1).coerceAtLeast(1)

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
            "smelting" in type || "blasting" in type || "smoking" in type -> {
                val ingDesc = extractIngredientDescriptor(java.opt("ingredient"), modId) ?: return null
                val resultRaw = when (val r = java.opt("result")) {
                    is String -> r
                    is JSONObject -> r.optString("item").ifBlank { r.optString("id") }
                    else -> ""
                }
                if (resultRaw.isBlank()) return null
                val (resultId, _) = BedrockIdentifierUtils.translateJavaItemOrTag(resultRaw, modId)
                val furnaceTag = when {
                    "blasting" in type -> "blast_furnace"
                    "smoking" in type -> "smoker"
                    else -> "furnace"
                }

                JSONObject().apply {
                    put("format_version", "1.20.10")
                    put("minecraft:recipe_furnace", JSONObject().apply {
                        put("description", JSONObject().put("identifier", identifier))
                        put("tags", JSONArray().put(furnaceTag))
                        put("input", ingDesc.optString("item").ifBlank { ingDesc.optString("tag") })
                        put("output", resultId)
                    })
                }
            }
            else -> null
        }
    }

    private fun extractIngredientDescriptor(raw: Any?, modId: String): JSONObject? {
        val obj = when (raw) {
            is JSONObject -> raw
            is JSONArray -> raw.optJSONObject(0) ?: return null
            is String -> return JSONObject().put("item", BedrockIdentifierUtils.translateJavaItemOrTag(raw, modId).first)
            else -> return null
        }
        val itemRaw = obj.optString("item")
        if (itemRaw.isNotBlank()) {
            val (mapped, _) = BedrockIdentifierUtils.translateJavaItemOrTag(itemRaw, modId)
            return JSONObject().put("item", mapped)
        }
        val tagRaw = obj.optString("tag")
        if (tagRaw.isNotBlank()) {
            val (mapped, isTag) = BedrockIdentifierUtils.translateJavaItemOrTag("#$tagRaw", modId)
            return if (isTag) JSONObject().put("tag", mapped) else JSONObject().put("item", mapped)
        }
        return null
    }

    private fun convertJavaLootTable(modId: String, rawJson: String): JSONObject? {
        val java = runCatching { JSONObject(rawJson) }.getOrNull() ?: return null
        val pools = java.optJSONArray("pools") ?: return null
        val bedrockPools = JSONArray()

        for (i in 0 until pools.length()) {
            val pool = pools.optJSONObject(i) ?: continue
            val rolls = pool.optInt("rolls", 1).coerceAtLeast(1)
            val entries = pool.optJSONArray("entries") ?: continue
            val bedrockEntries = JSONArray()

            for (j in 0 until entries.length()) {
                val entry = entries.optJSONObject(j) ?: continue
                val name = entry.optString("name")
                if (name.isBlank()) continue
                val (mapped, _) = BedrockIdentifierUtils.translateJavaItemOrTag(name, modId)
                bedrockEntries.put(
                    JSONObject().apply {
                        put("type", "item")
                        put("name", mapped)
                        put("weight", entry.optInt("weight", 1).coerceAtLeast(1))
                    }
                )
            }
            if (bedrockEntries.length() > 0) {
                bedrockPools.put(
                    JSONObject().apply {
                        put("rolls", rolls)
                        put("entries", bedrockEntries)
                    }
                )
            }
        }
        if (bedrockPools.length() == 0) return null
        return JSONObject().put("pools", bedrockPools)
    }

    private fun buildBedrockEntityJson(modId: String, entityName: String): JSONObject {
        val isHostile = "boss" in entityName || "monster" in entityName || "zombie" in entityName || "guardian" in entityName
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

    private fun buildScriptApiMainJs(
        modId: String,
        modName: String,
        cropBlocks: List<String>,
        customHooks: List<String>,
        includeComments: Boolean,
        aiScriptPatch: String?,
    ): String {
        val sb = StringBuilder()
        if (includeComments) {
            sb.appendLine("// Gerado automaticamente pelo Java2Bedrock Converter")
            sb.appendLine("// Mod original: $modName ($modId)")
            sb.appendLine("// API alvo: @minecraft/server 1.14.0")
            sb.appendLine()
        }
        sb.appendLine("import { world, system } from \"@minecraft/server\";")
        sb.appendLine()
        sb.appendLine("const MOD_ID = \"$modId\";")
        sb.appendLine()
        if (cropBlocks.isNotEmpty() || customHooks.isNotEmpty()) {
            sb.appendLine("world.beforeEvents.worldInitialize.subscribe((initEvent) => {")
            if (customHooks.contains("$modId:weapon_ability")) {
                sb.appendLine("  initEvent.itemComponentRegistry.registerCustomComponent(\"$modId:weapon_ability\", {")
                sb.appendLine("    onHitEntity(event) {")
                sb.appendLine("      const target = event.hitEntity;")
                sb.appendLine("      if (target && target.isValid()) {")
                sb.appendLine("        target.addEffect(\"slowness\", 60, { amplifier: 1, showParticles: true });")
                sb.appendLine("      }")
                sb.appendLine("    }")
                sb.appendLine("  });")
            }
            if (cropBlocks.isNotEmpty()) {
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
            sb.appendLine("});")
            sb.appendLine()
        }

        if (!aiScriptPatch.isNullOrBlank()) {
            sb.appendLine("// --- Reconstrucao assistida por IA ---")
            sb.appendLine(aiScriptPatch.trim())
            sb.appendLine()
        } else {
            sb.appendLine("system.runInterval(() => {")
            sb.appendLine("  // Tick seguro reservado para mecanicas do mod $modId")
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
