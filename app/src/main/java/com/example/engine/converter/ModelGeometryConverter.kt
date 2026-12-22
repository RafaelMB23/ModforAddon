package com.example.engine.converter

import org.json.JSONArray
import org.json.JSONObject
import java.io.File

data class ConvertedGeometryResult(
    val geometryIdentifier: String,
    val bedrockGeoJson: String,
    val cubeCount: Int,
    /** Face-slot -> sanitized texture key (e.g. "up" -> "mod_top", "north" -> "mod_front", "*" -> "mod_side"). */
    val materialTextures: Map<String, String> = emptyMap(),
    val renderMethod: String? = null,
)

data class ConvertedBlockPermutation(
    val conditionMolang: String,
    val geometryId: String?,
    val rotationVec: List<Int>?,
    val materialTextures: Map<String, String>,
)

data class ConvertedBlockstateSpec(
    val states: Map<String, List<Any>>,
    val permutations: List<ConvertedBlockPermutation>,
    val defaultModelName: String?,
    val placementCardinal: Boolean,
    val placementAxis: Boolean,
)

object ModelGeometryConverter {

    private val VANILLA_PARENT_TEMPLATES: Map<String, String> by lazy {
        mapOf(
            "block/cube_all" to """{"textures":{"all":"#all"},"elements":[{"from":[0,0,0],"to":[16,16,16],"faces":{"down":{"uv":[0,0,16,16],"texture":"#all"},"up":{"uv":[0,0,16,16],"texture":"#all"},"north":{"uv":[0,0,16,16],"texture":"#all"},"south":{"uv":[0,0,16,16],"texture":"#all"},"west":{"uv":[0,0,16,16],"texture":"#all"},"east":{"uv":[0,0,16,16],"texture":"#all"}}}]}""",
            "block/cube_column" to """{"elements":[{"from":[0,0,0],"to":[16,16,16],"faces":{"down":{"uv":[0,0,16,16],"texture":"#end"},"up":{"uv":[0,0,16,16],"texture":"#end"},"north":{"uv":[0,0,16,16],"texture":"#side"},"south":{"uv":[0,0,16,16],"texture":"#side"},"west":{"uv":[0,0,16,16],"texture":"#side"},"east":{"uv":[0,0,16,16],"texture":"#side"}}}]}""",
            "block/cube_column_horizontal" to """{"elements":[{"from":[0,0,0],"to":[16,16,16],"faces":{"down":{"uv":[0,0,16,16],"texture":"#side"},"up":{"uv":[0,0,16,16],"texture":"#side"},"north":{"uv":[0,0,16,16],"texture":"#end"},"south":{"uv":[0,0,16,16],"texture":"#end"},"west":{"uv":[0,0,16,16],"texture":"#side"},"east":{"uv":[0,0,16,16],"texture":"#side"}}}]}""",
            "block/cube_bottom_top" to """{"elements":[{"from":[0,0,0],"to":[16,16,16],"faces":{"down":{"uv":[0,0,16,16],"texture":"#bottom"},"up":{"uv":[0,0,16,16],"texture":"#top"},"north":{"uv":[0,0,16,16],"texture":"#side"},"south":{"uv":[0,0,16,16],"texture":"#side"},"west":{"uv":[0,0,16,16],"texture":"#side"},"east":{"uv":[0,0,16,16],"texture":"#side"}}}]}""",
            "block/orientable" to """{"elements":[{"from":[0,0,0],"to":[16,16,16],"faces":{"down":{"uv":[0,0,16,16],"texture":"#top"},"up":{"uv":[0,0,16,16],"texture":"#top"},"north":{"uv":[0,0,16,16],"texture":"#front"},"south":{"uv":[0,0,16,16],"texture":"#side"},"west":{"uv":[0,0,16,16],"texture":"#side"},"east":{"uv":[0,0,16,16],"texture":"#side"}}}]}""",
            "block/orientable_with_bottom" to """{"elements":[{"from":[0,0,0],"to":[16,16,16],"faces":{"down":{"uv":[0,0,16,16],"texture":"#bottom"},"up":{"uv":[0,0,16,16],"texture":"#top"},"north":{"uv":[0,0,16,16],"texture":"#front"},"south":{"uv":[0,0,16,16],"texture":"#side"},"west":{"uv":[0,0,16,16],"texture":"#side"},"east":{"uv":[0,0,16,16],"texture":"#side"}}}]}""",
            "block/cube" to """{"elements":[{"from":[0,0,0],"to":[16,16,16],"faces":{"down":{"uv":[0,0,16,16],"texture":"#down"},"up":{"uv":[0,0,16,16],"texture":"#up"},"north":{"uv":[0,0,16,16],"texture":"#north"},"south":{"uv":[0,0,16,16],"texture":"#south"},"west":{"uv":[0,0,16,16],"texture":"#west"},"east":{"uv":[0,0,16,16],"texture":"#east"}}}]}""",
            "block/slab" to """{"elements":[{"from":[0,0,0],"to":[16,8,16],"faces":{"down":{"uv":[0,0,16,16],"texture":"#bottom"},"up":{"uv":[0,0,16,16],"texture":"#top"},"north":{"uv":[0,8,16,16],"texture":"#side"},"south":{"uv":[0,8,16,16],"texture":"#side"},"west":{"uv":[0,8,16,16],"texture":"#side"},"east":{"uv":[0,8,16,16],"texture":"#side"}}}]}""",
            "block/slab_top" to """{"elements":[{"from":[0,8,0],"to":[16,16,16],"faces":{"down":{"uv":[0,0,16,16],"texture":"#bottom"},"up":{"uv":[0,0,16,16],"texture":"#top"},"north":{"uv":[0,0,16,8],"texture":"#side"},"south":{"uv":[0,0,16,8],"texture":"#side"},"west":{"uv":[0,0,16,8],"texture":"#side"},"east":{"uv":[0,0,16,8],"texture":"#side"}}}]}""",
            "block/stairs" to """{"elements":[{"from":[0,0,0],"to":[16,8,16],"faces":{"down":{"uv":[0,0,16,16],"texture":"#bottom"},"up":{"uv":[0,0,16,16],"texture":"#top"},"north":{"uv":[0,8,16,16],"texture":"#side"},"south":{"uv":[0,8,16,16],"texture":"#side"},"west":{"uv":[0,8,16,16],"texture":"#side"},"east":{"uv":[0,8,16,16],"texture":"#side"}}},{"from":[8,8,0],"to":[16,16,16],"faces":{"up":{"uv":[8,0,16,16],"texture":"#top"},"north":{"uv":[0,0,8,8],"texture":"#side"},"south":{"uv":[8,0,16,8],"texture":"#side"},"west":{"uv":[0,0,16,8],"texture":"#side"},"east":{"uv":[0,0,16,8],"texture":"#side"}}}]}""",
            "block/carpet" to """{"elements":[{"from":[0,0,0],"to":[16,1,16],"faces":{"down":{"uv":[0,0,16,16],"texture":"#wool"},"up":{"uv":[0,0,16,16],"texture":"#wool"},"north":{"uv":[0,15,16,16],"texture":"#wool"},"south":{"uv":[0,15,16,16],"texture":"#wool"},"west":{"uv":[0,15,16,16],"texture":"#wool"},"east":{"uv":[0,15,16,16],"texture":"#wool"}}}]}""",
            "block/pressure_plate_up" to """{"elements":[{"from":[1,0,1],"to":[15,1,15],"faces":{"down":{"uv":[1,1,15,15],"texture":"#texture"},"up":{"uv":[1,1,15,15],"texture":"#texture"},"north":{"uv":[1,15,15,16],"texture":"#texture"},"south":{"uv":[1,15,15,16],"texture":"#texture"},"west":{"uv":[1,15,15,16],"texture":"#texture"},"east":{"uv":[1,15,15,16],"texture":"#texture"}}}]}""",
            "block/button" to """{"elements":[{"from":[5,0,6],"to":[11,2,10],"faces":{"down":{"uv":[5,6,11,10],"texture":"#texture"},"up":{"uv":[5,6,11,10],"texture":"#texture"},"north":{"uv":[5,14,11,16],"texture":"#texture"},"south":{"uv":[5,14,11,16],"texture":"#texture"},"west":{"uv":[6,14,10,16],"texture":"#texture"},"east":{"uv":[6,14,10,16],"texture":"#texture"}}}]}""",
            "block/fence_post" to """{"elements":[{"from":[6,0,6],"to":[10,16,10],"faces":{"down":{"uv":[6,6,10,10],"texture":"#texture"},"up":{"uv":[6,6,10,10],"texture":"#texture"},"north":{"uv":[6,0,10,16],"texture":"#texture"},"south":{"uv":[6,0,10,16],"texture":"#texture"},"west":{"uv":[6,0,10,16],"texture":"#texture"},"east":{"uv":[6,0,10,16],"texture":"#texture"}}}]}""",
            "block/wall_post" to """{"elements":[{"from":[4,0,4],"to":[12,16,12],"faces":{"down":{"uv":[4,4,12,12],"texture":"#wall"},"up":{"uv":[4,4,12,12],"texture":"#wall"},"north":{"uv":[4,0,12,16],"texture":"#wall"},"south":{"uv":[4,0,12,16],"texture":"#wall"},"west":{"uv":[4,0,12,16],"texture":"#wall"},"east":{"uv":[4,0,12,16],"texture":"#wall"}}}]}""",
            "block/cross" to """{"elements":[{"from":[0.8,0,8],"to":[15.2,16,8],"rotation":{"origin":[8,8,8],"axis":"y","angle":45},"faces":{"north":{"uv":[0,0,16,16],"texture":"#cross"},"south":{"uv":[0,0,16,16],"texture":"#cross"}}},{"from":[8,0,0.8],"to":[8,16,15.2],"rotation":{"origin":[8,8,8],"axis":"y","angle":45},"faces":{"west":{"uv":[0,0,16,16],"texture":"#cross"},"east":{"uv":[0,0,16,16],"texture":"#cross"}}}]}""",
            "block/tinted_cross" to """{"elements":[{"from":[0.8,0,8],"to":[15.2,16,8],"rotation":{"origin":[8,8,8],"axis":"y","angle":45},"faces":{"north":{"uv":[0,0,16,16],"texture":"#cross"},"south":{"uv":[0,0,16,16],"texture":"#cross"}}},{"from":[8,0,0.8],"to":[8,16,15.2],"rotation":{"origin":[8,8,8],"axis":"y","angle":45},"faces":{"west":{"uv":[0,0,16,16],"texture":"#cross"},"east":{"uv":[0,0,16,16],"texture":"#cross"}}}]}""",
            "block/crop" to """{"elements":[{"from":[0,0,4],"to":[16,16,4],"faces":{"north":{"uv":[0,0,16,16],"texture":"#crop"},"south":{"uv":[0,0,16,16],"texture":"#crop"}}},{"from":[0,0,12],"to":[16,16,12],"faces":{"north":{"uv":[0,0,16,16],"texture":"#crop"},"south":{"uv":[0,0,16,16],"texture":"#crop"}}},{"from":[4,0,0],"to":[4,16,16],"faces":{"west":{"uv":[0,0,16,16],"texture":"#crop"},"east":{"uv":[0,0,16,16],"texture":"#crop"}}},{"from":[12,0,0],"to":[12,16,16],"faces":{"west":{"uv":[0,0,16,16],"texture":"#crop"},"east":{"uv":[0,0,16,16],"texture":"#crop"}}}]}""",
            "block/torch" to """{"elements":[{"from":[7,0,7],"to":[9,10,9],"faces":{"down":{"uv":[7,14,9,16],"texture":"#torch"},"up":{"uv":[7,6,9,8],"texture":"#torch"},"north":{"uv":[7,6,9,16],"texture":"#torch"},"south":{"uv":[7,6,9,16],"texture":"#torch"},"west":{"uv":[7,6,9,16],"texture":"#torch"},"east":{"uv":[7,6,9,16],"texture":"#torch"}}}]}""",
            "block/trapdoor_bottom" to """{"elements":[{"from":[0,0,0],"to":[16,3,16],"faces":{"down":{"uv":[0,0,16,16],"texture":"#texture"},"up":{"uv":[0,0,16,16],"texture":"#texture"},"north":{"uv":[0,13,16,16],"texture":"#texture"},"south":{"uv":[0,13,16,16],"texture":"#texture"},"west":{"uv":[0,13,16,16],"texture":"#texture"},"east":{"uv":[0,13,16,16],"texture":"#texture"}}}]}""",
            "block/trapdoor_open" to """{"elements":[{"from":[0,0,13],"to":[16,16,16],"faces":{"down":{"uv":[0,13,16,16],"texture":"#texture"},"up":{"uv":[0,13,16,16],"texture":"#texture"},"north":{"uv":[0,0,16,16],"texture":"#texture"},"south":{"uv":[0,0,16,16],"texture":"#texture"},"west":{"uv":[13,0,16,16],"texture":"#texture"},"east":{"uv":[13,0,16,16],"texture":"#texture"}}}]}""",
            "block/leaves" to """{"elements":[{"from":[0,0,0],"to":[16,16,16],"faces":{"down":{"uv":[0,0,16,16],"texture":"#all"},"up":{"uv":[0,0,16,16],"texture":"#all"},"north":{"uv":[0,0,16,16],"texture":"#all"},"south":{"uv":[0,0,16,16],"texture":"#all"},"west":{"uv":[0,0,16,16],"texture":"#all"},"east":{"uv":[0,0,16,16],"texture":"#all"}}}]}""",
            "block/door_bottom_left" to """{"elements":[{"from":[0,0,0],"to":[3,16,16],"faces":{"down":{"uv":[13,0,16,16],"texture":"#bottom"},"up":{"uv":[13,0,16,16],"texture":"#bottom"},"north":{"uv":[3,0,0,16],"texture":"#bottom"},"south":{"uv":[0,0,3,16],"texture":"#bottom"},"west":{"uv":[0,0,16,16],"texture":"#bottom"},"east":{"uv":[16,0,0,16],"texture":"#bottom"}}}]}""",
        )
    }

