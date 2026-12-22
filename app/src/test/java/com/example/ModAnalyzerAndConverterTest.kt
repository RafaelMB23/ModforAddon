package com.example

import com.example.domain.model.ConversionConfig
import com.example.domain.model.ModLoader
import com.example.engine.analyzer.JavaClassBytecodeParser
import com.example.engine.analyzer.ModAnalyzerEngine
import com.example.engine.analyzer.SafeZipExtractor
import com.example.engine.converter.BedrockIdentifierUtils
import com.example.engine.converter.ConversionPipelineEngine
import com.example.engine.converter.ModelGeometryConverter
import com.example.domain.model.ImportedFileInfo
import kotlinx.coroutines.test.runTest
import org.json.JSONObject
import org.junit.Assert.assertEquals
import org.junit.Assert.assertNotNull
import org.junit.Assert.assertTrue
import org.junit.Rule
import org.junit.Test
import org.junit.rules.TemporaryFolder
import org.junit.runner.RunWith
import org.robolectric.RobolectricTestRunner
import org.robolectric.annotation.Config
import java.io.ByteArrayOutputStream
import java.io.DataOutputStream
import java.io.File
import java.io.FileOutputStream
import java.util.zip.ZipEntry
import java.util.zip.ZipFile
import java.util.zip.ZipOutputStream

@RunWith(RobolectricTestRunner::class)
@Config(sdk = [36])
class ModAnalyzerAndConverterTest {

    @get:Rule
    val tempFolder = TemporaryFolder()

    @Test
    fun `bytecode parser safely inspects synthetic JVM classfile with 2-slot long constant`() {
        val bytes = buildSyntheticClassBytes(
            thisClass = "com/emeraldcraft/item/EmeraldSwordItem",
            superClass = "net/minecraft/world/item/SwordItem",
            stringLiteral = "emerald_sword",
            methodName = "hurtEnemy",
        )
        val summary = JavaClassBytecodeParser.parseBytes(bytes)
        assertNotNull(summary)
        assertEquals("com.emeraldcraft.item.EmeraldSwordItem", summary!!.className)
        assertEquals("net.minecraft.world.item.SwordItem", summary.superClassName)
        assertEquals("TOOL_WEAPON", summary.inferredRole)
        assertTrue(summary.referencedStrings.contains("emerald_sword"))
        assertTrue(summary.methods.any { it.startsWith("hurtEnemy") })
    }

    @Test
    fun `safe zip extractor blocks zip slip traversal`() = runTest {
        val maliciousZip = tempFolder.newFile("evil.jar")
        ZipOutputStream(FileOutputStream(maliciousZip)).use { zos ->
            zos.putNextEntry(ZipEntry("../../evil.txt"))
            zos.write("bad".toByteArray())
            zos.closeEntry()
        }

        val dest = tempFolder.newFolder("out")
        val result = runCatching {
            SafeZipExtractor.extractArchive(maliciousZip, dest)
        }
        assertTrue(result.isFailure)
    }

