package com.example.engine.converter

import org.json.JSONArray
import org.json.JSONObject
import kotlin.math.round

/**
 * Converts OptiFine/EMF Custom Entity Models (.jem/.jpm, as used by
 * Fresh Animations) into Bedrock client resources:
 *  - models/entity/<entity>.geo.json        (minecraft:geometry)
 *  - animations/<entity>.animation.json     (Molang expressions)
 *  - animation_controllers/<entity>.animation_controllers.json
 *  - entity/<entity>.entity.json            (minecraft:client_entity, vanilla id)
 *  - render_controllers/<entity>.render_controllers.json
 *
 * CEM notes honoured here:
 *  - animations live in the parent model, keys are "<part>.<var>"
 *    (tx/ty/tz, sx/sy/sz, rx/ry/rz, visible), values are expressions;
 *  - rotations (rx/ry/rz) are in RADIANS, sin/cos take DEGREES;
 *  - boxes use "coordinates" [x,y,z,w,h,d] + "textureOffset" [u,v]
 *    (or per-face uvDown/uvUp/uvNorth/uvSouth/uvWest/uvEast), "sizeAdd"
 *    inflates the box, "invertAxis"/"mirrorTexture" mirror axes/UVs;
 *  - model space is Java entity space (Y grows downwards from the top of
 *    the model, ~24px tall for humanoids), converted to Bedrock space
 *    (Y up from the feet, X mirrored).
 *
 * Expressions without a Molang equivalent are approximated or replaced by
 * 0 and reported in [CemConversionResult.warnings] — never silently.
 */
object CemEntityConverter {

    data class CemConversionResult(
        val entityName: String,
        val bedrockIdentifier: String,
        /** RP-relative path -> file content (JSON text). */
        val files: Map<String, String>,
        /** RP-relative texture path the client_entity points at (no .png). */
        val texturePath: String,
        val boneCount: Int,
        val animatedBoneCount: Int,
        val warnings: List<String>,
    )

    /** Java entity file name -> Bedrock identifier + vanilla texture path (no .png). */
    data class EntityMapping(val bedrockId: String, val vanillaTexturePath: String)

    val ENTITY_MAPPINGS: Map<String, EntityMapping> = buildMap {
        fun e(name: String, tex: String = "textures/entity/$name/$name") =
            put(name, EntityMapping("minecraft:$name", tex))
        e("creeper"); e("zombie"); e("skeleton")
        e("wither_skeleton", "textures/entity/skeleton/wither_skeleton")
        e("stray", "textures/entity/skeleton/stray")
        e("husk"); e("drowned"); e("zombie_villager"); e("villager")
        e("cow", "textures/entity/cow/cow_temperate"); e("pig", "textures/entity/pig/pig_temperate")
        e("sheep"); e("chicken", "textures/entity/chicken/chicken_temperate")
        e("cat", "textures/entity/cat/cat_tabby"); e("ocelot"); e("wolf")
        e("enderman"); e("spider"); e("cave_spider"); e("slime")
        e("magma_cube", "textures/entity/slime/magmacube")
        e("blaze"); e("ghast"); e("witch"); e("evoker"); e("vindicator"); e("pillager")
        e("ravager"); e("warden"); e("allay"); e("axolotl", "textures/entity/axolotl/axolotl_lucy")
        e("bat", "textures/entity/bat"); e("bee"); e("camel"); e("dolphin"); e("donkey"); e("fox")
        e("frog", "textures/entity/frog/frog_temperate"); e("goat")
        e("guardian", "textures/entity/guardian")
        e("elder_guardian", "textures/entity/guardian_elder"); e("hoglin")
        e("horse", "textures/entity/horse/horse_white")
        e("llama", "textures/entity/llama/llama_creamy")
        e("mooshroom", "textures/entity/mooshroom/mooshroom_red"); e("mule")
        e("panda"); e("parrot", "textures/entity/parrot/parrot_red_blue")
        e("phantom", "textures/entity/phantom"); e("piglin"); e("piglin_brute")
        e("polar_bear", "textures/entity/polar_bear/polar_bear")
        e("pufferfish", "textures/entity/fish/pufferfish"); e("rabbit")
        e("salmon", "textures/entity/fish/salmon"); e("cod", "textures/entity/fish/cod")
        e("shulker"); e("silverfish", "textures/entity/silverfish"); e("sniffer")
        e("snow_golem", "textures/entity/snow_golem"); e("squid")
        e("glow_squid"); e("strider"); e("tadpole"); e("turtle"); e("vex")
        e("wandering_trader"); e("wither"); e("zoglin"); e("zombified_piglin")
        e("armadillo", "textures/entity/armadillo/armadillo"); e("breeze")
        e("bogged", "textures/entity/skeleton/bogged"); e("creaking"); e("happy_ghast")
        e("iron_golem"); e("ender_dragon"); e("endermite"); e("guardian")
        put("zombie_pigman", EntityMapping("minecraft:zombified_piglin", "textures/entity/piglin/zombified_piglin"))
        put("snowman", EntityMapping("minecraft:snow_golem", "textures/entity/snow_golem"))
        put("villager_golem", EntityMapping("minecraft:iron_golem", "textures/entity/iron_golem"))
    }