    /**
     * Converts a standalone Java Edition JSON block/item model (with `elements` [0..16])
     * into a Bedrock Edition `minecraft:geometry` v1.12.0 JSON model with per-face UVs.
     */
    fun convertJavaModelJson(
        modId: String,
        modelName: String,
        javaModelJsonText: String,
    ): ConvertedGeometryResult? {
        val root = runCatching { JSONObject(javaModelJsonText) }.getOrNull() ?: return null
        val elements = root.optJSONArray("elements") ?: return null
        if (elements.length() == 0) return null
        return buildGeometryFromElements(modId, modelName, elements, emptyMap(), null)
    }

    /**
     * Full parent-resolving Java block model converter.
     * Follows `"parent"` chains inside [extractedRoot]/assets/<ns>/models/ and vanilla block templates,
     * resolves `"textures"` (`#all`, `#side`, `#top`, `#front`, etc.), maps per-face UVs, and returns
     * both the Bedrock `.geo.json` and per-face `material_instances` texture keys.
     */
    fun resolveAndConvertBlockModel(
        extractedRoot: File,
        primaryModId: String,
        modelFile: File,
        knownBlockTexKeys: Map<String, String>,
        knownItemTexKeys: Map<String, String>,
    ): ConvertedGeometryResult? {
        val resolved = resolveModelChain(extractedRoot, primaryModId, modelFile) ?: return null
        val textureVars = resolved.textures
        val materialTextures = linkedMapOf<String, String>()
        val elements = resolved.elements

        fun resolveTextureVarToKey(varOrRef: String?): String? {
            if (varOrRef.isNullOrBlank()) return null
            var cur = varOrRef.trim()
            var depth = 0
            while (cur.startsWith("#") && depth++ < 8) {
                cur = textureVars[cur.removePrefix("#")] ?: break
            }
            if (cur.startsWith("#") || cur.isBlank()) return null
            val cleanBase = BedrockIdentifierUtils.sanitizeItemOrBlockName(cur.substringAfterLast('/'))
            return knownBlockTexKeys[cleanBase] ?: knownItemTexKeys[cleanBase]
        }

        // Extract per-face texture bindings from elements
        val faceNames = listOf("down", "up", "north", "south", "west", "east")
        if (elements != null) {
            for (i in 0 until elements.length()) {
                val faces = elements.optJSONObject(i)?.optJSONObject("faces") ?: continue
                for (face in faceNames) {
                    val texRef = faces.optJSONObject(face)?.optString("texture")
                    val key = resolveTextureVarToKey(texRef)
                    if (key != null && face !in materialTextures) {
                        materialTextures[face] = key
                    }
                }
            }
        }
        // Fallback if parent didn't declare elements or face variables resolved from common keys
        if (materialTextures.isEmpty()) {
            val fallbackRef = textureVars["all"]
                ?: textureVars["side"]
                ?: textureVars["top"]
                ?: textureVars["cross"]
                ?: textureVars["crop"]
                ?: textureVars["wool"]
                ?: textureVars["texture"]
                ?: textureVars["particle"]
                ?: textureVars.values.firstOrNull { !it.startsWith("#") }
            resolveTextureVarToKey(fallbackRef)?.let { materialTextures["*"] = it }
        } else if ("*" !in materialTextures) {
            val dominant = materialTextures["side"]
                ?: materialTextures["south"]
                ?: materialTextures["east"]
                ?: materialTextures["west"]
                ?: materialTextures["up"]
                ?: materialTextures["north"]
                ?: materialTextures.values.first()
            materialTextures["*"] = dominant
        }

        val renderMethod = when {
            resolved.parentChain.any { "cross" in it || "crop" in it || "torch" in it || "leaves" in it || "door" in it || "trapdoor" in it } -> "alpha_test"
            else -> null
        }

        val modelName = BedrockIdentifierUtils.sanitizeItemOrBlockName(modelFile.nameWithoutExtension)
        if (elements == null || elements.length() == 0) {
            // Even without custom elements (e.g. parent=cube_all), return materialTextures if multi-face differs
            if (materialTextures.size <= 1) return null
            val fullCube = JSONArray(JSONObject(VANILLA_PARENT_TEMPLATES.getValue("block/cube_all")).getJSONArray("elements").toString())
            return buildGeometryFromElements(primaryModId, modelName, fullCube, materialTextures, renderMethod)
        }

        // Only emit custom .geo.json if geometry isn't a plain 1x1x1 opaque unit cube with uniform single texture
        val isSingleUnitCube = elements.length() == 1 && isExactFullCube(elements.optJSONObject(0))
        if (isSingleUnitCube && materialTextures.values.distinct().size <= 1) {
            return ConvertedGeometryResult(
                geometryIdentifier = "minecraft:geometry.full_block",
                bedrockGeoJson = "",
                cubeCount = 0,
                materialTextures = materialTextures,
                renderMethod = renderMethod,
            )
        }

        return buildGeometryFromElements(primaryModId, modelName, elements, materialTextures, renderMethod)
    }

