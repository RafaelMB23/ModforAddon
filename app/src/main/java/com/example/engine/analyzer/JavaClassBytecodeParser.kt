package com.example.engine.analyzer

import com.example.domain.model.JavaClassSummary
import java.io.ByteArrayInputStream
import java.io.DataInputStream
import java.io.File

/**
 * Pure-Kotlin static JVM .class bytecode parser (JVM Spec ClassFile format).
 * Reads constant pool, class hierarchy, fields, and methods strictly as inert binary data.
 * Never loads or executes external Java bytecode.
 */
object JavaClassBytecodeParser {
    private const val CLASS_MAGIC = 0xCAFEBABE.toInt()

    private sealed interface CpEntry {
        data class Utf8(val value: String) : CpEntry
        data class IntConst(val value: Int) : CpEntry
        data class FloatConst(val value: Float) : CpEntry
        data class ClassRef(val nameIndex: Int) : CpEntry
        data class StringRef(val stringIndex: Int) : CpEntry
        data class NameAndType(val nameIndex: Int, val descriptorIndex: Int) : CpEntry
        data class MemberRef(val classIndex: Int, val nameAndTypeIndex: Int) : CpEntry
        data object Other : CpEntry
    }

    fun parseClassFile(classFile: File): JavaClassSummary? {
        if (!classFile.exists() || !classFile.isFile || classFile.length() < 16) return null
        return runCatching {
            parseBytes(classFile.readBytes())
        }.getOrNull()
    }

    fun parseBytes(bytes: ByteArray): JavaClassSummary? {
        val dis = DataInputStream(ByteArrayInputStream(bytes))
        val magic = dis.readInt()
        if (magic != CLASS_MAGIC) return null

        dis.readUnsignedShort() // minor_version
        dis.readUnsignedShort() // major_version

        val cpCount = dis.readUnsignedShort()
        val cp = arrayOfNulls<CpEntry>(cpCount)
        var i = 1
        while (i < cpCount) {
            val tag = dis.readUnsignedByte()
            when (tag) {
                1 -> cp[i] = CpEntry.Utf8(dis.readUTF())
                3 -> cp[i] = CpEntry.IntConst(dis.readInt())
                4 -> cp[i] = CpEntry.FloatConst(dis.readFloat())
                5 -> { // CONSTANT_Long (occupies 2 slots)
                    dis.readLong()
                    cp[i] = CpEntry.Other
                    i++
                }
                6 -> { // CONSTANT_Double (occupies 2 slots)
                    dis.readDouble()
                    cp[i] = CpEntry.Other
                    i++
                }
                7 -> cp[i] = CpEntry.ClassRef(dis.readUnsignedShort())
                8 -> cp[i] = CpEntry.StringRef(dis.readUnsignedShort())
                9, 10, 11 -> cp[i] = CpEntry.MemberRef(dis.readUnsignedShort(), dis.readUnsignedShort())
                12 -> cp[i] = CpEntry.NameAndType(dis.readUnsignedShort(), dis.readUnsignedShort())
                15 -> {
                    dis.readUnsignedByte()
                    dis.readUnsignedShort()
                    cp[i] = CpEntry.Other
                }
                16 -> {
                    dis.readUnsignedShort()
                    cp[i] = CpEntry.Other
                }
                17, 18 -> {
                    dis.readUnsignedShort()
                    dis.readUnsignedShort()
                    cp[i] = CpEntry.Other
                }
                19, 20 -> {
                    dis.readUnsignedShort()
                    cp[i] = CpEntry.Other
                }
                else -> return null
            }
            i++
        }

        fun utf8(index: Int): String? = (cp.getOrNull(index) as? CpEntry.Utf8)?.value
        fun className(index: Int): String? {
            val ref = cp.getOrNull(index) as? CpEntry.ClassRef ?: return null
            return utf8(ref.nameIndex)?.replace('/', '.')
        }

        dis.readUnsignedShort() // access_flags
        val thisClass = className(dis.readUnsignedShort()) ?: return null
        val superClass = className(dis.readUnsignedShort()) ?: "java.lang.Object"

        val interfacesCount = dis.readUnsignedShort()
        val interfaces = buildList {
            repeat(interfacesCount) {
                className(dis.readUnsignedShort())?.let(::add)
            }
        }

        fun skipAttributes() {
            val attrCount = dis.readUnsignedShort()
            repeat(attrCount) {
                dis.readUnsignedShort() // attribute_name_index
                val len = dis.readInt()
                if (len > 0) {
                    var skipped = 0
                    while (skipped < len) {
                        val s = dis.skipBytes(len - skipped)
                        if (s <= 0) break
                        skipped += s
                    }
                }
            }
        }

        val fieldsCount = dis.readUnsignedShort()
        val fields = buildList {
            repeat(fieldsCount) {
                dis.readUnsignedShort() // access_flags
                val name = utf8(dis.readUnsignedShort()).orEmpty()
                val desc = utf8(dis.readUnsignedShort()).orEmpty()
                if (name.isNotBlank() && !name.startsWith("field_") && size < 40) {
                    add("$name:$desc")
                }
                skipAttributes()
            }
        }

        val methodsCount = dis.readUnsignedShort()
        val methods = buildList {
            repeat(methodsCount) {
                dis.readUnsignedShort() // access_flags
                val name = utf8(dis.readUnsignedShort()).orEmpty()
                val desc = utf8(dis.readUnsignedShort()).orEmpty()
                if (name.isNotBlank() && name != "<clinit>" && size < 50) {
                    add("$name$desc")
                }
                skipAttributes()
            }
        }

        val referencedStrings = cp.filterIsInstance<CpEntry.StringRef>()
            .mapNotNull { utf8(it.stringIndex) }
            .filter { it.length in 2..80 && !it.contains('\n') }
            .distinct()
            .take(50)

        val referencedTypes = cp.filterIsInstance<CpEntry.ClassRef>()
            .mapNotNull { utf8(it.nameIndex)?.replace('/', '.') }
            .filter { !it.startsWith("java.lang.") && it != thisClass }
            .distinct()
            .take(60)

        val numericHints = buildList {
            cp.filterIsInstance<CpEntry.IntConst>()
                .map { it.value }
                .filter { it in 2..10_000 }
                .distinct()
                .take(16)
                .forEach { add("int:$it") }
            cp.filterIsInstance<CpEntry.FloatConst>()
                .map { it.value }
                .filter { it.isFinite() && it > 0.0f && it <= 500.0f }
                .distinct()
                .take(12)
                .forEach { add("float:${"%.2f".format(it)}") }
        }

        val inferredRole = inferClassRole(
            className = thisClass,
            superClass = superClass,
            interfaces = interfaces,
            referencedTypes = referencedTypes,
            methods = methods,
        )

        return JavaClassSummary(
            className = thisClass,
            superClassName = superClass,
            interfaces = interfaces,
            referencedStrings = referencedStrings,
            referencedTypes = referencedTypes,
            methods = methods,
            fields = fields,
            inferredRole = inferredRole,
            numericHints = numericHints,
        )
    }

