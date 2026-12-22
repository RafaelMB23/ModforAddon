package com.example

import com.example.domain.model.ConversionConfig
import com.example.domain.model.ImportedFileInfo
import com.example.engine.analyzer.ModAnalyzerEngine
import com.example.engine.converter.AddonPackager
import com.example.engine.converter.BedrockIdentifierUtils
import com.example.engine.converter.BehaviorPackOutput
import com.example.engine.converter.CemEntityConverter
import com.example.engine.converter.ConversionPipelineEngine
import kotlinx.coroutines.test.runTest
import org.json.JSONObject
import org.junit.Assert.assertEquals
import org.junit.Assert.assertNotNull
import org.junit.Assert.assertNull
import org.junit.Assert.assertTrue
import org.junit.Rule
import org.junit.Test
import org.junit.rules.TemporaryFolder
import org.junit.runner.RunWith
import org.robolectric.RobolectricTestRunner
import org.robolectric.annotation.Config
import java.io.File
import java.io.FileOutputStream
import java.util.zip.ZipEntry
import java.util.zip.ZipFile
import java.util.zip.ZipOutputStream

@RunWith(RobolectricTestRunner::class)
@Config(sdk = [36])
class CemEntityConverterTest {

    @get:Rule
    val tempFolder = TemporaryFolder()

    private val creeperJem = """
        {
          "texture": "textures/entity/creeper/creeper.png",
          "textureSize": [64, 32],
          "shadowSize": 0.5,
          "models": [
            {
              "part": "head",
              "id": "head",
              "invertAxis": "xy",
              "translate": [0, 6, 0],
              "boxes": [
                {"textureOffset": [0, 0], "coordinates": [-4, -8, -4, 8, 8, 8]}
              ],
              "animations": [
                {"head.rx": "torad(head_pitch)", "head.ry": "torad(head_yaw)"}
              ]
            },
            {
              "part": "body",
              "id": "body",
              "invertAxis": "xy",
              "translate": [0, 6, 0],
              "boxes": [
                {"textureOffset": [16, 16], "coordinates": [-4, 0, -2, 8, 12, 4], "sizeAdd": 0.0}
              ],
              "submodels": [
                {
                  "part": "leg1",
                  "id": "leg1",
                  "invertAxis": "xy",
                  "translate": [2, 12, 4],
                  "boxes": [
                    {"textureOffset": [0, 16], "coordinates": [-2, 0, -2, 4, 6, 4]}
                  ]
                }
              ],
              "animations": [
                {
                  "body.rx": "sin(limb_swing * 0.6662) * 0.1 * limb_speed",
                  "leg1.rx": "if(is_on_ground, sin(limb_swing * 0.6662) * 1.4 * limb_speed, torad(20))",
                  "var.bob": "clamp(sin(age * 0.5), -1, 1)",
                  "body.ty": "var.bob * 0.5"
                }
              ]
            }
          ]
        }
    """.trimIndent()

    @Test
    fun `cem creeper converts to bedrock geometry animation and client entity`() {
        val result = CemEntityConverter.convert("creeper", creeperJem)
        assertNotNull(result)
        result!!
        assertEquals("minecraft:creeper", result.bedrockIdentifier)
        assertEquals("textures/entity/creeper/creeper", result.texturePath)
        assertTrue(result.boneCount >= 3)
        assertTrue(result.animatedBoneCount >= 2)

        val geo = JSONObject(result.files.getValue("models/entity/creeper.geo.json"))
        val geometry = geo.getJSONArray("minecraft:geometry").getJSONObject(0)
        assertEquals("geometry.creeper.cem", geometry.getJSONObject("description").getString("identifier"))
        assertEquals(64, geometry.getJSONObject("description").getInt("texture_width"))
        val bones = geometry.getJSONArray("bones")
        val head = (0 until bones.length()).map { bones.getJSONObject(it) }
            .first { it.getString("name") == "head" }
        val headCube = head.getJSONArray("cubes").getJSONObject(0)
        // Head box [-4,-8,-4,8,8,8] at translate y=6 -> Bedrock origin y=18, top 26.
        assertEquals(18.0, headCube.getJSONArray("origin").getDouble(1), 0.01)
        assertEquals(8.0, headCube.getJSONArray("size").getDouble(1), 0.01)

        val anim = JSONObject(result.files.getValue("animations/creeper.animation.json"))
            .getJSONObject("animations").getJSONObject("animation.creeper.cem")
        val animBones = anim.getJSONObject("bones")
        val legRotation = animBones.getJSONObject("leg1").getJSONArray("rotation").getString(0)
        assertTrue(legRotation, "math.sin" in legRotation)
        assertTrue(legRotation, "query.walk_distance" in legRotation)
        assertTrue(legRotation, "query.is_on_ground" in legRotation)
        assertTrue(legRotation, "57.295" in legRotation) // radians -> degrees
        val headRotation = animBones.getJSONObject("head").getJSONArray("rotation").getString(0)
        assertTrue(headRotation, "query.head_x_rotation" in headRotation)

        val client = JSONObject(result.files.getValue("entity/creeper.entity.json"))
            .getJSONObject("minecraft:client_entity").getJSONObject("description")
        assertEquals("minecraft:creeper", client.getString("identifier"))
        assertEquals("geometry.creeper.cem", client.getJSONObject("geometry").getString("default"))
        assertEquals(
            "textures/entity/creeper/creeper",
            client.getJSONObject("textures").getString("default")
        )
        // Vanilla entities must not override the spawn egg colours.
        assertTrue("spawn_egg must be absent for vanilla entities", !client.has("spawn_egg"))
        val preAnimation = client.getJSONObject("scripts").getJSONArray("pre_animation")
        assertTrue(preAnimation.toString(), "variable.cem_bob" in preAnimation.toString())
        assertTrue(result.files.containsKey("animation_controllers/creeper.animation_controllers.json"))
    }