    /**
     * Resolves an item model's icon texture key from `models/item/<name>.json` (`textures.layer0` or `parent`).
     */
    fun resolveItemModelTextureKey(
        extractedRoot: File,
        primaryModId: String,
        itemModelFile: File,
        knownItemTexKeys: Map<String, String>,
        knownBlockTexKeys: Map<String, String>,
    ): String? {
        val resolved = resolveModelChain(extractedRoot, primaryModId, itemModelFile) ?: return null
        val candidateRefs = listOfNotNull(
            resolved.textures["layer0"],
            resolved.textures["all"],
            resolved.textures["texture"],
            resolved.textures["front"],
            resolved.textures["side"],
            resolved.textures["top"],
            resolved.textures["particle"],
        ) + resolved.textures.values
        for (ref in candidateRefs) {
            val clean = BedrockIdentifierUtils.sanitizeItemOrBlockName(ref.substringAfterLast('/'))
            knownItemTexKeys[clean]?.let { return it }
            knownBlockTexKeys[clean]?.let { return it }
        }
        // If parent points to a block model (common for BlockItems), match the parent basename
        val parentBase = resolved.parentChain.firstOrNull { "/block/" in it }?.substringAfterLast('/')
        if (!parentBase.isNullOrBlank()) {
            val cleanParent = BedrockIdentifierUtils.sanitizeItemOrBlockName(parentBase)
            knownBlockTexKeys[cleanParent]?.let { return it }
            knownItemTexKeys[cleanParent]?.let { return it }
        }
        return null
    }

