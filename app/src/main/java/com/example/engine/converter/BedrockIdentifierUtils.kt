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
        val cleaned = raw.substringAfterLast('/')
            .substringBeforeLast('.')
            .lowercase()
            .replace(Regex("[^a-z0-9_]"), "_")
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
        val clean = trimmed.removePrefix("#")
        val ns = clean.substringBefore(':', missingDelimiterValue = "minecraft")
        val path = clean.substringAfter(':', missingDelimiterValue = clean)

        if (!isTag) {
            val mapped = when {
                ns == "minecraft" -> "minecraft:${mapJavaVanillaId(path)}"
                ns == modId -> "$modId:${sanitizeItemOrBlockName(path)}"
                else -> "$ns:${sanitizeItemOrBlockName(path)}"
            }
            return mapped to false
        }

        // Common Forge / Fabric / Vanilla tag mappings to Bedrock items or tags
        val tagMapped = when (clean.lowercase()) {
            "forge:ingots/iron", "c:iron_ingots" -> "minecraft:iron_ingot" to false
            "forge:ingots/gold", "c:gold_ingots" -> "minecraft:gold_ingot" to false
            "forge:ingots/copper", "c:copper_ingots" -> "minecraft:copper_ingot" to false
            "forge:gems/diamond", "c:diamonds" -> "minecraft:diamond" to false
            "forge:gems/emerald", "c:emeralds" -> "minecraft:emerald" to false
            "forge:rods/wooden", "c:wooden_rods", "forge:sticks" -> "minecraft:stick" to false
            "forge:cobblestone", "c:cobblestone", "minecraft:stone_tool_materials" -> "minecraft:cobblestone" to false
            "forge:stone", "c:stones" -> "minecraft:stone" to false
            "forge:leather", "c:leather" -> "minecraft:leather" to false
            "forge:string", "c:strings" -> "minecraft:string" to false
            "forge:feathers", "c:feathers" -> "minecraft:feather" to false
            "forge:slimeballs", "c:slime_balls" -> "minecraft:slime_ball" to false
            "forge:ender_pearls", "c:ender_pearls" -> "minecraft:ender_pearl" to false
            "forge:dusts/redstone", "c:redstone_dusts" -> "minecraft:redstone" to false
            "forge:dusts/glowstone", "c:glowstone_dusts" -> "minecraft:glowstone_dust" to false
            "minecraft:planks", "forge:planks", "c:planks" -> "minecraft:planks" to true
            "minecraft:logs", "forge:logs", "c:logs" -> "minecraft:logs" to true
            else -> {
                if (ns == modId) {
                    "$modId:${sanitizeItemOrBlockName(path)}" to true
                } else {
                    "minecraft:${mapJavaVanillaId(path)}" to false
                }
            }
        }
        return tagMapped
    }

    private fun mapJavaVanillaId(javaPath: String): String {
        return when (javaPath) {
            "enchanted_golden_apple" -> "enchanted_golden_apple"
            "oak_planks", "spruce_planks", "birch_planks", "jungle_planks",
            "acacia_planks", "dark_oak_planks", "mangrove_planks", "cherry_planks" -> javaPath
            "clay_ball" -> "clay_ball"
            "gunpowder" -> "gunpowder"
            "slime_ball" -> "slime_ball"
            "blaze_rod" -> "blaze_rod"
            "nether_wart" -> "nether_wart"
            "redstone" -> "redstone"
            else -> javaPath
        }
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