    @Test
    fun `expression conversion covers emf functions and warns on unknowns`() {
        val warnings = mutableSetOf<String>()
        val molang = CemEntityConverter.convertExpression(
            "clamp(sin(limb_swing) * limb_speed, -1, 1) + lerp(0.5, 0, 10)",
            warnings,
        )
        assertTrue(molang, "math.clamp" in molang)
        assertTrue(molang, "math.sin" in molang)
        assertTrue(molang, "query.modified_move_speed" in molang)
        assertTrue(molang, "math.lerp(0, 10, 0.5)" in molang)

        val unknown = CemEntityConverter.convertExpression("some_unknown_var + 1", warnings)
        assertTrue(unknown, unknown.startsWith("(0.0"))
        assertTrue(warnings.any { "some_unknown_var" in it })
    }

    @Test
    fun `unmapped entity and vanilla texture destinations`() {
        assertNull(CemEntityConverter.convert("not_a_real_mob", creeperJem))
        assertEquals(
            "textures/entity/creeper/creeper.png",
            CemEntityConverter.vanillaEntityTextureDestination("creeper.png")
        )
        assertEquals(
            "textures/entity/cat/cat_black.png",
            CemEntityConverter.vanillaEntityTextureDestination("cat_black.png")
        )
        assertNull(CemEntityConverter.vanillaEntityTextureDestination("totally_custom.png"))
    }

    @Test
    fun `variant texture is chosen and missing texture falls back to vanilla path`() {
        val copied = listOf(
            "textures/entity/cat/cat_black.png",
            "textures/entity/cat/cat_tabby.png",
            "textures/entity/cat/cat_tabby_baby.png",
            "textures/entity/horse/horse_skeleton.png",
            "textures/entity/horse/horse_white.png",
        )
        assertEquals(
            "textures/entity/cat/cat_tabby.png",
            CemEntityConverter.chooseCopiedEntityTexture("cat", copied)
        )
        assertEquals(
            "textures/entity/horse/horse_white.png",
            CemEntityConverter.chooseCopiedEntityTexture("horse", copied)
        )
        // horse_skeleton belongs to horse, never to skeleton.
        assertNull(CemEntityConverter.chooseCopiedEntityTexture("skeleton", copied))
        // No texture in pack -> reference the real vanilla Bedrock path.
        val bogged = CemEntityConverter.convert("bogged", creeperJem)!!
        assertEquals("textures/entity/skeleton/bogged", bogged.texturePath)
        val cat = CemEntityConverter.convert(
            "cat", creeperJem,
            texturePathOverride = "textures/entity/cat/cat_tabby",
        )!!
        assertEquals("textures/entity/cat/cat_tabby", cat.texturePath)
    }