    /**
     * Parses a Java `assets/<ns>/blockstates/<name>.json` (`variants` and `multipart`)
     * into Bedrock block states + permutations with `minecraft:transformation` rotations.
     */
    fun parseJavaBlockstate(
        modId: String,
        blockName: String,
        rawJson: String,
        customGeometries: Map<String, String>,
        materialMapByModel: Map<String, Map<String, String>>,
    ): ConvertedBlockstateSpec? {
        val root = runCatching { JSONObject(rawJson) }.getOrNull() ?: return null
        val variants = root.optJSONObject("variants")
        val multipart = root.optJSONArray("multipart")
        if (variants == null && multipart == null) return null

        val stateValues = linkedMapOf<String, LinkedHashSet<Any>>()
        val permutations = mutableListOf<ConvertedBlockPermutation>()
        var defaultModelName: String? = null
        var placementCardinal = false
        var placementAxis = false

        if (variants != null) {
            variants.keys().forEach { variantKey ->
                val rawObj = variants.opt(variantKey)
                val entryObj = when (rawObj) {
                    is JSONObject -> rawObj
                    is JSONArray -> rawObj.optJSONObject(0)
                    else -> null
                } ?: return@forEach

                val modelPath = entryObj.optString("model").substringAfter(':').substringAfterLast('/')
                    .let { BedrockIdentifierUtils.sanitizeItemOrBlockName(it) }
                if (defaultModelName == null && modelPath.isNotBlank()) {
                    defaultModelName = modelPath
                }

                val javaRotX = entryObj.optInt("x", 0)
                val javaRotY = entryObj.optInt("y", 0)
                val rotVec = if (javaRotX != 0 || javaRotY != 0) {
                    val bedX = ((javaRotX % 360) + 360) % 360
                    // Java Y rotation is clockwise from top; Bedrock transformation Y is counter-clockwise
                    val bedY = ((-javaRotY % 360) + 360) % 360
                    listOf(snap90(bedX), snap90(bedY), 0)
                } else null

                if (variantKey.isBlank()) {
                    if (rotVec != null) {
                        permutations.add(
                            ConvertedBlockPermutation(
                                conditionMolang = "true",
                                geometryId = customGeometries[modelPath],
                                rotationVec = rotVec,
                                materialTextures = materialMapByModel[modelPath].orEmpty(),
                            )
                        )
                    }
                    return@forEach
                }

                val condParts = mutableListOf<String>()
                variantKey.split(',').forEach { pairStr ->
                    val prop = pairStr.substringBefore('=').trim().lowercase()
                    val valueStr = pairStr.substringAfter('=', "").trim().lowercase()
                    if (prop.isBlank() || valueStr.isBlank()) return@forEach

                    when (prop) {
                        "facing" -> {
                            placementCardinal = true
                            val dirs = listOf("north", "south", "east", "west")
                            if (valueStr in dirs) {
                                condParts.add("q.block_state('minecraft:cardinal_direction') == '$valueStr'")
                            }
                        }
                        "axis" -> {
                            placementAxis = true
                            val bedFace = when (valueStr) {
                                "x" -> "east"
                                "z" -> "north"
                                else -> "up"
                            }
                            condParts.add("q.block_state('minecraft:block_face') == '$bedFace'")
                        }
                        else -> {
                            val stateKey = "$modId:${BedrockIdentifierUtils.sanitizeItemOrBlockName(prop)}"
                            val typedVal: Any = when {
                                valueStr == "true" -> true
                                valueStr == "false" -> false
                                valueStr.toIntOrNull() != null -> valueStr.toInt()
                                else -> valueStr
                            }
                            // Bedrock supports int/bool/string states (string up to 16 values)
                            stateValues.getOrPut(stateKey) { linkedSetOf() }.add(typedVal)
                            val exprVal = if (typedVal is String) "'$typedVal'" else typedVal.toString()
                            condParts.add("q.block_state('$stateKey') == $exprVal")
                        }
                    }
                }

                if (condParts.isNotEmpty() && (rotVec != null || customGeometries[modelPath] != null || !materialMapByModel[modelPath].isNullOrEmpty())) {
                    permutations.add(
                        ConvertedBlockPermutation(
                            conditionMolang = condParts.joinToString(" && "),
                            geometryId = customGeometries[modelPath],
                            rotationVec = rotVec,
                            materialTextures = materialMapByModel[modelPath].orEmpty(),
                        )
                    )
                }
            }
        }

        if (multipart != null) {
            for (i in 0 until multipart.length()) {
                val part = multipart.optJSONObject(i) ?: continue
                val applyRaw = part.opt("apply")
                val applyObj = when (applyRaw) {
                    is JSONObject -> applyRaw
                    is JSONArray -> applyRaw.optJSONObject(0)
                    else -> null
                } ?: continue
                val modelPath = applyObj.optString("model").substringAfter(':').substringAfterLast('/')
                    .let { BedrockIdentifierUtils.sanitizeItemOrBlockName(it) }
                if (defaultModelName == null && modelPath.isNotBlank()) defaultModelName = modelPath
                val javaRotX = applyObj.optInt("x", 0)
                val javaRotY = applyObj.optInt("y", 0)
                val rotVec = if (javaRotX != 0 || javaRotY != 0) {
                    listOf(snap90(((javaRotX % 360) + 360) % 360), snap90(((-javaRotY % 360) + 360) % 360), 0)
                } else null

                val whenObj = part.optJSONObject("when")
                val conds = mutableListOf<String>()
                whenObj?.keys()?.forEach { prop ->
                    val rawVal = whenObj.optString(prop).substringBefore('|').trim().lowercase()
                    if (rawVal.isBlank() || prop == "OR" || prop == "AND") return@forEach
                    val stateKey = "$modId:${BedrockIdentifierUtils.sanitizeItemOrBlockName(prop)}"
                    val typedVal: Any = when {
                        rawVal == "true" -> true
                        rawVal == "false" -> false
                        rawVal.toIntOrNull() != null -> rawVal.toInt()
                        else -> rawVal
                    }
                    stateValues.getOrPut(stateKey) { linkedSetOf() }.add(typedVal)
                    val exprVal = if (typedVal is String) "'$typedVal'" else typedVal.toString()
                    conds.add("q.block_state('$stateKey') == $exprVal")
                }
                if (conds.isNotEmpty()) {
                    permutations.add(
                        ConvertedBlockPermutation(
                            conditionMolang = conds.joinToString(" && "),
                            geometryId = customGeometries[modelPath],
                            rotationVec = rotVec,
                            materialTextures = materialMapByModel[modelPath].orEmpty(),
                        )
                    )
                }
            }
        }

        // Clean states: Bedrock allows max 16 values per state and requires >= 2 values for meaningful variation
        val cleanStates = stateValues
            .filterValues { it.size in 1..16 }
            .mapValues { (_, set) -> set.toList() }

        return ConvertedBlockstateSpec(
            states = cleanStates,
            permutations = permutations.take(48),
            defaultModelName = defaultModelName,
            placementCardinal = placementCardinal,
            placementAxis = placementAxis,
        )
    }

