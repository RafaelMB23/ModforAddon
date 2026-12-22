package com.example.engine.converter

import java.io.ByteArrayOutputStream
import java.nio.ByteBuffer
import java.util.UUID
import java.util.zip.CRC32
import java.util.zip.Deflater

object BedrockIdentifierUtils {

    fun deterministicUuid(seed: String): String {
        return UUID.nameUUIDFromBytes(seed.toByteArray(Charsets.UTF_8)).toString()
    }

    fun sanitizeNamespace(raw: String): String {
        val cleaned = raw.lowercase().replace(Regex("[^a-z0-9_]"), "_").trim('_')
        return cleaned.ifBlank { "mod_addon" }.take(24)
    }

    fun sanitizeItemOrBlockName(raw: String): String {
        val base = raw.substringAfterLast('/').substringBeforeLast('.')
        val snake = base.replace(Regex("([a-z0-9])([A-Z])"), "$1_$2")
            .replace(Regex("([A-Z]+)([A-Z][a-z])"), "$1_$2")
        val cleaned = snake.lowercase()
            .replace(Regex("[^a-z0-9_]"), "_")
            .replace(Regex("_+"), "_")
            .trim('_')
        return cleaned.ifBlank { "custom_entry" }
    }

    fun parseVersionTriple(versionStr: String): List<Int> {
        val nums = versionStr.split('.').mapNotNull { it.trim().toIntOrNull() }
        return listOf(
            nums.getOrElse(0) { 1 },
            nums.getOrElse(1) { 21 },
            nums.getOrElse(2) { 40 },
        )
    }