    @Test
    fun `submodel animations are collected with flipped rotation sign`() {
        // Fresh Animations style: root flip + offset live in submodel
        // animations. Missing them left wandering trader upside down and
        // turtle floating.
        val traderJem = """
            {
              "textureSize": [64, 64],
              "models": [
                {
                  "part": "head", "id": "head", "translate": [0, 0, 0],
                  "boxes": [{"textureOffset": [0, 0], "coordinates": [-4, -10, -4, 8, 10, 8]}],
                  "submodels": [
                    {
                      "part": "root", "id": "root", "translate": [0, 24, 0],
                      "boxes": [{"textureOffset": [16, 20], "coordinates": [-4, 0, -3, 8, 12, 6]}],
                      "animations": [
                        {"root.rx": "3.14159265", "root.ty": "-12"}
                      ]
                    }
                  ]
                }
              ]
            }
        """.trimIndent()
        val result = CemEntityConverter.convert("wandering_trader", traderJem)!!
        val anim = JSONObject(result.files.getValue("animations/wandering_trader.animation.json"))
            .getJSONObject("animations").getJSONObject("animation.wandering_trader.cem")
        val root = anim.getJSONObject("bones").getJSONObject("root")
        val rotX = root.getJSONArray("rotation").getString(0)
        assertTrue(rotX, rotX.startsWith("-("))
        assertTrue(rotX, "57.295" in rotX)
        // ty=-12 in Java Y-down space becomes +12 in Bedrock position Y.
        val posY = root.getJSONArray("position").getString(1)
        assertTrue(posY, posY.startsWith("-("))

        val turtle = CemEntityConverter.convert("turtle", traderJem)!!
        val turtleAnim = JSONObject(turtle.files.getValue("animations/turtle.animation.json"))
            .getJSONObject("animations").getJSONObject("animation.turtle.cem")
        assertTrue(turtleAnim.getJSONObject("bones").has("root"))
    }

    @Test
    fun `final validation flags broken texture and spawn egg`() {
        val result = CemEntityConverter.convert("creeper", creeperJem)!!
        val entityJson = result.files.getValue("entity/creeper.entity.json")
        val ok = CemEntityConverter.validateClientEntityReferences(
            entityJsonText = entityJson,
            generatedFiles = listOf("textures/entity/creeper/creeper.png"),
            generatedGeometryIds = setOf("geometry.creeper.cem"),
            generatedAnimationIds = setOf("animation.creeper.cem"),
            generatedControllerIds = setOf("controller.animation.creeper.cem"),
            generatedRenderControllerIds = setOf("controller.render.creeper.cem"),
        )
        assertTrue(ok.toString(), ok.isEmpty())

        val brokenJson = JSONObject(entityJson)
        brokenJson.getJSONObject("minecraft:client_entity")
            .getJSONObject("description")
            .getJSONObject("textures")
            .put("default", "textures/entity/creeper/nao_existe")
        val broken = brokenJson.toString()
        val warnings = CemEntityConverter.validateClientEntityReferences(
            entityJsonText = broken,
            generatedFiles = emptyList(),
            generatedGeometryIds = emptySet(),
            generatedAnimationIds = emptySet(),
            generatedControllerIds = emptySet(),
            generatedRenderControllerIds = emptySet(),
        )
        assertTrue(warnings.toString(), warnings.any { "textura" in it })
        assertTrue(warnings.toString(), warnings.any { "geometry" in it })
    }

    @Test
    fun `fresh animations style pack converts end to end with animations in mcaddon`() = runTest {
        val packZip = tempFolder.newFile("freshanimations.zip")
        val pngBytes = BedrockIdentifierUtils.generateFallbackPackIconPng()
        ZipOutputStream(FileOutputStream(packZip)).use { zos ->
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
                "pack.mcmeta",
                """{"pack":{"pack_format":34,"description":"Fresh Animations test"}}"""
            )
            putText("assets/minecraft/optifine/cem/creeper.jem", creeperJem)
            putBytes("assets/minecraft/textures/entity/creeper/creeper.png", pngBytes)
        }

        val workspaceRoot = tempFolder.newFolder("workspaces")
        val addonsOut = tempFolder.newFolder("addons")
        val imported = ImportedFileInfo(
            id = "cem001",
            displayName = packZip.name,
            localPath = packZip.absolutePath,
            sizeBytes = packZip.length(),
            sha256Short = "0123456789ab",
            isZipArchive = true,
        )
        val report = ModAnalyzerEngine().analyze(imported, workspaceRoot) { }
        assertEquals(1, report.assetCatalog.cemModels.size)
        assertTrue(report.features.any { it.id == "assets_cem_animations" })