    private fun snap90(deg: Int): Int = ((deg + 45) / 90 * 90) % 360

    private fun isExactFullCube(elem: JSONObject?): Boolean {
        if (elem == null) return false
        if (elem.optJSONObject("rotation") != null) return false
        val from = elem.optJSONArray("from") ?: return false
        val to = elem.optJSONArray("to") ?: return false
        if (from.length() < 3 || to.length() < 3) return false
        return from.optDouble(0) == 0.0 && from.optDouble(1) == 0.0 && from.optDouble(2) == 0.0 &&
            to.optDouble(0) == 16.0 && to.optDouble(1) == 16.0 && to.optDouble(2) == 16.0
    }

    private data class ResolvedModelData(
        val textures: Map<String, String>,
        val elements: JSONArray?,
        val parentChain: List<String>,
    )

    private fun resolveModelChain(
        extractedRoot: File,
        primaryModId: String,
        startFile: File,
    ): ResolvedModelData? {
        val chain = mutableListOf<JSONObject>()
        val parentNames = mutableListOf<String>()
        var currentFile: File? = startFile
        var depth = 0

        while (currentFile != null && currentFile.exists() && depth++ < 8) {
            val json = runCatching { JSONObject(currentFile.readText()) }.getOrNull() ?: break
            chain.add(json)
            val parentRef = json.optString("parent").trim()
            if (parentRef.isBlank()) break
            parentNames.add(parentRef)

            val cleanParent = parentRef.removePrefix("minecraft:")
            val vanillaTpl = VANILLA_PARENT_TEMPLATES[cleanParent]
            if (vanillaTpl != null) {
                chain.add(JSONObject(vanillaTpl))
                break
            }

            val ns = if (':' in parentRef) parentRef.substringBefore(':') else primaryModId
            val relPath = parentRef.substringAfter(':')
            val candidate = File(extractedRoot, "assets/$ns/models/$relPath.json")
            currentFile = if (candidate.exists()) candidate else null
        }

        if (chain.isEmpty()) return null

        val mergedTextures = linkedMapOf<String, String>()
        var resolvedElements: JSONArray? = null

        // Merge from root-most parent down to child
        for (obj in chain.asReversed()) {
            obj.optJSONObject("textures")?.let { texObj ->
                texObj.keys().forEach { k ->
                    val v = texObj.optString(k)
                    if (v.isNotBlank()) mergedTextures[k] = v
                }
            }
            if (obj.has("elements")) {
                resolvedElements = obj.optJSONArray("elements")
            }
        }

        return ResolvedModelData(
            textures = mergedTextures,
            elements = resolvedElements,
            parentChain = parentNames,
        )
    }