    fun isCemModelPath(path: String): Boolean {
        val lower = path.lowercase()
        return (lower.endsWith(".jem") || lower.endsWith(".jpm")) &&
            ("/optifine/cem/" in lower || "/cem/" in lower || lower.startsWith("cem/"))
    }

    /** Entity name from a .jem path, e.g. assets/minecraft/optifine/cem/creeper.jem -> creeper. */
    fun entityNameFromJemPath(path: String): String =
        path.substringAfterLast('/').removeSuffix(".jem").removeSuffix(".JEM").lowercase()

    /**
     * Vanilla Bedrock texture destination (with .png) for an entity texture
     * file name, or null when the texture does not belong to a known entity.
     * Used so entity textures land on paths Bedrock actually overrides,
     * instead of textures/entity/<modId>/ where nothing reads them.
     */
    fun vanillaEntityTextureDestination(textureFileName: String): String? {
        val base = textureFileName.removeSuffix(".png").lowercase()
        ENTITY_MAPPINGS[base]?.let { return it.vanillaTexturePath + ".png" }
        // Variant textures (cat_black, axolotl_blue, cow_cold, ...): keep them
        // under the entity folder so the client_entity can reference them.
        val entity = ENTITY_MAPPINGS.keys
            .filter { base == it || base.startsWith(it + "_") }
            .maxByOrNull { it.length } ?: return null
        return "textures/entity/$entity/$base.png"
    }

    /**
     * Picks, among the entity textures actually copied into the RP, the one
     * the client_entity should reference. Variant packs (Fresh Animations)
     * ship cat_tabby/horse_white/llama_creamy/... instead of a plain
     * <entity>.png; referencing a file that was not copied renders the mob
     * magenta/black in Bedrock. Returns an RP-relative path with .png, or
     * null when the pack has no texture for this entity (caller then falls
     * back to the vanilla Bedrock path, which the game itself provides).
     */
    fun chooseCopiedEntityTexture(entityName: String, copiedFiles: Collection<String>): String? {
        val entity = entityName.lowercase()
        val mapping = ENTITY_MAPPINGS[entity] ?: return null
        val candidates = copiedFiles.filter { path ->
            if (!path.startsWith("textures/entity/") || !path.endsWith(".png")) return@filter false
            val file = path.substringAfterLast('/').removeSuffix(".png")
            val folder = path.removePrefix("textures/entity/").substringBeforeLast('/', "")
            // Belongs to this entity: in its folder, named after it, or the
            // exact vanilla destination. horse_skeleton must not match skeleton.
            folder == entity || file == entity ||
                (file.startsWith(entity + "_") && folder == entity) ||
                path == mapping.vanillaTexturePath + ".png"
        }
        if (candidates.isEmpty()) return null
        val excluded = listOf(
            "_baby", "_eyes", "_angry", "_saddle", "_overlay", "_shooting",
            "_nectar", "_clothes", "_armor", "_collar",
        )
        val usable = candidates.filter { path ->
            val file = path.substringAfterLast('/').removeSuffix(".png")
            excluded.none { file.endsWith(it) }
        }.ifEmpty { candidates }
        val preferred = listOf(
            entity, "${entity}_temperate", "${entity}_tabby", "tabby",
            "${entity}_creamy", "${entity}_white", "${entity}_red_blue",
            "${entity}_red", "${entity}_lucy", "${entity}_brown",
        )
        for (name in preferred) {
            usable.firstOrNull {
                it.substringAfterLast('/').removeSuffix(".png") == name
            }?.let { return it }
        }
        // Shortest remaining name is usually the plain/default variant.
        return usable.minWithOrNull(
            compareBy<String> { it.substringAfterLast('/').length }.thenBy { it }
        )
    }

