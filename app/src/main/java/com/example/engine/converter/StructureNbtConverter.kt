package com.example.engine.converter

import java.io.ByteArrayInputStream
import java.io.ByteArrayOutputStream
import java.io.DataInput
import java.io.DataInputStream
import java.io.File
import java.nio.ByteBuffer
import java.nio.ByteOrder
import java.util.zip.GZIPInputStream

/**
 * Pure-Kotlin converter from Java Edition `.nbt` structure files (Big-Endian GZIP NBT)
 * to Minecraft Bedrock Edition `.mcstructure` files (Little-Endian uncompressed NBT),
 * implementing the Bedrock structure NBT layout (`format_version=1`, `size`,
 * `structure_world_origin`, dual `block_indices`, `palette.default.block_palette`,
 * `block_position_data`, `entities`).
 */
object StructureNbtConverter {

    private const val TAG_END = 0
    private const val TAG_BYTE = 1
    private const val TAG_SHORT = 2
    private const val TAG_INT = 3
    private const val TAG_LONG = 4
    private const val TAG_FLOAT = 5
    private const val TAG_DOUBLE = 6
    private const val TAG_BYTE_ARRAY = 7
    private const val TAG_STRING = 8
    private const val TAG_LIST = 9
    private const val TAG_COMPOUND = 10
    private const val TAG_INT_ARRAY = 11
    private const val TAG_LONG_ARRAY = 12

    private const val BEDROCK_BLOCK_VERSION = 18040335
    private const val MAX_STRUCTURE_VOLUME = 512 * 512 * 512

    data class ConvertedStructure(
        val mcstructureBytes: ByteArray,
        val sizeX: Int,
        val sizeY: Int,
        val sizeZ: Int,
        val blockCount: Int,
        val paletteCount: Int,
    )

    private sealed class NbtTag {
        data class ByteTag(val v: Byte) : NbtTag()
        data class ShortTag(val v: Short) : NbtTag()
        data class IntTag(val v: Int) : NbtTag()
        data class LongTag(val v: Long) : NbtTag()
        data class FloatTag(val v: Float) : NbtTag()
        data class DoubleTag(val v: Double) : NbtTag()
        data class ByteArrayTag(val v: ByteArray) : NbtTag()
        data class StringTag(val v: String) : NbtTag()
        data class ListTag(val elementType: Int, val items: List<NbtTag>) : NbtTag()
        data class CompoundTag(val map: LinkedHashMap<String, NbtTag>) : NbtTag()
        data class IntArrayTag(val v: IntArray) : NbtTag()
        data class LongArrayTag(val v: LongArray) : NbtTag()
    }

    fun convertFile(nbtFile: File, modId: String): ConvertedStructure? {
        if (!nbtFile.exists() || !nbtFile.isFile || nbtFile.length() < 8) return null
        return convertBytes(nbtFile.readBytes(), modId)
    }