    @Test
    fun `full forge mod analysis and bedrock conversion produces valid mcaddon and mcpack`() = runTest {
        val modJar = tempFolder.newFile("emeraldcraft-1.0.0.jar")
        val pngBytes = BedrockIdentifierUtils.generateFallbackPackIconPng()
        val swordClass = buildSyntheticClassBytes(
            thisClass = "com/emeraldcraft/item/EmeraldSwordItem",
            superClass = "net/minecraft/world/item/SwordItem",
            stringLiteral = "emerald_sword",
            methodName = "hurtEnemy",
        )
        val mixinClass = buildSyntheticClassBytes(
            thisClass = "com/emeraldcraft/mixin/PlayerMixin",
            superClass = "java/lang/Object",
            stringLiteral = "org/spongepowered/asm/mixin/Mixin",
            methodName = "injectTick",
        )

        ZipOutputStream(FileOutputStream(modJar)).use { zos ->
            fun putText(path: String, text: String) {
                zos.putNextEntry(ZipEntry(path))
                zos.write(text.toByteArray(Charsets.UTF_8))
                zos.closeEntry()
            }
            fun putBytes(path: String, data: ByteArray) {
                zos.putNextEntry(ZipEntry(path))
                zos.write(data)
                zos.closeEntry()
            }

            putText(
                "META-INF/mods.toml",
                """
                modLoader="javafml"
                loaderVersion="[47,)"
                [[mods]]
                modId="emeraldcraft"
                version="1.2.0"
                displayName="Emerald Craft"
                authors="Dev"
                description='''Adds emerald weapons and glowing crystal blocks.'''
                [[dependencies.emeraldcraft]]
                modId="minecraft"
                mandatory=true
                versionRange="[1.20.1,1.21)"
                """.trimIndent()
            )
            putBytes("assets/emeraldcraft/textures/item/emerald_sword.png", pngBytes)
            putBytes("assets/emeraldcraft/textures/block/glow_crystal.png", pngBytes)
            putText(
                "assets/emeraldcraft/textures/block/glow_crystal.png.mcmeta",
                """{"animation":{"frametime":4}}"""
            )
            putText(
                "assets/emeraldcraft/models/item/emerald_sword.json",
                """{"parent":"minecraft:item/handheld","textures":{"layer0":"emeraldcraft:item/emerald_sword"}}"""
            )
            putText(
                "assets/emeraldcraft/models/block/glow_crystal.json",
                """
                {
                  "elements": [
                    {
                      "from": [2, 0, 2],
                      "to": [14, 14, 14],
                      "rotation": {"origin": [8, 8, 8], "axis": "y", "angle": 45},
                      "faces": {"north": {"uv": [0,0,16,16], "texture": "#all"}}
                    }
                  ]
                }
                """.trimIndent()
            )
            putText(
                "assets/emeraldcraft/lang/en_us.json",
                """{"item.emeraldcraft.emerald_sword":"Emerald Sword","block.emeraldcraft.glow_crystal":"Glow Crystal"}"""
            )
            putText(
                "data/emeraldcraft/recipes/emerald_sword.json",
                """
                {
                  "type": "minecraft:crafting_shaped",
                  "pattern": ["E", "E", "S"],
                  "key": {
                    "E": {"item": "minecraft:emerald"},
                    "S": {"tag": "forge:rods/wooden"}
                  },
                  "result": {"item": "emeraldcraft:emerald_sword", "count": 1}
                }
                """.trimIndent()
            )
            putText(
                "data/emeraldcraft/loot_tables/blocks/glow_crystal.json",
                """
                {
                  "pools": [
                    {"rolls": 1, "entries": [{"type": "minecraft:item", "name": "emeraldcraft:glow_crystal"}]}
                  ]
                }
                """.trimIndent()
            )
            putBytes("com/emeraldcraft/item/EmeraldSwordItem.class", swordClass)
            putBytes("com/emeraldcraft/mixin/PlayerMixin.class", mixinClass)
        }

        val workspaceRoot = tempFolder.newFolder("workspaces")
        val addonsOut = tempFolder.newFolder("addons")

        val imported = ImportedFileInfo(
            id = "test001",
            displayName = modJar.name,
            localPath = modJar.absolutePath,
            sizeBytes = modJar.length(),
            sha256Short = "abcdef123456",
            isZipArchive = false,
        )

        val stagesSeen = mutableSetOf<Int>()
        val report = ModAnalyzerEngine().analyze(imported, workspaceRoot) { progress ->
            stagesSeen.add(progress.stage.stepIndex)
        }

        assertEquals(ModLoader.FORGE, report.loader)
        assertEquals("emeraldcraft", report.modId)
        assertEquals("Emerald Craft", report.modName)
        assertEquals(6, stagesSeen.size)
        assertEquals(2, report.classCount)
        assertTrue(report.incompatibleFeatures.any { it.id == "core_mixins" })

        val result = ConversionPipelineEngine().convert(
            report = report,
            config = ConversionConfig(useAiReconstruction = false, enableScriptApi = true),
            workspacesRootDir = workspaceRoot,
            addonsOutputDir = addonsOut,
        ) { }

        assertTrue("Validation errors: ${result.validationReport.issues}", result.validationReport.isValid)
        assertTrue(File(result.mcaddonPath).exists())
        assertTrue(File(result.mcpackBpPath).exists())
        assertTrue(File(result.mcpackRpPath).exists())

        // Verify recipe tag translation & geometry conversion
        val recipeJson = JSONObject(File(result.behaviorPackDirPath, "recipes/emerald_sword.json").readText())
        val keyS = recipeJson.getJSONObject("minecraft:recipe_shaped").getJSONObject("key").getJSONObject("S")
        assertEquals("minecraft:stick", keyS.getString("item"))

        val geoFile = File(result.resourcePackDirPath, "models/blocks/glow_crystal.geo.json")
        assertTrue(geoFile.exists())
        val geoId = JSONObject(geoFile.readText())
            .getJSONArray("minecraft:geometry")
            .getJSONObject(0)
            .getJSONObject("description")
            .getString("identifier")
        assertEquals("geometry.emeraldcraft.glow_crystal", geoId)

        // Verify .mcaddon zip contains both BP and RP manifests
        ZipFile(result.mcaddonPath).use { zf ->
            val names = zf.entries().toList().map { it.name }
            assertTrue(names.any { it.endsWith("_BP/manifest.json") })
            assertTrue(names.any { it.endsWith("_RP/manifest.json") })
            assertTrue(names.any { it.endsWith("scripts/main.js") })
            assertTrue(names.any { it.endsWith("textures/flipbook_textures.json") })
        }
    }