    /**
     * Final audit of one generated client_entity: every geometry /
     * animation / controller / render-controller / texture it references
     * must exist in the generated pack, or be a known vanilla Bedrock
     * texture the game provides itself. Returns human-readable warnings
     * (empty when coherent) for the conversion report.
     */
    fun validateClientEntityReferences(
        entityJsonText: String,
        generatedFiles: Collection<String>,
        generatedGeometryIds: Set<String>,
        generatedAnimationIds: Set<String>,
        generatedControllerIds: Set<String>,
        generatedRenderControllerIds: Set<String>,
    ): List<String> {
        val warnings = mutableListOf<String>()
        val desc = runCatching {
            JSONObject(entityJsonText)
                .getJSONObject("minecraft:client_entity")
                .getJSONObject("description")
        }.getOrNull() ?: return listOf("client_entity inválido (JSON ilegível).")
        val id = desc.optString("identifier", "?")
        val vanillaTextures = ENTITY_MAPPINGS.values.map { it.vanillaTexturePath }.toSet()

        desc.optJSONObject("geometry")?.let { geo ->
            geo.keys().forEach { key ->
                val ref = geo.optString(key)
                if (ref.isNotBlank() && ref !in generatedGeometryIds) {
                    warnings.add("[$id] geometry '$ref' não existe no pacote gerado.")
                }
            }
        }
        desc.optJSONObject("textures")?.let { tex ->
            tex.keys().forEach { key ->
                val ref = tex.optString(key)
                if (ref.isBlank()) return@forEach
                val inPack = "$ref.png" in generatedFiles || "$ref.tga" in generatedFiles
                if (!inPack && ref !in vanillaTextures) {
                    warnings.add(
                        "[$id] textura '$ref' não existe no pacote nem é caminho " +
                            "vanilla conhecido — o mob ficaria magenta/preto."
                    )
                }
            }
        }
        desc.optJSONObject("animations")?.let { anims ->
            anims.keys().forEach { key ->
                val ref = anims.optString(key)
                if (ref.isBlank()) return@forEach
                val known = ref in generatedAnimationIds || ref in generatedControllerIds
                if (!known) {
                    warnings.add("[$id] animação/controller '$ref' não existe no pacote gerado.")
                }
            }
        }
        desc.optJSONArray("render_controllers")?.let { rcs ->
            for (i in 0 until rcs.length()) {
                val ref = rcs.optString(i)
                if (ref.isNotBlank() && ref !in generatedRenderControllerIds) {
                    warnings.add("[$id] render_controller '$ref' não existe no pacote gerado.")
                }
            }
        }
        if (desc.has("spawn_egg") && id.startsWith("minecraft:")) {
            warnings.add("[$id] spawn_egg sobrescreve a cor vanilla do ovo.")
        }
        return warnings
    }