    fun convertBytes(rawBytes: ByteArray, modId: String): ConvertedStructure? {
        val root = runCatching { readJavaNbtRoot(rawBytes) }.getOrNull() ?: return null
        val sizeList = (root.map["size"] as? NbtTag.ListTag)?.items.orEmpty()
        if (sizeList.size < 3) return null
        val sx = (sizeList[0] as? NbtTag.IntTag)?.v ?: return null
        val sy = (sizeList[1] as? NbtTag.IntTag)?.v ?: return null
        val sz = (sizeList[2] as? NbtTag.IntTag)?.v ?: return null
        if (sx <= 0 || sy <= 0 || sz <= 0) return null
        val volumeLong = sx.toLong() * sy.toLong() * sz.toLong()
        if (volumeLong <= 0 || volumeLong > MAX_STRUCTURE_VOLUME) return null
        val volume = volumeLong.toInt()

        // Java structure stores either `palette` (List<Compound>) or `palettes` (List<List<Compound>>)
        val javaPaletteList: List<NbtTag.CompoundTag> = when {
            root.map["palette"] is NbtTag.ListTag ->
                (root.map["palette"] as NbtTag.ListTag).items.filterIsInstance<NbtTag.CompoundTag>()
            root.map["palettes"] is NbtTag.ListTag ->
                ((root.map["palettes"] as NbtTag.ListTag).items.firstOrNull() as? NbtTag.ListTag)
                    ?.items?.filterIsInstance<NbtTag.CompoundTag>().orEmpty()
            else -> emptyList()
        }
        if (javaPaletteList.isEmpty()) return null

        val bedrockPaletteTags = mutableListOf<NbtTag.CompoundTag>()
        val javaIdxToBedrockIdx = IntArray(javaPaletteList.size) { -1 }
        val isWaterloggedPalette = BooleanArray(javaPaletteList.size)
        val paletteDedupe = linkedMapOf<String, Int>()
        var waterPaletteIdx = -1

        fun ensureWaterPalette(): Int {
            if (waterPaletteIdx >= 0) return waterPaletteIdx
            val statesCompound = NbtTag.CompoundTag(linkedMapOf("liquid_depth" to NbtTag.IntTag(0)))
            val entry = NbtTag.CompoundTag(
                linkedMapOf(
                    "name" to NbtTag.StringTag("minecraft:water"),
                    "states" to statesCompound,
                    "version" to NbtTag.IntTag(BEDROCK_BLOCK_VERSION),
                )
            )
            waterPaletteIdx = bedrockPaletteTags.size
            bedrockPaletteTags.add(entry)
            return waterPaletteIdx
        }

        javaPaletteList.forEachIndexed { jIdx, jEntry ->
            val rawBlockName = (jEntry.map["Name"] as? NbtTag.StringTag)?.v ?: "minecraft:air"
            val propsCompound = jEntry.map["Properties"] as? NbtTag.CompoundTag
            val propsMap = linkedMapOf<String, String>()
            propsCompound?.map?.forEach { (k, v) ->
                if (v is NbtTag.StringTag) propsMap[k] = v.v
            }

            if (propsMap["waterlogged"] == "true") {
                isWaterloggedPalette[jIdx] = true
            }

            // Structure void / air leave index as -1 (do not overwrite existing world blocks)
            val cleanLower = rawBlockName.lowercase()
            if (cleanLower == "minecraft:structure_void") {
                javaIdxToBedrockIdx[jIdx] = -1
                return@forEachIndexed
            }

            val (bedrockName, bedrockStatesMap) = BedrockIdentifierUtils.mapJavaBlockToBedrockState(
                javaName = rawBlockName,
                javaProps = propsMap,
                modId = modId,
            )

            val statesTag = NbtTag.CompoundTag(LinkedHashMap())
            bedrockStatesMap.forEach { (sk, sv) ->
                statesTag.map[sk] = when (sv) {
                    is Boolean -> NbtTag.ByteTag(if (sv) 1 else 0)
                    is Int -> NbtTag.IntTag(sv)
                    else -> NbtTag.StringTag(sv.toString())
                }
            }

            val sig = "$bedrockName|$bedrockStatesMap"
            val bIdx = paletteDedupe.getOrPut(sig) {
                val entry = NbtTag.CompoundTag(
                    linkedMapOf(
                        "name" to NbtTag.StringTag(bedrockName),
                        "states" to statesTag,
                        "version" to NbtTag.IntTag(BEDROCK_BLOCK_VERSION),
                    )
                )
                val newIndex = bedrockPaletteTags.size
                bedrockPaletteTags.add(entry)
                newIndex
            }
            javaIdxToBedrockIdx[jIdx] = bIdx
        }

        val layer0 = IntArray(volume) { -1 }
        val layer1 = IntArray(volume) { -1 }
        val blockPositionData = NbtTag.CompoundTag(LinkedHashMap())
        var placedBlocks = 0

        val blocksList = (root.map["blocks"] as? NbtTag.ListTag)?.items
            ?.filterIsInstance<NbtTag.CompoundTag>().orEmpty()

        for (b in blocksList) {
            val posList = (b.map["pos"] as? NbtTag.ListTag)?.items ?: continue
            if (posList.size < 3) continue
            val x = (posList[0] as? NbtTag.IntTag)?.v ?: continue
            val y = (posList[1] as? NbtTag.IntTag)?.v ?: continue
            val z = (posList[2] as? NbtTag.IntTag)?.v ?: continue
            if (x !in 0 until sx || y !in 0 until sy || z !in 0 until sz) continue

            val stateIdx = (b.map["state"] as? NbtTag.IntTag)?.v ?: continue
            if (stateIdx !in javaIdxToBedrockIdx.indices) continue

            val bedrockIdx = javaIdxToBedrockIdx[stateIdx]
            if (bedrockIdx >= 0) {
                // Bedrock .mcstructure flat order: (x * sizeY * sizeZ) + (y * sizeZ) + z
                val flatIdx = (x * sy * sz) + (y * sz) + z
                layer0[flatIdx] = bedrockIdx
                if (isWaterloggedPalette[stateIdx]) {
                    layer1[flatIdx] = ensureWaterPalette()
                }
                placedBlocks++

                // Preserve chest loot table metadata if present on Java TileEntity NBT
                val blockNbt = b.map["nbt"] as? NbtTag.CompoundTag
                val lootTable = (blockNbt?.map?.get("LootTable") as? NbtTag.StringTag)?.v
                if (!lootTable.isNullOrBlank()) {
                    val cleanLoot = "loot_tables/" + lootTable.substringAfter(':').removePrefix("loot_tables/") + ".json"
                    val beData = NbtTag.CompoundTag(
                        linkedMapOf(
                            "LootTable" to NbtTag.StringTag(cleanLoot),
                            "id" to NbtTag.StringTag("Chest"),
                            "x" to NbtTag.IntTag(x),
                            "y" to NbtTag.IntTag(y),
                            "z" to NbtTag.IntTag(z),
                        )
                    )
                    blockPositionData.map[flatIdx.toString()] = NbtTag.CompoundTag(
                        linkedMapOf("block_entity_data" to beData)
                    )
                }
            }
        }

        val bedrockRoot = NbtTag.CompoundTag(
            linkedMapOf(
                "format_version" to NbtTag.IntTag(1),
                "size" to NbtTag.ListTag(TAG_INT, listOf(NbtTag.IntTag(sx), NbtTag.IntTag(sy), NbtTag.IntTag(sz))),
                "structure_world_origin" to NbtTag.ListTag(TAG_INT, listOf(NbtTag.IntTag(0), NbtTag.IntTag(0), NbtTag.IntTag(0))),
                "structure" to NbtTag.CompoundTag(
                    linkedMapOf(
                        "block_indices" to NbtTag.ListTag(
                            TAG_LIST,
                            listOf(
                                NbtTag.ListTag(TAG_INT, layer0.map { NbtTag.IntTag(it) }),
                                NbtTag.ListTag(TAG_INT, layer1.map { NbtTag.IntTag(it) }),
                            )
                        ),
                        "entities" to NbtTag.ListTag(TAG_END, emptyList()),
                        "palette" to NbtTag.CompoundTag(
                            linkedMapOf(
                                "default" to NbtTag.CompoundTag(
                                    linkedMapOf(
                                        "block_palette" to NbtTag.ListTag(TAG_COMPOUND, bedrockPaletteTags),
                                        "block_position_data" to blockPositionData,
                                    )
                                )
                            )
                        ),
                    )
                ),
            )
        )

        val outBytes = writeLittleEndianNbtRoot(bedrockRoot)
        return ConvertedStructure(
            mcstructureBytes = outBytes,
            sizeX = sx,
            sizeY = sy,
            sizeZ = sz,
            blockCount = placedBlocks,
            paletteCount = bedrockPaletteTags.size,
        )
    }

