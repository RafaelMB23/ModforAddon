package com.example.engine.converter

import org.json.JSONArray
import org.json.JSONObject

/**
 * Converts GeckoLib / Blockbench `.geo.json` and `.animation.json` files bundled in
 * Java Forge/Fabric/NeoForge mods into valid Bedrock Edition geometries, normalized
 * animations (stripping GeckoLib-specific easing fields), and synthesized Bedrock
 * animation controllers.
 */
object GeckoLibConverter {

    data class NormalizedGeoResult(
        val cleanName: String,
        val geometryIdentifier: String,
        val bedrockJson: String,
    )

    data class NormalizedAnimResult(
        val cleanName: String,
        val animationIds: List<String>,
        val bedrockJson: String,
        val controllerJson: String?,
        val controllerId: String?,
    )

    fun normalizeGeoJson(
        modId: String,
        fileNameNoExt: String,
        rawJson: String,
    ): NormalizedGeoResult? {
        val root = runCatching { JSONObject(rawJson) }.getOrNull() ?: return null
        val cleanBase = BedrockIdentifierUtils.sanitizeItemOrBlockName(fileNameNoExt.removeSuffix(".geo"))

        // Format A: Modern 1.12.0+ "minecraft:geometry" array
        val geoArr = root.optJSONArray("minecraft:geometry")
        if (geoArr != null && geoArr.length() > 0) {
            val firstGeo = geoArr.optJSONObject(0) ?: return null
            val desc = firstGeo.optJSONObject("description") ?: JSONObject().also { firstGeo.put("description", it) }
            val origId = desc.optString("identifier").takeIf { it.startsWith("geometry.") }
            val geoId = origId ?: "geometry.$modId.$cleanBase"
            desc.put("identifier", geoId)
            if (!desc.has("visible_bounds_width")) desc.put("visible_bounds_width", 2)
            if (!desc.has("visible_bounds_height")) desc.put("visible_bounds_height", 2.5)
            if (!desc.has("visible_bounds_offset")) desc.put("visible_bounds_offset", JSONArray(listOf(0, 1.0, 0)))

            val outRoot = JSONObject().apply {
                put("format_version", "1.12.0")
                put("minecraft:geometry", geoArr)
            }
            return NormalizedGeoResult(cleanBase, geoId, outRoot.toString(2))
        }

        // Format B: Legacy 1.8.0 / 1.10.0 top-level "geometry.<name>" object
        val legacyKey = root.keys().asSequence().firstOrNull { it.startsWith("geometry.") } ?: return null
        val legacyObj = root.optJSONObject(legacyKey) ?: return null
        val geoId = legacyKey
        val desc = JSONObject().apply {
            put("identifier", geoId)
            put("texture_width", legacyObj.optInt("texturewidth", 64))
            put("texture_height", legacyObj.optInt("textureheight", 64))
            put("visible_bounds_width", legacyObj.optDouble("visible_bounds_width", 2.0))
            put("visible_bounds_height", legacyObj.optDouble("visible_bounds_height", 2.5))
            put("visible_bounds_offset", legacyObj.optJSONArray("visible_bounds_offset") ?: JSONArray(listOf(0, 1.0, 0)))
        }
        val modernEntry = JSONObject().apply {
            put("description", desc)
            put("bones", legacyObj.optJSONArray("bones") ?: JSONArray())
        }
        val outRoot = JSONObject().apply {
            put("format_version", "1.12.0")
            put("minecraft:geometry", JSONArray().put(modernEntry))
        }
        return NormalizedGeoResult(cleanBase, geoId, outRoot.toString(2))
    }