    fun convert(
        entityName: String,
        jemJsonText: String,
        jpmResolver: (String) -> String? = { null },
        texturePathOverride: String? = null,
    ): CemConversionResult? {
        val mapping = ENTITY_MAPPINGS[entityName.lowercase()] ?: return null
        val root = runCatching { JSONObject(jemJsonText) }.getOrNull() ?: return null
        val models = root.optJSONArray("models") ?: return null
        if (models.length() == 0) return null

        val warnings = mutableListOf<String>()
        val textureSize = root.optJSONArray("textureSize")
        val texW = textureSize?.optInt(0, 64)?.takeIf { it > 0 } ?: 64
        val texH = textureSize?.optInt(1, 64)?.takeIf { it > 0 } ?: 64

        val bones = JSONArray()
        val boneNames = linkedSetOf<String>()
        val nameByTarget = mutableMapOf<String, String>() // part/id -> bone name
        var cubeCount = 0
        // Animation entries gathered from EVERY part/submodel (Fresh
        // Animations keeps them inside submodels and .jpm files, including
        // the root flip/offset that orients the model). Processed after all
        // bones exist so forward references resolve.
        val rawAnimationEntries = mutableListOf<JSONObject>()

        fun uniqueBoneName(raw: String): String {
            var name = raw.replace(Regex("[^A-Za-z0-9_]"), "_").ifBlank { "bone" }
            if (name in boneNames) {
                var i = 2
                while ("${name}_$i" in boneNames) i++
                name = "${name}_$i"
            }
            boneNames.add(name)
            return name
        }

        fun resolveModel(obj: JSONObject): JSONObject {
            val modelRef = obj.optString("model", "")
            if (modelRef.isNotBlank()) {
                val jpmText = jpmResolver(modelRef)
                if (jpmText != null) {
                    runCatching { JSONObject(jpmText) }.getOrNull()?.let { return it }
                }
                warnings.add("Modelo .jpm '$modelRef' não encontrado; parte '${obj.optString("part")}' pode ficar incompleta.")
            }
            return obj
        }

        fun addPart(
            rawObj: JSONObject,
            parentBone: String?,
            accTranslate: DoubleArray,
            depth: Int,
        ) {
            if (depth > 12) return
            val obj = resolveModel(rawObj)
            for (holder in listOf(rawObj, obj).distinct()) {
                val arr = holder.optJSONArray("animations") ?: continue
                for (i in 0 until arr.length()) {
                    arr.optJSONObject(i)?.let { rawAnimationEntries.add(it) }
                }
            }
            val part = rawObj.optString("part", "").ifBlank { obj.optString("part", "") }
            val id = rawObj.optString("id", "").ifBlank { obj.optString("id", "") }
            val boneName = uniqueBoneName(id.ifBlank { part.ifBlank { "part" } })
            if (part.isNotBlank()) nameByTarget.putIfAbsent(part, boneName)
            if (id.isNotBlank()) nameByTarget.putIfAbsent(id, boneName)
            nameByTarget.putIfAbsent(boneName, boneName)

            val translate = obj.optJSONArray("translate")
            val tx = accTranslate[0] + (translate?.optDouble(0, 0.0) ?: 0.0)
            val ty = accTranslate[1] + (translate?.optDouble(1, 0.0) ?: 0.0)
            val tz = accTranslate[2] + (translate?.optDouble(2, 0.0) ?: 0.0)
            val invert = obj.optString("invertAxis", "xy").lowercase()
            val mirror = obj.optString("mirrorTexture", "").lowercase()

            val bone = JSONObject()
            bone.put("name", boneName)
            if (parentBone != null) bone.put("parent", parentBone)
            bone.put("pivot", JSONArray(listOf(num(-tx), num(24.0 - ty), num(tz))))
            val rotate = obj.optJSONArray("rotate")
            if (rotate != null && rotate.length() >= 3) {
                val rx = rotate.optDouble(0, 0.0); val ry = rotate.optDouble(1, 0.0); val rz = rotate.optDouble(2, 0.0)
                if (rx != 0.0 || ry != 0.0 || rz != 0.0) {
                    bone.put("rotation", JSONArray(listOf(num(-rx), num(-ry), num(rz))))
                }
            }

            val cubes = JSONArray()
            val boxes = obj.optJSONArray("boxes")
            if (boxes != null) {
                for (i in 0 until boxes.length()) {
                    val box = boxes.optJSONObject(i) ?: continue
                    val coords = box.optJSONArray("coordinates") ?: continue
                    if (coords.length() < 6) continue
                    val bx = coords.optDouble(0, 0.0); val by = coords.optDouble(1, 0.0); val bz = coords.optDouble(2, 0.0)
                    val bw = coords.optDouble(3, 0.0); val bh = coords.optDouble(4, 0.0); val bd = coords.optDouble(5, 0.0)
                    if (bw <= 0 || bh <= 0 || bd <= 0) continue
                    val sizeAdd = box.optDouble("sizeAdd", 0.0)
                    val cube = JSONObject()
                    cube.put(
                        "origin",
                        JSONArray(
                            listOf(
                                num(-(tx + bx + bw) - sizeAdd),
                                num(24.0 - (ty + by + bh) - sizeAdd),
                                num(tz + bz - sizeAdd),
                            )
                        )
                    )
                    cube.put(
                        "size",
                        JSONArray(listOf(num(bw + 2 * sizeAdd), num(bh + 2 * sizeAdd), num(bd + 2 * sizeAdd)))
                    )
                    if (sizeAdd != 0.0) cube.put("inflate", num(sizeAdd))
                    if ("x" in mirror || "x" in invert && box.optBoolean("mirrorTexture", false)) {
                        cube.put("mirror", true)
                    }
                    val uvOffset = box.optJSONArray("textureOffset")
                    val faceUv = listOf("uvDown", "uvUp", "uvNorth", "uvSouth", "uvWest", "uvEast")
                        .any { box.has(it) }
                    when {
                        faceUv -> cube.put("uv", buildFaceUv(box))
                        uvOffset != null && uvOffset.length() >= 2 ->
                            cube.put("uv", JSONArray(listOf(uvOffset.optInt(0, 0), uvOffset.optInt(1, 0))))
                        else -> cube.put("uv", JSONArray(listOf(0, 0)))
                    }
                    cubes.put(cube)
                    cubeCount++
                }
            }
            if (cubes.length() > 0) bone.put("cubes", cubes)
            bones.put(bone)

            val submodels = obj.optJSONArray("submodels")
            if (submodels != null) {
                for (i in 0 until submodels.length()) {
                    submodels.optJSONObject(i)?.let {
                        addPart(it, boneName, doubleArrayOf(tx, ty, tz), depth + 1)
                    }
                }
            }
            obj.optJSONObject("submodel")?.let {
                addPart(it, boneName, doubleArrayOf(tx, ty, tz), depth + 1)
            }
        }

        for (i in 0 until models.length()) {
            models.optJSONObject(i)?.let { addPart(it, null, doubleArrayOf(0.0, 0.0, 0.0), 0) }
        }
        if (cubeCount == 0) {
            warnings.add("Nenhum cubo encontrado no modelo CEM de '$entityName'.")
            return null
        }

        // ---- Animations -------------------------------------------------
        val exprWarnings = linkedSetOf<String>()
        val boneAnim = linkedMapOf<String, MutableMap<String, MutableMap<String, String>>>()
        val varAssignments = mutableListOf<Pair<String, String>>()

        fun collectAnimations(animations: JSONArray?) {
            if (animations == null) return
            for (i in 0 until animations.length()) {
                val entry = animations.optJSONObject(i) ?: continue
                val keys = entry.keys()
                while (keys.hasNext()) {
                    val key = keys.next()
                    val expr = entry.optString(key, "")
                    if (expr.isBlank()) continue
                    when {
                        key.startsWith("var.") || key.startsWith("varb.") -> {
                            val varName = "variable.cem_" + key.substringAfter('.')
                                .replace(Regex("[^A-Za-z0-9_]"), "_")
                            varAssignments.add(varName to convertExpression(expr, exprWarnings))
                        }
                        key.startsWith("render.") ->
                            exprWarnings.add("Variável de renderização '$key' sem equivalente Molang; ignorada.")
                        else -> {
                            val target = key.substringBeforeLast('.', "")
                            val variable = key.substringAfterLast('.')
                            val boneName = nameByTarget[target.substringAfterLast(':')]
                                ?: nameByTarget[target]
                            if (boneName == null) {
                                exprWarnings.add("Animação para parte desconhecida '$target' ignorada.")
                                continue
                            }
                            val molang = convertExpression(expr, exprWarnings)
                            val channels = boneAnim.getOrPut(boneName) { mutableMapOf() }
                            when (variable) {
                                "rx", "ry", "rz" -> {
                                    val axis = variable[1].toString()
                                    // CEM rotations are radians; Bedrock wants
                                    // degrees. X/Y flip sign with the X/Y axis
                                    // mirror, same as static bone rotation —
                                    // without this the root flip that orients
                                    // Fresh Animations models turns mobs
                                    // (e.g. wandering trader) upside down.
                                    val signed = if (axis == "z") "($molang)" else "-($molang)"
                                    channels.getOrPut("rotation") { mutableMapOf() }[axis] =
                                        "$signed * 57.29577951"
                                }
                                "tx", "ty", "tz" -> {
                                    val axis = variable[1].toString()
                                    // Java Y grows down, X is mirrored in Bedrock space.
                                    val signed = when (axis) {
                                        "x", "y" -> "-($molang)"
                                        else -> "($molang)"
                                    }
                                    channels.getOrPut("position") { mutableMapOf() }[axis] = signed
                                }
                                "sx", "sy", "sz" -> {
                                    val axis = variable[1].toString()
                                    channels.getOrPut("scale") { mutableMapOf() }[axis] = "($molang)"
                                }
                                "visible", "visible_boxes" ->
                                    exprWarnings.add("Visibilidade animada de '$target' aproximada: Bedrock não oculta ossos por Molang nesta conversão.")
                                else ->
                                    exprWarnings.add("Variável de animação '$key' sem equivalente; ignorada.")
                            }
                        }
                    }
                }
            }
        }

        collectAnimations(root.optJSONArray("animations"))
        collectAnimations(JSONArray(rawAnimationEntries))
        warnings.addAll(exprWarnings)

        val animBones = JSONObject()
        for ((boneName, channels) in boneAnim) {
            val boneObj = JSONObject()
            for ((channel, axes) in channels) {
                boneObj.put(
                    channel,
                    JSONArray(
                        listOf(
                            axes["x"] ?: if (channel == "scale") "1.0" else "0.0",
                            axes["y"] ?: if (channel == "scale") "1.0" else "0.0",
                            axes["z"] ?: if (channel == "scale") "1.0" else "0.0",
                        )
                    )
                )
            }
            animBones.put(boneName, boneObj)
        }

        val clean = entityName.lowercase()
        val geometryId = "geometry.$clean.cem"
        val animationId = "animation.$clean.cem"
        val controllerId = "controller.animation.$clean.cem"
        val renderControllerId = "controller.render.$clean.cem"
        val texturePath = texturePathOverride ?: mapping.vanillaTexturePath

        val geometry = JSONObject().apply {
            put("format_version", "1.12.0")
            put(
                "minecraft:geometry",
                JSONArray().put(
                    JSONObject().apply {
                        put(
                            "description",
                            JSONObject().apply {
                                put("identifier", geometryId)
                                put("texture_width", texW)
                                put("texture_height", texH)
                                put("visible_bounds_width", 3)
                                put("visible_bounds_height", 3.5)
                                put("visible_bounds_offset", JSONArray(listOf(0, 1.25, 0)))
                            }
                        )
                        put("bones", bones)
                    }
                )
            )
        }

        val animation = JSONObject().apply {
            put("format_version", "1.8.0")
            put(
                "animations",
                JSONObject().put(
                    animationId,
                    JSONObject().apply {
                        put("loop", true)
                        put("animation_length", 1.0)
                        if (animBones.length() > 0) put("bones", animBones)
                    }
                )
            )
        }

        val controller = JSONObject().apply {
            put("format_version", "1.10.0")
            put(
                "animation_controllers",
                JSONObject().put(
                    controllerId,
                    JSONObject().apply {
                        put("initial_state", "default")
                        put(
                            "states",
                            JSONObject().put(
                                "default",
                                JSONObject().apply {
                                    put("animations", JSONArray().put("cem"))
                                    put("blend_transition", 0.0)
                                }
                            )
                        )
                    }
                )
            )
        }

        val renderController = JSONObject().apply {
            put("format_version", "1.8.0")
            put(
                "render_controllers",
                JSONObject().put(
                    renderControllerId,
                    JSONObject().apply {
                        put("geometry", "Geometry.default")
                        put("materials", JSONArray().put(JSONObject().put("*", "Material.default")))
                        put("textures", JSONArray().put("Texture.default"))
                    }
                )
            )
        }

        val clientEntity = JSONObject().apply {
            put("format_version", "1.10.0")
            put(
                "minecraft:client_entity",
                JSONObject().apply {
                    put(
                        "description",
                        JSONObject().apply {
                            put("identifier", mapping.bedrockId)
                            put("materials", JSONObject().put("default", "entity_alphatest"))
                            put("textures", JSONObject().put("default", texturePath))
                            put("geometry", JSONObject().put("default", geometryId))
                            put(
                                "animations",
                                JSONObject().apply {
                                    put("cem", animationId)
                                    put("cem_controller", controllerId)
                                }
                            )
                            put(
                                "scripts",
                                JSONObject().apply {
                                    if (varAssignments.isNotEmpty()) {
                                        put(
                                            "pre_animation",
                                            JSONArray(varAssignments.map { "${it.first} = ${it.second};" })
                                        )
                                    }
                                    put("animate", JSONArray().put("cem_controller"))
                                }
                            )
                            put("render_controllers", JSONArray().put(renderControllerId))
                            // No spawn_egg here: these are vanilla entities
                            // (minecraft:*), so the game keeps each mob's
                            // vanilla egg colours instead of one fixed colour.
                        }
                    )
                }
            )
        }

        return CemConversionResult(
            entityName = clean,
            bedrockIdentifier = mapping.bedrockId,
            files = linkedMapOf(
                "models/entity/$clean.geo.json" to geometry.toString(2),
                "animations/$clean.animation.json" to animation.toString(2),
                "animation_controllers/$clean.animation_controllers.json" to controller.toString(2),
                "render_controllers/$clean.render_controllers.json" to renderController.toString(2),
                "entity/$clean.entity.json" to clientEntity.toString(2),
            ),
            texturePath = texturePath,
            boneCount = bones.length(),
            animatedBoneCount = boneAnim.size,
            warnings = warnings,
        )
    }