    private fun readJavaNbtRoot(rawBytes: ByteArray): NbtTag.CompoundTag? {
        val isGzip = rawBytes.size >= 2 && rawBytes[0] == 0x1f.toByte() && rawBytes[1] == 0x8b.toByte()
        val inputStream = if (isGzip) {
            GZIPInputStream(ByteArrayInputStream(rawBytes))
        } else {
            ByteArrayInputStream(rawBytes)
        }
        DataInputStream(inputStream).use { dis ->
            val rootType = dis.readUnsignedByte()
            if (rootType != TAG_COMPOUND) return null
            readBigEndianString(dis) // root name
            return readBigEndianPayload(dis, TAG_COMPOUND) as? NbtTag.CompoundTag
        }
    }

    private fun readBigEndianString(dis: DataInput): String {
        val len = dis.readUnsignedShort()
        val bytes = ByteArray(len)
        dis.readFully(bytes)
        return String(bytes, Charsets.UTF_8)
    }

    private fun readBigEndianPayload(dis: DataInput, type: Int): NbtTag = when (type) {
        TAG_BYTE -> NbtTag.ByteTag(dis.readByte())
        TAG_SHORT -> NbtTag.ShortTag(dis.readShort())
        TAG_INT -> NbtTag.IntTag(dis.readInt())
        TAG_LONG -> NbtTag.LongTag(dis.readLong())
        TAG_FLOAT -> NbtTag.FloatTag(dis.readFloat())
        TAG_DOUBLE -> NbtTag.DoubleTag(dis.readDouble())
        TAG_BYTE_ARRAY -> {
            val len = dis.readInt().coerceAtLeast(0)
            val arr = ByteArray(len)
            dis.readFully(arr)
            NbtTag.ByteArrayTag(arr)
        }
        TAG_STRING -> NbtTag.StringTag(readBigEndianString(dis))
        TAG_LIST -> {
            val elemType = dis.readUnsignedByte()
            val len = dis.readInt().coerceAtLeast(0)
            val list = ArrayList<NbtTag>(len.coerceAtMost(100_000))
            repeat(len) {
                list.add(readBigEndianPayload(dis, elemType))
            }
            NbtTag.ListTag(elemType, list)
        }
        TAG_COMPOUND -> {
            val map = LinkedHashMap<String, NbtTag>()
            while (true) {
                val childType = dis.readUnsignedByte()
                if (childType == TAG_END) break
                val name = readBigEndianString(dis)
                map[name] = readBigEndianPayload(dis, childType)
            }
            NbtTag.CompoundTag(map)
        }
        TAG_INT_ARRAY -> {
            val len = dis.readInt().coerceAtLeast(0)
            val arr = IntArray(len) { dis.readInt() }
            NbtTag.IntArrayTag(arr)
        }
        TAG_LONG_ARRAY -> {
            val len = dis.readInt().coerceAtLeast(0)
            val arr = LongArray(len) { dis.readLong() }
            NbtTag.LongArrayTag(arr)
        }
        else -> error("Unsupported NBT tag type $type")
    }