    private fun buildGeometryFromElements(
        modId: String,
        modelName: String,
        elements: JSONArray,
        materialTextures: Map<String, String>,
        renderMethod: String?,
    ): ConvertedGeometryResult {
        val cleanName = BedrockIdentifierUtils.sanitizeItemOrBlockName(modelName)
        val geoId = "geometry.$modId.$cleanName"

        val bones = JSONArray()
        val mainCubes = JSONArray()

        for (i in 0 until elements.length()) {
            val elem = elements.optJSONObject(i) ?: continue
            val from = elem.optJSONArray("from") ?: continue
            val to = elem.optJSONArray("to") ?: continue
            if (from.length() < 3 || to.length() < 3) continue

            val fx = from.optDouble(0, 0.0)
            val fy = from.optDouble(1, 0.0)
            val fz = from.optDouble(2, 0.0)
            val tx = to.optDouble(0, 16.0)
            val ty = to.optDouble(1, 16.0)
            val tz = to.optDouble(2, 16.0)

            val sizeX = (tx - fx).coerceAtLeast(0.01)
            val sizeY = (ty - fy).coerceAtLeast(0.01)
            val sizeZ = (tz - fz).coerceAtLeast(0.01)

            // Convert Java [0..16] block space to Bedrock [-8..8] centered block space
            val originX = fx - 8.0
            val originY = fy
            val originZ = fz - 8.0

            val cubeObj = JSONObject().apply {
                put("origin", JSONArray(listOf(originX, originY, originZ)))
                put("size", JSONArray(listOf(sizeX, sizeY, sizeZ)))
                put("uv", convertJavaFacesToBedrockUv(elem.optJSONObject("faces")))
            }

            val rotObj = elem.optJSONObject("rotation")
            if (rotObj != null) {
                val axis = rotObj.optString("axis", "y")
                val angle = rotObj.optDouble("angle", 0.0)
                val originArr = rotObj.optJSONArray("origin")
                val pivot = if (originArr != null && originArr.length() >= 3) {
                    listOf(
                        originArr.optDouble(0, 8.0) - 8.0,
                        originArr.optDouble(1, 8.0),
                        originArr.optDouble(2, 8.0) - 8.0,
                    )
                } else {
                    listOf(0.0, 8.0, 0.0)
                }
                val rotVec = when (axis) {
                    "x" -> listOf(angle, 0.0, 0.0)
                    "z" -> listOf(0.0, 0.0, angle)
                    else -> listOf(0.0, angle, 0.0)
                }
                val rotBone = JSONObject().apply {
                    put("name", "element_$i")
                    put("parent", "base")
                    put("pivot", JSONArray(pivot))
                    put("rotation", JSONArray(rotVec))
                    put("cubes", JSONArray().put(cubeObj))
                }
                bones.put(rotBone)
            } else {
                mainCubes.put(cubeObj)
            }
        }

        val baseBone = JSONObject().apply {
            put("name", "base")
            put("pivot", JSONArray(listOf(0, 0, 0)))
            put("cubes", mainCubes)
        }

        val orderedBones = JSONArray().apply {
            put(baseBone)
            for (i in 0 until bones.length()) {
                put(bones.getJSONObject(i))
            }
        }

        val geometryEntry = JSONObject().apply {
            put("description", JSONObject().apply {
                put("identifier", geoId)
                put("texture_width", 16)
                put("texture_height", 16)
                put("visible_bounds_width", 2)
                put("visible_bounds_height", 2.5)
                put("visible_bounds_offset", JSONArray(listOf(0, 0.75, 0)))
            })
            put("bones", orderedBones)
        }

        val bedrockRoot = JSONObject().apply {
            put("format_version", "1.12.0")
            put("minecraft:geometry", JSONArray().put(geometryEntry))
        }

        return ConvertedGeometryResult(
            geometryIdentifier = geoId,
            bedrockGeoJson = bedrockRoot.toString(2),
            cubeCount = elements.length(),
            materialTextures = materialTextures,
            renderMethod = renderMethod,
        )
    }