    @Test
    fun `model geometry converter maps java 0_16 coords to bedrock centered space`() {
        val result = ModelGeometryConverter.convertJavaModelJson(
            modId = "mymod",
            modelName = "pillar",
            javaModelJsonText = """{"elements":[{"from":[4,0,4],"to":[12,16,12]}]}""",
        )
        assertNotNull(result)
        assertEquals("geometry.mymod.pillar", result!!.geometryIdentifier)
        val root = JSONObject(result.bedrockGeoJson)
        val cube = root.getJSONArray("minecraft:geometry")
            .getJSONObject(0)
            .getJSONArray("bones")
            .getJSONObject(0)
            .getJSONArray("cubes")
            .getJSONObject(0)
        val origin = cube.getJSONArray("origin")
        assertEquals(-4.0, origin.getDouble(0), 0.01)
        assertEquals(0.0, origin.getDouble(1), 0.01)
        assertEquals(-4.0, origin.getDouble(2), 0.01)
    }

    private fun buildSyntheticClassBytes(
        thisClass: String,
        superClass: String,
        stringLiteral: String,
        methodName: String,
    ): ByteArray {
        val baos = ByteArrayOutputStream()
        val dos = DataOutputStream(baos)
        dos.writeInt(0xCAFEBABE.toInt())
        dos.writeShort(0) // minor
        dos.writeShort(61) // major (Java 17)

        // Constant pool (count = 10; Long occupies slots 8 and 9)
        dos.writeShort(10)
        // #1 Utf8 thisClass
        dos.writeByte(1); dos.writeUTF(thisClass)
        // #2 Class -> #1
        dos.writeByte(7); dos.writeShort(1)
        // #3 Utf8 superClass
        dos.writeByte(1); dos.writeUTF(superClass)
        // #4 Class -> #3
        dos.writeByte(7); dos.writeShort(3)
        // #5 Utf8 stringLiteral
        dos.writeByte(1); dos.writeUTF(stringLiteral)
        // #6 String -> #5
        dos.writeByte(8); dos.writeShort(5)
        // #7 Utf8 methodName
        dos.writeByte(1); dos.writeUTF(methodName)
        // #8 Long (2 slots: #8 and #9)
        dos.writeByte(5); dos.writeLong(123456789L)

        dos.writeShort(0x0021) // access_flags (public super)
        dos.writeShort(2) // this_class -> #2
        dos.writeShort(4) // super_class -> #4
        dos.writeShort(0) // interfaces_count
        dos.writeShort(0) // fields_count
        dos.writeShort(1) // methods_count
        dos.writeShort(0x0001) // public
        dos.writeShort(7) // name_index -> #7
        dos.writeShort(5) // descriptor_index -> #5 (dummy utf8)
        dos.writeShort(0) // method attributes_count
        dos.writeShort(0) // class attributes_count
        dos.flush()
        return baos.toByteArray()
    }
}
