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

    @Test
    fun `blockstate variants, parented models, geckolib, armor attachables, nbt structure, and extended recipes convert cleanly`() = runTest {
        val modJar = tempFolder.newFile("ultratech-neoforge-1.21.jar")
        val pngBytes = BedrockIdentifierUtils.generateFallbackPackIconPng()
        val geckoEntityClass = buildSyntheticClassBytes(
            thisClass = "com/ultratech/entity/MechaGolemEntity",
            superClass = "software/bernie/geckolib/animatable/GeoEntity",
            stringLiteral = "mecha_golem",
            methodName = "registerControllers",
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
                "META-INF/neoforge.mods.toml",
                """
                modLoader="javafml"
                [[mods]]
                modId="ultratech"
                version="2.0.0"
                displayName="Ultra Tech"
                """.trimIndent()
            )
            // Textures
            putBytes("assets/ultratech/textures/block/crusher_front.png", pngBytes)
            putBytes("assets/ultratech/textures/block/crusher_side.png", pngBytes)
            putBytes("assets/ultratech/textures/block/crusher_top.png", pngBytes)
            putBytes("assets/ultratech/textures/item/ruby_helmet.png", pngBytes)
            putBytes("assets/ultratech/textures/item/ruby_leggings.png", pngBytes)
            putBytes("assets/ultratech/textures/models/armor/ruby_layer_1.png", pngBytes)
            putBytes("assets/ultratech/textures/models/armor/ruby_layer_2.png", pngBytes)
            putBytes("assets/ultratech/textures/entity/mecha_golem.png", pngBytes)

            // Parented orientable block model + blockstate rotations
            putText(
                "assets/ultratech/models/block/crusher.json",
                """
                {
                  "parent": "minecraft:block/orientable",
                  "textures": {
                    "top": "ultratech:block/crusher_top",
                    "front": "ultratech:block/crusher_front",
                    "side": "ultratech:block/crusher_side"
                  }
                }
                """.trimIndent()
            )
            putText(
                "assets/ultratech/blockstates/crusher.json",
                """
                {
                  "variants": {
                    "facing=north,lit=false": {"model": "ultratech:block/crusher"},
                    "facing=east,lit=true": {"model": "ultratech:block/crusher", "y": 90},
                    "facing=south,lit=false": {"model": "ultratech:block/crusher", "y": 180},
                    "facing=west,lit=false": {"model": "ultratech:block/crusher", "y": 270}
                  }
                }
                """.trimIndent()
            )

            // Armor item models
            putText("assets/ultratech/models/item/ruby_helmet.json", """{"parent":"minecraft:item/generated","textures":{"layer0":"ultratech:item/ruby_helmet"}}""")
            putText("assets/ultratech/models/item/ruby_leggings.json", """{"parent":"minecraft:item/generated","textures":{"layer0":"ultratech:item/ruby_leggings"}}""")

            // GeckoLib legacy 1.10.0 geo + animation
            putText(
                "assets/ultratech/geo/mecha_golem.geo.json",
                """
                {
                  "format_version": "1.10.0",
                  "geometry.mecha_golem": {
                    "texturewidth": 64,
                    "textureheight": 64,
                    "bones": [
                      {"name": "body", "pivot": [0, 12, 0], "cubes": [{"origin": [-4, 0, -2], "size": [8, 12, 4], "uv": [0, 0]}]}
                    ]
                  }
                }
                """.trimIndent()
            )
            putText(
                "assets/ultratech/animations/mecha_golem.animation.json",
                """
                {
                  "format_version": "1.8.0",
                  "animations": {
                    "idle": {"loop": true, "bones": {"body": {"rotation": {"0.0": {"vector": [0, 0, 0], "easing": "linear"}}}}},
                    "walk": {"loop": true, "bones": {"body": {"rotation": {"0.0": {"vector": [5, 0, 0], "easing": "easeInOutSine"}}}}}
                  }
                }
                """.trimIndent()
            )

            // Stonecutting, Smithing, and NeoForge Conditional Recipes
            putText(
                "data/ultratech/recipe/cut_crusher.json",
                """{"type":"minecraft:stonecutting","ingredient":{"item":"minecraft:iron_block"},"result":{"id":"ultratech:crusher","count":1}}"""
            )
            putText(
                "data/ultratech/recipe/upgrade_ruby.json",
                """{"type":"minecraft:smithing_transform","template":{"item":"minecraft:netherite_upgrade_smithing_template"},"base":{"item":"minecraft:diamond_helmet"},"addition":{"item":"minecraft:emerald"},"result":{"id":"ultratech:ruby_helmet"}}"""
            )
            // Complex loot table with alternatives & set_count range
            putText(
                "data/ultratech/loot_table/entities/mecha_golem_entity.json",
                """
                {
                  "pools": [
                    {
                      "rolls": {"min": 1, "max": 2},
                      "entries": [
                        {
                          "type": "minecraft:alternatives",
                          "children": [
                            {"type": "minecraft:item", "name": "minecraft:iron_ingot", "functions": [{"function": "minecraft:set_count", "count": {"min": 1, "max": 3}}]}
                          ]
                        }
                      ]
                    }
                  ]
                }
                """.trimIndent()
            )
            // .mcfunction + gzipped Java .nbt structure
            putText("data/ultratech/function/setup.mcfunction", "give @s minecraft:short_grass 1\nsay hello")
            putBytes("data/ultratech/structure/shrine.nbt", buildSyntheticJavaStructureNbt())
            putBytes("com/ultratech/entity/MechaGolemEntity.class", geckoEntityClass)
        }

        val workspaceRoot = tempFolder.newFolder("workspaces2")
        val addonsOut = tempFolder.newFolder("addons2")
        val imported = ImportedFileInfo(
            id = "test_ultra",
            displayName = modJar.name,
            localPath = modJar.absolutePath,
            sizeBytes = modJar.length(),
            sha256Short = "fedcba654321",
            isZipArchive = false,
        )

        val report = ModAnalyzerEngine().analyze(imported, workspaceRoot) { }
        assertEquals(ModLoader.NEOFORGE, report.loader)
        assertEquals(1, report.assetCatalog.geoModels.size)
        assertEquals(1, report.assetCatalog.structures.size)
        assertEquals(1, report.assetCatalog.functions.size)

        val result = ConversionPipelineEngine().convert(
            report = report,
            config = ConversionConfig(useAiReconstruction = false, enableScriptApi = true),
            workspacesRootDir = workspaceRoot,
            addonsOutputDir = addonsOut,
        ) { }

        assertTrue("Validation errors: ${result.validationReport.issues}", result.validationReport.isValid)

        val bp = File(result.behaviorPackDirPath)
        val rp = File(result.resourcePackDirPath)

        // Check blockstate traits + permutations + per-face material instances
        val crusherBlock = JSONObject(File(bp, "blocks/crusher.json").readText()).getJSONObject("minecraft:block")
        assertTrue(crusherBlock.getJSONObject("description").getJSONObject("traits").has("minecraft:placement_direction"))
        assertTrue(crusherBlock.getJSONArray("permutations").length() >= 3)
        val mats = crusherBlock.getJSONObject("components").getJSONObject("minecraft:material_instances")
        assertEquals("ultratech_crusher_front", mats.getJSONObject("north").getString("texture"))
        assertEquals("ultratech_crusher_top", mats.getJSONObject("up").getString("texture"))

        // Check armor attachables pairing layer_1 and layer_2
        val helmAtt = JSONObject(File(rp, "attachables/ruby_helmet.json").readText())
            .getJSONObject("minecraft:attachable").getJSONObject("description")
        assertEquals("textures/models/armor/ruby_layer_1", helmAtt.getJSONObject("textures").getString("default"))
        val legsAtt = JSONObject(File(rp, "attachables/ruby_leggings.json").readText())
            .getJSONObject("minecraft:attachable").getJSONObject("description")
        assertEquals("textures/models/armor/ruby_layer_2", legsAtt.getJSONObject("textures").getString("default"))

        // Check GeckoLib normalized geometry + animation + controller
        val geckoGeo = JSONObject(File(rp, "models/entity/mecha_golem.geo.json").readText())
        assertEquals("1.12.0", geckoGeo.getString("format_version"))
        assertTrue(File(rp, "animation_controllers/mecha_golem.animation_controllers.json").exists())
        assertTrue(File(bp, "spawn_rules/mecha_golem_entity.json").exists())

        // Check recipes & recursive loot table & mcstructure & mcfunction
        assertTrue(File(bp, "recipes/cut_crusher.json").readText().contains("stonecutter"))
        assertTrue(File(bp, "recipes/upgrade_ruby.json").readText().contains("minecraft:recipe_smithing_transform"))
        assertTrue(File(bp, "loot_tables/entities/mecha_golem_entity.json").readText().contains("minecraft:iron_ingot"))
        val mcstructFile = File(bp, "structures/ultratech/shrine.mcstructure")
        assertTrue(mcstructFile.exists() && mcstructFile.length() > 32)
        assertTrue(File(bp, "functions/setup.mcfunction").exists())
    }

    private fun buildSyntheticJavaStructureNbt(): ByteArray {
        val rawNbt = ByteArrayOutputStream()
        val dos = DataOutputStream(rawNbt)
        // Root TAG_Compound ""
        dos.writeByte(10); dos.writeUTF("")
        // size: TAG_List of 3 Ints [2, 1, 2]
        dos.writeByte(9); dos.writeUTF("size"); dos.writeByte(3); dos.writeInt(3)
        dos.writeInt(2); dos.writeInt(1); dos.writeInt(2)
        // palette: TAG_List of 1 Compound { Name: "minecraft:oak_stairs", Properties: { facing: "east" } }
        dos.writeByte(9); dos.writeUTF("palette"); dos.writeByte(10); dos.writeInt(1)
        dos.writeByte(8); dos.writeUTF("Name"); dos.writeUTF("minecraft:oak_stairs")
        dos.writeByte(10); dos.writeUTF("Properties")
        dos.writeByte(8); dos.writeUTF("facing"); dos.writeUTF("east")
        dos.writeByte(0) // end Properties
        dos.writeByte(0) // end palette entry
        // blocks: TAG_List of 1 Compound { pos: [0, 0, 1], state: 0 }
        dos.writeByte(9); dos.writeUTF("blocks"); dos.writeByte(10); dos.writeInt(1)
        dos.writeByte(9); dos.writeUTF("pos"); dos.writeByte(3); dos.writeInt(3)
        dos.writeInt(0); dos.writeInt(0); dos.writeInt(1)
        dos.writeByte(3); dos.writeUTF("state"); dos.writeInt(0)
        dos.writeByte(0) // end block entry
        dos.writeByte(0) // end root
        dos.flush()

        val gzOut = ByteArrayOutputStream()
        java.util.zip.GZIPOutputStream(gzOut).use { it.write(rawNbt.toByteArray()) }
        return gzOut.toByteArray()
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