    private fun convertJavaFacesToBedrockUv(faces: JSONObject?): Any {
        if (faces == null || faces.length() == 0) {
            return JSONArray(listOf(0, 0))
        }
        val uvObj = JSONObject()
        val allowedFaces = listOf("north", "south", "east", "west", "up", "down")
        for (faceName in allowedFaces) {
            val faceJson = faces.optJSONObject(faceName) ?: continue
            val uvArr = faceJson.optJSONArray("uv")
            val (u1, v1, uSize, vSize) = if (uvArr != null && uvArr.length() >= 4) {
                val x1 = uvArr.optDouble(0, 0.0)
                val y1 = uvArr.optDouble(1, 0.0)
                val x2 = uvArr.optDouble(2, 16.0)
                val y2 = uvArr.optDouble(3, 16.0)
                listOf(x1, y1, x2 - x1, y2 - y1)
            } else {
                listOf(0.0, 0.0, 16.0, 16.0)
            }
            val faceEntry = JSONObject().apply {
                put("uv", JSONArray(listOf(u1, v1)))
                put("uv_size", JSONArray(listOf(uSize, vSize)))
            }
            uvObj.put(faceName, faceEntry)
        }
        return if (uvObj.length() > 0) uvObj else JSONArray(listOf(0, 0))
    }