    private fun buildFaceUv(box: JSONObject): JSONObject {
        val faces = JSONObject()
        val mapping = listOf(
            "uvDown" to "down", "uvUp" to "up", "uvNorth" to "north",
            "uvSouth" to "south", "uvWest" to "west", "uvEast" to "east",
        )
        for ((cemKey, bedrockKey) in mapping) {
            val arr = box.optJSONArray(cemKey) ?: continue
            if (arr.length() < 4) continue
            val u1 = arr.optDouble(0, 0.0); val v1 = arr.optDouble(1, 0.0)
            val u2 = arr.optDouble(2, 0.0); val v2 = arr.optDouble(3, 0.0)
            faces.put(
                bedrockKey,
                JSONObject().apply {
                    put("uv", JSONArray(listOf(num(u1), num(v1))))
                    put("uv_size", JSONArray(listOf(num(u2 - u1), num(v2 - v1))))
                }
            )
        }
        return faces
    }

    private fun num(v: Double): Any {
        val r = round(v * 10000) / 10000
        return if (r == r.toLong().toDouble()) r.toLong() else r
    }

    // ------------------------------------------------------------------
    // EMF expression -> Molang
    // ------------------------------------------------------------------

    private val VARIABLE_MAP = mapOf(
        "limb_swing" to "(query.walk_distance * 57.29577951)",
        "limb_speed" to "query.modified_move_speed",
        "limb_swing_speed" to "query.modified_move_speed",
        "age" to "(query.life_time * 20.0)",
        "time" to "(query.anim_time * 20.0)",
        "frame_time" to "query.delta_time",
        "head_pitch" to "query.head_x_rotation",
        "head_yaw" to "query.head_y_rotation",
        "health" to "query.health",
        "max_health" to "query.max_health",
        "hurt_time" to "query.hurt_time",
        "death_time" to "query.death_time",
        "swing_progress" to "query.attack_time",
        "is_child" to "query.is_baby",
        "is_baby" to "query.is_baby",
        "is_in_water" to "query.is_in_water",
        "is_on_ground" to "query.is_on_ground",
        "is_alive" to "query.is_alive",
        "is_sneaking" to "query.is_sneaking",
        "is_sprinting" to "query.is_sprinting",
        "is_riding" to "query.is_riding",
        "is_tamed" to "query.is_tamed",
        "is_sitting" to "query.is_sitting",
        "is_burning" to "query.is_on_fire",
        "is_invisible" to "query.is_invisible",
        "pos_x" to "query.position(0)",
        "pos_y" to "query.position(1)",
        "pos_z" to "query.position(2)",
        "rot_x" to "query.body_y_rotation",
        "rot_y" to "query.head_x_rotation",
        "pi" to "3.14159265",
        "true" to "1.0",
        "false" to "0.0",
    )