    fun translateJavaItemOrTag(rawId: String, modId: String): Pair<String, Boolean> {
        val trimmed = rawId.trim()
        val isTag = trimmed.startsWith("#")
        val clean = trimmed.removePrefix("#").lowercase()
        val ns = clean.substringBefore(':', missingDelimiterValue = "minecraft")
        val path = clean.substringAfter(':', missingDelimiterValue = clean)

        if (!isTag) {
            val mapped = when {
                ns == "minecraft" -> "minecraft:${mapJavaVanillaId(path)}"
                ns == modId -> "$modId:${sanitizeItemOrBlockName(path)}"
                else -> "${sanitizeNamespace(ns)}:${sanitizeItemOrBlockName(path)}"
            }
            return mapped to false
        }

        // Common Forge / NeoForge / Fabric (c:) / Vanilla tag mappings to Bedrock items or tags
        val tagMapped = when (clean) {
            "forge:ingots/iron", "c:ingots/iron", "c:iron_ingots" -> "minecraft:iron_ingot" to false
            "forge:ingots/gold", "c:ingots/gold", "c:gold_ingots" -> "minecraft:gold_ingot" to false
            "forge:ingots/copper", "c:ingots/copper", "c:copper_ingots" -> "minecraft:copper_ingot" to false
            "forge:ingots/netherite", "c:ingots/netherite", "c:netherite_ingots" -> "minecraft:netherite_ingot" to false
            "forge:gems/diamond", "c:gems/diamond", "c:diamonds" -> "minecraft:diamond" to false
            "forge:gems/emerald", "c:gems/emerald", "c:emeralds" -> "minecraft:emerald" to false
            "forge:gems/amethyst", "c:gems/amethyst", "c:amethyst_shards" -> "minecraft:amethyst_shard" to false
            "forge:gems/quartz", "c:gems/quartz", "c:quartz" -> "minecraft:quartz" to false
            "forge:gems/lapis", "c:gems/lapis", "c:lapis" -> "minecraft:lapis_lazuli" to false
            "forge:nuggets/iron", "c:nuggets/iron" -> "minecraft:iron_nugget" to false
            "forge:nuggets/gold", "c:nuggets/gold" -> "minecraft:gold_nugget" to false
            "forge:raw_materials/iron", "c:raw_materials/iron" -> "minecraft:raw_iron" to false
            "forge:raw_materials/gold", "c:raw_materials/gold" -> "minecraft:raw_gold" to false
            "forge:raw_materials/copper", "c:raw_materials/copper" -> "minecraft:raw_copper" to false
            "forge:storage_blocks/iron", "c:storage_blocks/iron" -> "minecraft:iron_block" to false
            "forge:storage_blocks/gold", "c:storage_blocks/gold" -> "minecraft:gold_block" to false
            "forge:storage_blocks/diamond", "c:storage_blocks/diamond" -> "minecraft:diamond_block" to false
            "forge:storage_blocks/emerald", "c:storage_blocks/emerald" -> "minecraft:emerald_block" to false
            "forge:storage_blocks/redstone", "c:storage_blocks/redstone" -> "minecraft:redstone_block" to false
            "forge:storage_blocks/coal", "c:storage_blocks/coal" -> "minecraft:coal_block" to false
            "forge:rods/wooden", "c:rods/wooden", "c:wooden_rods", "forge:sticks" -> "minecraft:stick" to false
            "forge:rods/blaze", "c:rods/blaze" -> "minecraft:blaze_rod" to false
            "forge:cobblestone", "c:cobblestones", "c:cobblestone",
            "minecraft:stone_tool_materials", "minecraft:stone_crafting_materials" -> "minecraft:cobblestone" to false
            "forge:stone", "c:stones", "c:stone" -> "minecraft:stone" to false
            "forge:obsidian", "c:obsidians", "c:obsidian" -> "minecraft:obsidian" to false
            "forge:glass", "c:glass_blocks", "c:glass" -> "minecraft:glass" to false
            "forge:glass_panes", "c:glass_panes" -> "minecraft:glass_pane" to false
            "forge:chests", "forge:chests/wooden", "c:chests", "c:chests/wooden" -> "minecraft:chest" to false
            "forge:leather", "c:leathers", "c:leather" -> "minecraft:leather" to false
            "forge:string", "c:strings", "c:string" -> "minecraft:string" to false
            "forge:feathers", "c:feathers" -> "minecraft:feather" to false
            "forge:bones", "c:bones" -> "minecraft:bone" to false
            "forge:gunpowder", "c:gunpowders", "c:gunpowder" -> "minecraft:gunpowder" to false
            "forge:slimeballs", "c:slime_balls", "c:slimeballs" -> "minecraft:slime_ball" to false
            "forge:ender_pearls", "c:ender_pearls" -> "minecraft:ender_pearl" to false
            "forge:dusts/redstone", "c:dusts/redstone", "c:redstone_dusts" -> "minecraft:redstone" to false
            "forge:dusts/glowstone", "c:dusts/glowstone", "c:glowstone_dusts" -> "minecraft:glowstone_dust" to false
            "forge:crops/wheat", "c:crops/wheat" -> "minecraft:wheat" to false
            "forge:seeds/wheat", "c:seeds/wheat" -> "minecraft:wheat_seeds" to false
            "forge:eggs", "c:eggs" -> "minecraft:egg" to false
            "minecraft:coals" -> "minecraft:coal" to false
            "minecraft:planks", "forge:planks", "c:planks" -> "minecraft:planks" to true
            "minecraft:logs", "minecraft:logs_that_burn", "forge:logs", "c:logs" -> "minecraft:logs" to true
            "minecraft:wool", "c:wools" -> "minecraft:wool" to true
            "minecraft:sand", "forge:sand", "c:sands" -> "minecraft:sand" to true
            "minecraft:wooden_slabs" -> "minecraft:wooden_slab" to true
            "minecraft:stone_bricks" -> "minecraft:stone_bricks" to false
            else -> {
                val subPath = path.substringAfterLast('/')
                if (ns == modId || (ns != "forge" && ns != "c" && ns != "neoforge" && ns != "minecraft")) {
                    "${sanitizeNamespace(ns)}:${sanitizeItemOrBlockName(path)}" to true
                } else {
                    "minecraft:${mapJavaVanillaId(subPath)}" to false
                }
            }
        }
        return tagMapped
    }