    /**
     * Generates a valid Bedrock humanoid entity geometry skeleton for custom Java entities
     * without Blockbench/GeckoLib/CEM geometry.
     */
    fun generateDefaultEntityGeometry(modId: String, entityName: String): ConvertedGeometryResult {
        val cleanName = BedrockIdentifierUtils.sanitizeItemOrBlockName(entityName)
        val geoId = "geometry.$modId.$cleanName"

        val bodyBone = JSONObject().apply {
            put("name", "body")
            put("pivot", JSONArray(listOf(0, 12, 0)))
            put("cubes", JSONArray().put(JSONObject().apply {
                put("origin", JSONArray(listOf(-4, 12, -2)))
                put("size", JSONArray(listOf(8, 12, 4)))
                put("uv", JSONArray(listOf(16, 16)))
            }))
        }
        val headBone = JSONObject().apply {
            put("name", "head")
            put("parent", "body")
            put("pivot", JSONArray(listOf(0, 24, 0)))
            put("cubes", JSONArray().put(JSONObject().apply {
                put("origin", JSONArray(listOf(-4, 24, -4)))
                put("size", JSONArray(listOf(8, 8, 8)))
                put("uv", JSONArray(listOf(0, 0)))
            }))
        }
        val rightArm = JSONObject().apply {
            put("name", "rightArm")
            put("parent", "body")
            put("pivot", JSONArray(listOf(-5, 22, 0)))
            put("cubes", JSONArray().put(JSONObject().apply {
                put("origin", JSONArray(listOf(-8, 12, -2)))
                put("size", JSONArray(listOf(4, 12, 4)))
                put("uv", JSONArray(listOf(40, 16)))
            }))
        }
        val leftArm = JSONObject().apply {
            put("name", "leftArm")
            put("parent", "body")
            put("pivot", JSONArray(listOf(5, 22, 0)))
            put("cubes", JSONArray().put(JSONObject().apply {
                put("origin", JSONArray(listOf(4, 12, -2)))
                put("size", JSONArray(listOf(4, 12, 4)))
                put("uv", JSONArray(listOf(32, 48)))
            }))
        }
        val rightLeg = JSONObject().apply {
            put("name", "rightLeg")
            put("parent", "body")
            put("pivot", JSONArray(listOf(-2, 12, 0)))
            put("cubes", JSONArray().put(JSONObject().apply {
                put("origin", JSONArray(listOf(-4, 0, -2)))
                put("size", JSONArray(listOf(4, 12, 4)))
                put("uv", JSONArray(listOf(0, 16)))
            }))
        }
        val leftLeg = JSONObject().apply {
            put("name", "leftLeg")
            put("parent", "body")
            put("pivot", JSONArray(listOf(2, 12, 0)))
            put("cubes", JSONArray().put(JSONObject().apply {
                put("origin", JSONArray(listOf(0, 0, -2)))
                put("size", JSONArray(listOf(4, 12, 4)))
                put("uv", JSONArray(listOf(16, 48)))
            }))
        }

        val geometryEntry = JSONObject().apply {
            put("description", JSONObject().apply {
                put("identifier", geoId)
                put("texture_width", 64)
                put("texture_height", 64)
                put("visible_bounds_width", 2)
                put("visible_bounds_height", 2.5)
                put("visible_bounds_offset", JSONArray(listOf(0, 1.25, 0)))
            })
            put("bones", JSONArray().apply {
                put(bodyBone); put(headBone); put(rightArm); put(leftArm); put(rightLeg); put(leftLeg)
            })
        }

        val root = JSONObject().apply {
            put("format_version", "1.12.0")
            put("minecraft:geometry", JSONArray().put(geometryEntry))
        }

        return ConvertedGeometryResult(
            geometryIdentifier = geoId,
            bedrockGeoJson = root.toString(2),
            cubeCount = 6,
        )
    }
}