    private fun writeLittleEndianNbtRoot(root: NbtTag.CompoundTag): ByteArray {
        val out = ByteArrayOutputStream()
        out.write(TAG_COMPOUND)
        writeLittleEndianString(out, "")
        writeLittleEndianPayload(out, root)
        return out.toByteArray()
    }

    private fun writeLittleEndianString(out: ByteArrayOutputStream, text: String) {
        val bytes = text.toByteArray(Charsets.UTF_8)
        out.write(bytes.size and 0xFF)
        out.write((bytes.size ushr 8) and 0xFF)
        out.write(bytes)
    }

    private fun writeLittleEndianInt(out: ByteArrayOutputStream, value: Int) {
        out.write(value and 0xFF)
        out.write((value ushr 8) and 0xFF)
        out.write((value ushr 16) and 0xFF)
        out.write((value ushr 24) and 0xFF)
    }

    private fun writeLittleEndianShort(out: ByteArrayOutputStream, value: Short) {
        val v = value.toInt()
        out.write(v and 0xFF)
        out.write((v ushr 8) and 0xFF)
    }

    private fun writeLittleEndianLong(out: ByteArrayOutputStream, value: Long) {
        val buf = ByteBuffer.allocate(8).order(ByteOrder.LITTLE_ENDIAN).putLong(value).array()
        out.write(buf)
    }

    private fun writeLittleEndianPayload(out: ByteArrayOutputStream, tag: NbtTag) {
        when (tag) {
            is NbtTag.ByteTag -> out.write(tag.v.toInt() and 0xFF)
            is NbtTag.ShortTag -> writeLittleEndianShort(out, tag.v)
            is NbtTag.IntTag -> writeLittleEndianInt(out, tag.v)
            is NbtTag.LongTag -> writeLittleEndianLong(out, tag.v)
            is NbtTag.FloatTag -> writeLittleEndianInt(out, java.lang.Float.floatToRawIntBits(tag.v))
            is NbtTag.DoubleTag -> writeLittleEndianLong(out, java.lang.Double.doubleToRawLongBits(tag.v))
            is NbtTag.ByteArrayTag -> {
                writeLittleEndianInt(out, tag.v.size)
                out.write(tag.v)
            }
            is NbtTag.StringTag -> writeLittleEndianString(out, tag.v)
            is NbtTag.ListTag -> {
                out.write(tag.elementType and 0xFF)
                writeLittleEndianInt(out, tag.items.size)
                for (item in tag.items) {
                    writeLittleEndianPayload(out, item)
                }
            }
            is NbtTag.CompoundTag -> {
                for ((name, child) in tag.map) {
                    out.write(tagTypeOf(child))
                    writeLittleEndianString(out, name)
                    writeLittleEndianPayload(out, child)
                }
                out.write(TAG_END)
            }
            is NbtTag.IntArrayTag -> {
                writeLittleEndianInt(out, tag.v.size)
                for (x in tag.v) writeLittleEndianInt(out, x)
            }
            is NbtTag.LongArrayTag -> {
                writeLittleEndianInt(out, tag.v.size)
                for (x in tag.v) writeLittleEndianLong(out, x)
            }
        }
    }

    private fun tagTypeOf(tag: NbtTag): Int = when (tag) {
        is NbtTag.ByteTag -> TAG_BYTE
        is NbtTag.ShortTag -> TAG_SHORT
        is NbtTag.IntTag -> TAG_INT
        is NbtTag.LongTag -> TAG_LONG
        is NbtTag.FloatTag -> TAG_FLOAT
        is NbtTag.DoubleTag -> TAG_DOUBLE
        is NbtTag.ByteArrayTag -> TAG_BYTE_ARRAY
        is NbtTag.StringTag -> TAG_STRING
        is NbtTag.ListTag -> TAG_LIST
        is NbtTag.CompoundTag -> TAG_COMPOUND
        is NbtTag.IntArrayTag -> TAG_INT_ARRAY
        is NbtTag.LongArrayTag -> TAG_LONG_ARRAY
    }
}