    fun normalizeAnimationJson(
        modId: String,
        fileNameNoExt: String,
        rawJson: String,
    ): NormalizedAnimResult? {
        val root = runCatching { JSONObject(rawJson) }.getOrNull() ?: return null
        val animsObj = root.optJSONObject("animations") ?: return null
        if (animsObj.length() == 0) return null

        val cleanBase = BedrockIdentifierUtils.sanitizeItemOrBlockName(fileNameNoExt.removeSuffix(".animation"))
        val normalizedAnims = JSONObject()
        val animIds = mutableListOf<String>()

        animsObj.keys().forEach { origName ->
            val anim = animsObj.optJSONObject(origName) ?: return@forEach
            val cleanAnimId = if (origName.startsWith("animation.")) {
                origName
            } else {
                "animation.$modId.$cleanBase.${BedrockIdentifierUtils.sanitizeItemOrBlockName(origName)}"
            }
            animIds.add(cleanAnimId)

            val cleanAnim = JSONObject()
            when (val loopVal = anim.opt("loop")) {
                is Boolean -> cleanAnim.put("loop", loopVal)
                is String -> cleanAnim.put("loop", loopVal == "hold_on_last_frame" || loopVal == "true")
            }
            if (anim.has("animation_length")) {
                cleanAnim.put("animation_length", anim.optDouble("animation_length", 1.0))
            }
            if (anim.has("override_previous_animation")) {
                cleanAnim.put("override_previous_animation", anim.optBoolean("override_previous_animation"))
            }
            anim.optJSONObject("bones")?.let { bones ->
                val cleanBones = JSONObject()
                bones.keys().forEach { boneName ->
                    val boneObj = bones.optJSONObject(boneName) ?: return@forEach
                    val cleanBone = JSONObject()
                    for (channel in listOf("rotation", "position", "scale")) {
                        if (boneObj.has(channel)) {
                            sanitizeChannel(boneObj.opt(channel))?.let { cleanBone.put(channel, it) }
                        }
                    }
                    if (cleanBone.length() > 0) cleanBones.put(boneName, cleanBone)
                }
                cleanAnim.put("bones", cleanBones)
            }
            normalizedAnims.put(cleanAnimId, cleanAnim)
        }

        if (animIds.isEmpty()) return null

        val outRoot = JSONObject().apply {
            put("format_version", "1.8.0")
            put("animations", normalizedAnims)
        }

        val controllerId = "controller.animation.$modId.$cleanBase"
        val controllerJson = buildControllerForAnimations(controllerId, animIds)

        return NormalizedAnimResult(
            cleanName = cleanBase,
            animationIds = animIds,
            bedrockJson = outRoot.toString(2),
            controllerJson = controllerJson?.toString(2),
            controllerId = controllerId.takeIf { controllerJson != null },
        )
    }

    /**
     * Strips GeckoLib-specific keyframe fields (`easing`, `easingArgs`, `vector` wrappers)
     * so Bedrock reads keyframes cleanly without Molang/parse errors.
     */
    private fun sanitizeChannel(raw: Any?): Any? = when (raw) {
        is JSONArray -> raw
        is String -> raw
        is Number -> raw
        is JSONObject -> {
            if (raw.has("vector")) {
                raw.opt("vector")
            } else {
                val out = JSONObject()
                raw.keys().forEach { timeKey ->
                    val kf = raw.opt(timeKey)
                    when (kf) {
                        is JSONArray, is String, is Number -> out.put(timeKey, kf)
                        is JSONObject -> {
                            val vec = kf.opt("vector") ?: kf.opt("post")
                            val easing = kf.optString("easing").lowercase()
                            if (vec != null && "catmull" in easing) {
                                out.put(
                                    timeKey,
                                    JSONObject().apply {
                                        put("post", vec)
                                        put("lerp_mode", "catmullrom")
                                    }
                                )
                            } else if (vec != null) {
                                out.put(timeKey, vec)
                            }
                        }
                    }
                }
                out
            }
        }
        else -> null
    }

    private fun buildControllerForAnimations(controllerId: String, animIds: List<String>): JSONObject? {
        if (animIds.isEmpty()) return null
        val idleAnim = animIds.firstOrNull { "idle" in it.lowercase() }
        val walkAnim = animIds.firstOrNull { "walk" in it.lowercase() || "move" in it.lowercase() || "run" in it.lowercase() }
        val attackAnim = animIds.firstOrNull { "attack" in it.lowercase() || "bite" in it.lowercase() || "swing" in it.lowercase() }
        val fallbackAnim = animIds.first()

        val states = JSONObject()
        val defaultTransitions = JSONArray()
        if (walkAnim != null) {
            defaultTransitions.put(JSONObject().put("walk", "query.modified_move_speed > 0.12"))
        }
        if (attackAnim != null) {
            defaultTransitions.put(JSONObject().put("attack", "variable.attack_time > 0.0"))
        }

        states.put(
            "default",
            JSONObject().apply {
                put("animations", JSONArray().put(idleAnim ?: fallbackAnim))
                if (defaultTransitions.length() > 0) {
                    put("transitions", defaultTransitions)
                }
            }
        )

        if (walkAnim != null) {
            val walkTrans = JSONArray().put(JSONObject().put("default", "query.modified_move_speed <= 0.12"))
            if (attackAnim != null) {
                walkTrans.put(JSONObject().put("attack", "variable.attack_time > 0.0"))
            }
            states.put(
                "walk",
                JSONObject().apply {
                    put("animations", JSONArray().put(walkAnim))
                    put("transitions", walkTrans)
                    put("blend_transition", 0.2)
                }
            )
        }

        if (attackAnim != null) {
            states.put(
                "attack",
                JSONObject().apply {
                    put("animations", JSONArray().put(attackAnim))
                    put("transitions", JSONArray().put(JSONObject().put("default", "variable.attack_time <= 0.0")))
                    put("blend_transition", 0.1)
                }
            )
        }

        return JSONObject().apply {
            put("format_version", "1.10.0")
            put(
                "animation_controllers",
                JSONObject().put(
                    controllerId,
                    JSONObject().apply {
                        put("initial_state", "default")
                        put("states", states)
                    }
                )
            )
        }
    }
}