        val result = ConversionPipelineEngine().convert(
            report = report,
            config = ConversionConfig(useAiReconstruction = false, enableScriptApi = true),
            workspacesRootDir = workspaceRoot,
            addonsOutputDir = addonsOut,
        ) { }

        val rp = File(result.resourcePackDirPath)
        assertTrue(File(rp, "models/entity/creeper.geo.json").exists())
        assertTrue(File(rp, "animations/creeper.animation.json").exists())
        assertTrue(File(rp, "entity/creeper.entity.json").exists())
        assertTrue(File(rp, "textures/entity/creeper/creeper.png").exists())
        ZipFile(result.mcaddonPath).use { zf ->
            val names = zf.entries().toList().map { it.name }
            assertTrue(names.any { it.endsWith("animations/creeper.animation.json") })
            assertTrue(names.any { it.endsWith("entity/creeper.entity.json") })
            assertTrue(names.any { it.endsWith("textures/entity/creeper/creeper.png") })
        }
    }

    @Test
    fun `classification separates entities babies variants and non applicable`() {
        fun kind(name: String) = CemEntityConverter.classifyCemModel(name).kind
        assertEquals(CemEntityConverter.CemModelKind.ENTITY, kind("creeper"))
        // Entities that used to be skipped for lack of mapping.
        assertEquals(CemEntityConverter.CemModelKind.ENTITY, kind("trader_llama"))
        assertEquals(CemEntityConverter.CemModelKind.ENTITY, kind("skeleton_horse"))
        assertEquals(CemEntityConverter.CemModelKind.ENTITY, kind("tropical_fish"))
        assertEquals(CemEntityConverter.CemModelKind.ENTITY, kind("illusioner"))
        assertEquals(CemEntityConverter.CemModelKind.ENTITY, kind("copper_golem"))
        assertEquals(CemEntityConverter.CemModelKind.BABY_VARIANT, kind("cow_baby"))
        assertEquals("cow", CemEntityConverter.classifyCemModel("cow_baby").baseEntity)
        assertEquals(CemEntityConverter.CemModelKind.VARIANT, kind("creeper_charge"))
        assertEquals(CemEntityConverter.CemModelKind.VARIANT, kind("wolf_collar"))
        assertEquals(CemEntityConverter.CemModelKind.VARIANT, kind("creeper2"))
        assertEquals(CemEntityConverter.CemModelKind.NOT_APPLICABLE, kind("player"))
        assertEquals(CemEntityConverter.CemModelKind.NOT_APPLICABLE, kind("iron_armor"))
        assertEquals(CemEntityConverter.CemModelKind.NOT_APPLICABLE, kind("elytra"))
        assertEquals(CemEntityConverter.CemModelKind.NOT_APPLICABLE, kind("arrow"))
        assertEquals(CemEntityConverter.CemModelKind.UNKNOWN, kind("not_a_real_mob"))
    }

    @Test
    fun `coverage counts convertible models honestly`() {
        val coverage = CemEntityConverter.coverageOf(
            listOf(
                "creeper", "cow", "cow_baby", "pig_baby", "trader_llama",
                "creeper_charge", "player", "iron_armor", "not_a_real_mob",
            )
        )
        assertEquals(9, coverage.total)
        assertEquals(3, coverage.entities.size)
        assertEquals(2, coverage.babyVariants.size)
        assertEquals(5, coverage.convertible)
        assertEquals(1, coverage.variants.size)
        assertEquals(2, coverage.notApplicable.size)
        assertEquals(1, coverage.unknown.size)
        assertTrue(coverage.summaryText().startsWith("5 de 9 modelos convertíveis"))
    }

    @Test
    fun `baby variant merges into adult client entity with is_baby condition`() {
        val adult = CemEntityConverter.convert("cow", creeperJem)!!
        val baby = CemEntityConverter.convert(
            "cow", creeperJem, variant = "baby",
            texturePathOverride = "textures/entity/cow/cow_temperate_baby",
        )!!
        assertTrue(baby.files.containsKey("models/entity/cow_baby.geo.json"))
        assertTrue(baby.files.containsKey("animations/cow_baby.animation.json"))

        val merged = JSONObject(
            CemEntityConverter.mergeVariantClientEntity(
                adult.files.getValue("entity/cow.entity.json"),
                baby.files.getValue("entity/cow.entity.json"),
            )
        ).getJSONObject("minecraft:client_entity").getJSONObject("description")

        assertEquals("minecraft:cow", merged.getString("identifier"))
        assertEquals("geometry.cow.cem", merged.getJSONObject("geometry").getString("default"))
        assertEquals("geometry.cow_baby.cem", merged.getJSONObject("geometry").getString("baby"))
        assertEquals(
            "textures/entity/cow/cow_temperate_baby",
            merged.getJSONObject("textures").getString("baby"),
        )
        assertTrue(merged.getJSONObject("animations").has("cem_baby"))
        val animate = merged.getJSONObject("scripts").getJSONArray("animate").toString()
        assertTrue("cem_controller" in animate && "cem_baby_controller" in animate)
        val rcs = merged.getJSONArray("render_controllers").toString()
        assertTrue("!query.is_baby" in rcs && "query.is_baby" in rcs)
        assertTrue(!merged.has("spawn_egg"))

        // Merged entity still passes the final reference audit.
        val allFiles = adult.files + baby.files
        val warnings = CemEntityConverter.validateClientEntityReferences(
            entityJsonText = JSONObject().put("minecraft:client_entity",
                JSONObject().put("description", merged)).toString(),
            generatedFiles = allFiles.keys +
                listOf("textures/entity/cow/cow_temperate.png", "textures/entity/cow/cow_temperate_baby.png"),
            generatedGeometryIds = setOf("geometry.cow.cem", "geometry.cow_baby.cem"),
            generatedAnimationIds = setOf("animation.cow.cem", "animation.cow_baby.cem"),
            generatedControllerIds = setOf(
                "controller.animation.cow.cem", "controller.animation.cow_baby.cem",
            ),
            generatedRenderControllerIds = setOf(
                "controller.render.cow.cem", "controller.render.cow_baby.cem",
            ),
        )
        assertTrue(warnings.toString(), warnings.isEmpty())
    }

    @Test
    fun `baby texture is preferred for baby geometry`() {
        val copied = listOf(
            "textures/entity/cow/cow_temperate.png",
            "textures/entity/cow/cow_temperate_baby.png",
        )
        assertEquals(
            "textures/entity/cow/cow_temperate.png",
            CemEntityConverter.chooseCopiedEntityTexture("cow", copied),
        )
        assertEquals(
            "textures/entity/cow/cow_temperate_baby.png",
            CemEntityConverter.chooseCopiedEntityTexture("cow", copied, baby = true),
        )
    }

    @Test
    fun `empty behavior pack is not packaged rp only`() {
        val bp = tempFolder.newFolder("bp").apply {
            File(this, "manifest.json").writeText("{}")
            File(this, "pack_icon.png").writeBytes(byteArrayOf(1))
        }
        val rp = tempFolder.newFolder("rp").apply {
            File(this, "manifest.json").writeText("{}")
            File(this, "entity").mkdirs()
            File(this, "entity/creeper.entity.json").writeText("{}")
        }
        val out = tempFolder.newFolder("out")

        val rpOnly = AddonPackager.packageAddon(
            "freshanimations", bp, rp, out, includeBehaviorPack = false,
        )
        assertTrue(!rpOnly.includesBehaviorPack)
        assertNull(rpOnly.mcpackBpFile)
        ZipFile(rpOnly.mcaddonFile).use { zf ->
            val names = zf.entries().toList().map { it.name }
            assertTrue(names.toString(), names.none { "_BP/" in it })
            assertTrue(names.any { it.endsWith("_RP/entity/creeper.entity.json") })
        }

        val both = AddonPackager.packageAddon(
            "withbp", bp, rp, out, includeBehaviorPack = true,
        )
        assertTrue(both.includesBehaviorPack)
        assertNotNull(both.mcpackBpFile)
        ZipFile(both.mcaddonFile).use { zf ->
            val names = zf.entries().toList().map { it.name }
            assertTrue(names.any { "_BP/manifest.json" in it })
            assertTrue(names.any { "_RP/manifest.json" in it })
        }
    }

    @Test
    fun `behavior pack content detection`() {
        fun output(items: Int = 0, scripts: Boolean = false) = BehaviorPackOutput(
            bpDir = tempFolder.newFolder(),
            headerUuid = "x",
            generatedFiles = listOf("manifest.json", "pack_icon.png"),
            convertedItemsCount = items,
            convertedBlocksCount = 0,
            convertedRecipesCount = 0,
            convertedLootCount = 0,
            convertedEntitiesCount = 0,
            scriptGenerated = scripts,
        )
        assertTrue(!output().hasContent)
        assertTrue(output(items = 1).hasContent)
        assertTrue(output(scripts = true).hasContent)
    }
}