    /**
     * Translates one EMF/CEM expression to Molang. Unknown identifiers and
     * unsupported constructs become 0 and are reported via [warnings].
     */
    fun convertExpression(expr: String, warnings: MutableSet<String> = mutableSetOf()): String {
        val parser = ExprParser(expr, warnings)
        val result = parser.parseAll()
        return result.ifBlank { "0.0" }
    }

    private class ExprParser(
        private val input: String,
        private val warnings: MutableSet<String>,
    ) {
        private var pos = 0

        fun parseAll(): String {
            val out = parseTernary()
            skipWs()
            if (pos < input.length) {
                warnings.add("Expressão EMF parcialmente não reconhecida: '$input'.")
            }
            return out
        }

        private fun skipWs() { while (pos < input.length && input[pos].isWhitespace()) pos++ }
        private fun peek(): Char? { skipWs(); return input.getOrNull(pos) }
        private fun eat(s: String): Boolean {
            skipWs()
            return if (input.startsWith(s, pos)) { pos += s.length; true } else false
        }

        private fun parseTernary(): String {
            var left = parseOr()
            if (eat("?")) {
                val a = parseTernary()
                eat(":")
                val b = parseTernary()
                left = "($left ? $a : $b)"
            }
            return left
        }

        private fun parseOr(): String {
            var left = parseAnd()
            while (eat("||")) left = "($left || ${parseAnd()})"
            return left
        }

        private fun parseAnd(): String {
            var left = parseComparison()
            while (eat("&&")) left = "($left && ${parseComparison()})"
            return left
        }

        private fun parseComparison(): String {
            var left = parseAdd()
            while (true) {
                val op = listOf("==", "!=", "<=", ">=", "<", ">").firstOrNull { eat(it) } ?: break
                left = "($left $op ${parseAdd()})"
            }
            return left
        }

        private fun parseAdd(): String {
            var left = parseMul()
            while (true) {
                when {
                    eat("+") -> left = "($left + ${parseMul()})"
                    eat("-") -> left = "($left - ${parseMul()})"
                    else -> return left
                }
            }
        }

        private fun parseMul(): String {
            var left = parseUnary()
            while (true) {
                when {
                    eat("*") -> left = "($left * ${parseUnary()})"
                    eat("/") -> left = "($left / ${parseUnary()})"
                    eat("%") -> left = "math.mod($left, ${parseUnary()})"
                    else -> return left
                }
            }
        }

        private fun parseUnary(): String = when {
            eat("!") -> "(!${parseUnary()})"
            eat("-") -> "(-${parseUnary()})"
            eat("+") -> parseUnary()
            else -> parseAtom()
        }

        private fun parseAtom(): String {
            skipWs()
            val c = input.getOrNull(pos) ?: return "0.0"
            return when {
                c == '(' -> {
                    pos++
                    val inner = parseTernary()
                    eat(")")
                    "($inner)"
                }
                c.isDigit() || (c == '.' && input.getOrNull(pos + 1)?.isDigit() == true) -> {
                    val start = pos
                    while (pos < input.length && (input[pos].isDigit() || input[pos] == '.')) pos++
                    if (pos < input.length && (input[pos] == 'e' || input[pos] == 'E')) {
                        pos++
                        if (pos < input.length && (input[pos] == '+' || input[pos] == '-')) pos++
                        while (pos < input.length && input[pos].isDigit()) pos++
                    }
                    input.substring(start, pos)
                }
                c.isLetter() || c == '_' -> {
                    val start = pos
                    while (pos < input.length &&
                        (input[pos].isLetterOrDigit() || input[pos] == '_' || input[pos] == '.' || input[pos] == ':')
                    ) pos++
                    val name = input.substring(start, pos).trimEnd('.', ':')
                    if (peek() == '(') {
                        pos++ // consume '('
                        val args = mutableListOf<String>()
                        if (peek() != ')') {
                            while (true) {
                                args.add(parseTernary())
                                if (!eat(",")) break
                            }
                        }
                        eat(")")
                        convertFunction(name.lowercase(), args)
                    } else {
                        convertVariable(name)
                    }
                }
                else -> {
                    pos++
                    warnings.add("Caractere inesperado '$c' em expressão EMF; substituído por 0.")
                    "0.0"
                }
            }
        }

        private fun convertVariable(name: String): String {
            val lower = name.lowercase()
            VARIABLE_MAP[lower]?.let { return it }
            if (lower.startsWith("var.") || lower.startsWith("varb.")) {
                return "variable.cem_" + lower.substringAfter('.')
                    .replace(Regex("[^a-z0-9_]"), "_")
            }
            // Model variable reference like "leg1.rx" / "this.tx": no direct
            // Molang read-back of another bone; approximate with 0.
            warnings.add("Variável EMF '$name' sem equivalente Molang direto; aproximada como 0.")
            return "0.0"
        }

        private fun convertFunction(name: String, args: List<String>): String {
            fun a(i: Int) = args.getOrElse(i) { "0.0" }
            return when (name) {
                "sin" -> "math.sin(${a(0)})"
                "cos" -> "math.cos(${a(0)})"
                "tan" -> "math.tan(${a(0)})"
                "asin" -> "math.asin(${a(0)})"
                "acos" -> "math.acos(${a(0)})"
                "atan" -> "math.atan(${a(0)})"
                "atan2" -> "math.atan2(${a(0)}, ${a(1)})"
                "abs" -> "math.abs(${a(0)})"
                "floor" -> "math.floor(${a(0)})"
                "ceil" -> "math.ceil(${a(0)})"
                "round" -> "math.round(${a(0)})"
                "sqrt" -> "math.sqrt(${a(0)})"
                "pow" -> "math.pow(${a(0)}, ${a(1)})"
                "exp" -> "math.exp(${a(0)})"
                "min" -> args.reduceOrNull { acc, v -> "math.min($acc, $v)" } ?: "0.0"
                "max" -> args.reduceOrNull { acc, v -> "math.max($acc, $v)" } ?: "0.0"
                "clamp" -> "math.clamp(${a(0)}, ${a(1)}, ${a(2)})"
                // EMF lerp(k, x, y); Molang math.lerp(start, end, 0..1)
                "lerp" -> "math.lerp(${a(1)}, ${a(2)}, ${a(0)})"
                "torad" -> "(${a(0)} * 0.01745329252)"
                "todeg" -> "(${a(0)} * 57.29577951)"
                "fmod" -> "math.mod(${a(0)}, ${a(1)})"
                "frac" -> "(${a(0)} - math.floor(${a(0)}))"
                "signum" -> "(${a(0)} > 0 ? 1.0 : (${a(0)} < 0 ? -1.0 : 0.0))"
                "between" -> "(${a(0)} >= ${a(1)} && ${a(0)} <= ${a(2)})"
                "equals" -> "(math.abs(${a(0)} - ${a(1)}) < ${a(2)})"
                "in" -> if (args.size < 2) "0.0"
                    else args.drop(1).joinToString(" || ") { "(${a(0)} == $it)" }
                        .let { "($it)" }
                "if", "ifb" -> convertIf(args)
                "random" -> {
                    warnings.add("random() EMF aproximado por math.random(0, 1) sem seed.")
                    "math.random(0.0, 1.0)"
                }
                "print", "printb" -> "0.0"
                else -> {
                    warnings.add("Função EMF '$name' sem equivalente Molang; aproximada como 0.")
                    "0.0"
                }
            }
        }

        /** EMF if(cond, val, [cond2, val2, ...] elseVal) -> nested ternary. */
        private fun convertIf(args: List<String>): String {
            if (args.size < 3) return args.lastOrNull() ?: "0.0"
            var result = args.last()
            var i = args.size - 3
            while (i >= 0) {
                result = "(${args[i]} ? ${args[i + 1]} : $result)"
                i -= 2
            }
            return result
        }
    }
}