    /** Maps common Java 1.13–1.21 item/block IDs to Bedrock equivalents (Geyser/Chunker conventions). */
    fun mapJavaVanillaId(javaPath: String): String {
        val clean = javaPath.lowercase().removePrefix("minecraft:")
        return when (clean) {
            "short_grass", "grass" -> "short_grass"
            "snow" -> "snow_layer"
            "snow_block" -> "snow"
            "cobweb" -> "web"
            "magma_block" -> "magma"
            "bricks" -> "brick_block"
            "nether_bricks" -> "nether_brick"
            "red_nether_bricks" -> "red_nether_brick"
            "end_stone_bricks" -> "end_bricks"
            "nether_quartz_ore" -> "quartz_ore"
            "jack_o_lantern" -> "lit_pumpkin"
            "lily_pad" -> "waterlily"
            "spawner" -> "mob_spawner"
            "scute" -> "turtle_scute"
            "zombified_piglin_spawn_egg" -> "zombie_pigman_spawn_egg"
            "terracotta" -> "hardened_clay"
            "oak_door" -> "wooden_door"
            "note_block" -> "noteblock"
            "slime_block" -> "slime"
            "hay_block" -> "hay_block"
            "rooted_dirt" -> "dirt_with_roots"
            "sugar_cane" -> "sugar_cane"
            "enchanted_golden_apple" -> "enchanted_golden_apple"
            else -> clean
        }
    }

    fun mapJavaEntityId(rawId: String, modId: String): String {
        val trimmed = rawId.trim().lowercase()
        val ns = trimmed.substringBefore(':', "minecraft")
        val path = trimmed.substringAfter(':', trimmed)
        if (ns != "minecraft") {
            return if (ns == modId) "$modId:${sanitizeItemOrBlockName(path)}"
            else "${sanitizeNamespace(ns)}:${sanitizeItemOrBlockName(path)}"
        }
        val mapped = when (path) {
            "zombified_piglin" -> "zombie_pigman"
            "snow_golem" -> "snow_golem"
            "iron_golem" -> "iron_golem"
            "chest_minecart" -> "chest_minecart"
            "hopper_minecart" -> "hopper_minecart"
            "tnt_minecart" -> "tnt_minecart"
            "furnace_minecart" -> "minecart"
            "item" -> "item"
            "experience_orb" -> "xp_orb"
            "end_crystal" -> "ender_crystal"
            "fishing_bobber" -> "fishing_hook"
            "lightning_bolt" -> "lightning_bolt"
            else -> path
        }
        return "minecraft:$mapped"
    }

    fun mapJavaEffectId(rawId: String): String {
        val clean = rawId.trim().lowercase().substringAfter(':')
        return when (clean) {
            "jump", "jump_boost" -> "jump_boost"
            "mining_fatigue", "slow_digging" -> "mining_fatigue"
            "haste", "fast_digging" -> "haste"
            "instant_health", "heal" -> "instant_health"
            "instant_damage", "harm" -> "instant_damage"
            "nausea", "confusion" -> "nausea"
            "resistance", "damage_resistance" -> "resistance"
            "strength", "increase_damage" -> "strength"
            "slowness", "move_slowdown" -> "slowness"
            "speed", "move_speed" -> "speed"
            else -> clean
        }
    }

