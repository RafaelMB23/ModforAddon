package com.example

import com.example.domain.model.ConversionConfig
import com.example.domain.model.ImportedFileInfo
import com.example.engine.analyzer.ModAnalyzerEngine
import com.example.engine.converter.BedrockIdentifierUtils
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
}
