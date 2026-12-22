package com.example.engine.converter

import org.json.JSONArray
import org.json.JSONObject

data class ConvertedGeometryResult(
    val geometryIdentifier: String,
    val bedrockGeoJson: String,
    val cubeCount: Int,
)

object ModelGeometryConverter {

    /**
     * Converts a Java Edition JSON block/item model (with `elements` [0..16])
     * into a Bedrock Edition `minecraft:geometry` v1.12.0 JSON model.
     */
    fun convertJavaModelJson(
        modId: String,
        modelName: String,
        javaModelJsonText: String,
    ): ConvertedGeometryResult? {
        val root = runCatching { JSONObject(javaModelJsonText) }.getOrNull() ?: return null
        val elements = root.optJSONArray("elements") ?: return null
        if (elements.length() == 0) return null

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
                put("uv", JSONArray(listOf(0, 0)))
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
                // Rotated elements get their own child bone in Bedrock geometry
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
        )
    }

    /**
     * Generates a valid Bedrock humanoid/quadruped entity geometry skeleton for custom Java entities.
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