    fun mapJavaBlockToBedrockState(
        javaName: String,
        javaProps: Map<String, String>,
        modId: String,
    ): Pair<String, Map<String, Any>> {
        val clean = javaName.trim().lowercase()
        val ns = clean.substringBefore(':', "minecraft")
        val path = clean.substringAfter(':', clean)
        if (ns != "minecraft") {
            val outStates = linkedMapOf<String, Any>()
            val facing = javaProps["facing"]
            if (!facing.isNullOrBlank()) {
                outStates["minecraft:cardinal_direction"] = facing
            }
            val axis = javaProps["axis"]
            if (!axis.isNullOrBlank()) {
                outStates["minecraft:block_face"] = when (axis) {
                    "x" -> "east"
                    "z" -> "north"
                    else -> "up"
                }
            }
            val targetNs = if (ns == modId) modId else sanitizeNamespace(ns)
            return "$targetNs:${sanitizeItemOrBlockName(path)}" to outStates
        }

        val mappedName = "minecraft:${mapJavaVanillaId(path)}"
        val states = linkedMapOf<String, Any>()
        javaProps["facing"]?.let { f ->
            when {
                "stairs" in path || "door" in path || "furnace" in path || "chest" in path -> {
                    states["minecraft:cardinal_direction"] = f
                }
                "torch" in path -> {
                    states["torch_facing_direction"] = when (f) {
                        "up" -> "top"
                        else -> f
                    }
                }
                else -> states["facing_direction"] = when (f) {
                    "down" -> 0
                    "up" -> 1
                    "north" -> 2
                    "south" -> 3
                    "west" -> 4
                    "east" -> 5
                    else -> 2
                }
            }
        }
        javaProps["axis"]?.let { axis ->
            states["pillar_axis"] = axis
        }
        javaProps["half"]?.let { half ->
            if ("slab" in path) {
                states["minecraft:vertical_half"] = if (half == "top") "top" else "bottom"
            } else if ("stairs" in path) {
                states["upside_down_bit"] = (half == "top")
            }
        }
        javaProps["open"]?.let { open ->
            states["open_bit"] = (open == "true")
        }
        javaProps["lit"]?.let { lit ->
            states["lit"] = (lit == "true")
        }
        javaProps["age"]?.toIntOrNull()?.let { age ->
            states["growth"] = age.coerceIn(0, 7)
        }
        return mappedName to states
    }

    /**
     * Generates a valid minimal 16x16 RGBA PNG icon as fallback when a mod has no icon.png.
     */
    fun generateFallbackPackIconPng(): ByteArray {
        val width = 16
        val height = 16
        val rawData = ByteArrayOutputStream()
        for (y in 0 until height) {
            rawData.write(0) // filter type 0
            for (x in 0 until width) {
                val isBorder = x == 0 || y == 0 || x == width - 1 || y == height - 1
                val isInnerGem = x in 4..11 && y in 4..11
                val isCore = x in 6..9 && y in 6..9
                when {
                    isBorder -> {
                        rawData.write(11)
                        rawData.write(18)
                        rawData.write(14)
                        rawData.write(255)
                    }
                    isCore -> {
                        rawData.write(74)
                        rawData.write(222)
                        rawData.write(128)
                        rawData.write(255)
                    }
                    isInnerGem -> {
                        rawData.write(34)
                        rawData.write(197)
                        rawData.write(94)
                        rawData.write(255)
                    }
                    else -> {
                        rawData.write(24)
                        rawData.write(34)
                        rawData.write(29)
                        rawData.write(255)
                    }
                }
            }
        }

        val deflater = Deflater()
        val rawBytes = rawData.toByteArray()
        deflater.setInput(rawBytes)
        deflater.finish()
        val compressed = ByteArrayOutputStream()
        val buf = ByteArray(1024)
        while (!deflater.finished()) {
            val len = deflater.deflate(buf)
            compressed.write(buf, 0, len)
        }
        deflater.end()

        val png = ByteArrayOutputStream()
        png.write(byteArrayOf(137.toByte(), 80, 78, 71, 13, 10, 26, 10))
        writePngChunk(png, "IHDR", ByteBuffer.allocate(13).apply {
            putInt(width)
            putInt(height)
            put(8.toByte()) // bit depth
            put(6.toByte()) // RGBA
            put(0.toByte())
            put(0.toByte())
            put(0.toByte())
        }.array())
        writePngChunk(png, "IDAT", compressed.toByteArray())
        writePngChunk(png, "IEND", ByteArray(0))
        return png.toByteArray()
    }

    private fun writePngChunk(out: ByteArrayOutputStream, type: String, data: ByteArray) {
        val typeBytes = type.toByteArray(Charsets.US_ASCII)
        out.write(ByteBuffer.allocate(4).putInt(data.size).array())
        out.write(typeBytes)
        out.write(data)
        val crc = CRC32().apply {
            update(typeBytes)
            update(data)
        }.value
        out.write(ByteBuffer.allocate(4).putInt(crc.toInt()).array())
    }
}