    private fun inferClassRole(
        className: String,
        superClass: String,
        interfaces: List<String>,
        referencedTypes: List<String>,
        methods: List<String>,
    ): String {
        val signature = (listOf(className, superClass) + interfaces + referencedTypes).joinToString(" ").lowercase()
        val superLower = superClass.lowercase()
        val methodText = methods.joinToString(" ").lowercase()

        return when {
            "spongepowered.asm.mixin" in signature || ".mixin." in signature -> "MIXIN"
            "abstractcontainermenu" in signature || "screen" in superLower || "handledscreen" in signature -> "GUI_MENU"
            ("entityrenderer" in signature || "blockentityrenderer" in signature || "bakedmodel" in signature) &&
                "geckolib" !in signature -> "RENDERER"
            "simplechannel" in signature || "custompacketpayload" in signature || "friendlybytebuf" in signature -> "NETWORK_PACKET"
            "cropblock" in signature || "stemblock" in signature || "bushblock" in signature -> "CROP_BLOCK"
            "armoritem" in signature || "armormaterial" in signature || "geoarmor" in signature -> "ARMOR"
            "sworditem" in signature || "pickaxeitem" in signature || "axeitem" in signature ||
                "shovelitem" in signature || "hoeitem" in signature || "bowitem" in signature ||
                "crossbowitem" in signature || "tridentitem" in signature || "tiereditem" in signature ||
                "toolitem" in signature -> "TOOL_WEAPON"
            "blockentity" in signature || "tileentity" in signature || "energy" in signature ||
                "geoblock" in signature -> "MACHINE_BLOCK_ENTITY"
            "mobeffect" in signature || "statuseffect" in signature -> "STATUS_EFFECT"
            "enchantment" in signature -> "ENCHANTMENT"
            "pathfindermob" in signature || "monster" in signature || "animal" in signature ||
                "livingentity" in signature || "geoentity" in signature || "projectile" in signature ||
                "throwableitemprojectile" in signature ||
                superClass.endsWith("Mob") || superClass.endsWith("Entity") -> "ENTITY_MOB"
            "block" in superLower || "blockbehaviour" in signature || "slabblock" in signature ||
                "stairblock" in signature || "fenceblock" in signature || "doorblock" in signature -> "BLOCK"
            "item" in superLower || "foodproperties" in signature || "geoitem" in signature ||
                "bucketitem" in signature -> "ITEM"
            "deferredregister" in signature || "modinitializer" in signature || "register" in methodText -> "MOD_REGISTRY"
            else -> "LOGIC_HELPER"
        }
    }
}
