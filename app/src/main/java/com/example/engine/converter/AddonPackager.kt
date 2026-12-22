package com.example.engine.converter

import java.io.BufferedOutputStream
import java.io.File
import java.io.FileOutputStream
import java.util.zip.ZipEntry
import java.util.zip.ZipOutputStream

data class PackagedAddonFiles(
    val mcaddonFile: File,
    val mcpackBpFile: File,
    val mcpackRpFile: File,
    val totalSizeBytes: Long,
)

object AddonPackager {

    fun packageAddon(
        addonBaseName: String,
        bpDir: File,
        rpDir: File,
        outputDir: File,
    ): PackagedAddonFiles {
        outputDir.mkdirs()
        val safeName = addonBaseName.replace(Regex("[^A-Za-z0-9._-]"), "_").trim('_').ifBlank { "bedrock_addon" }

        val mcaddonFile = File(outputDir, "$safeName.mcaddon")
        val mcpackBpFile = File(outputDir, "${safeName}_BP.mcpack")
        val mcpackRpFile = File(outputDir, "${safeName}_RP.mcpack")

        // .mcaddon contains both Behavior Pack and Resource Pack folders at root
        zipMultipleFolders(
            targetZip = mcaddonFile,
            roots = listOf(
                bpDir to "${safeName}_BP",
                rpDir to "${safeName}_RP",
            )
        )

        // Individual .mcpack files have manifest.json at archive root
        zipFolderContentsAtRoot(bpDir, mcpackBpFile)
        zipFolderContentsAtRoot(rpDir, mcpackRpFile)

        return PackagedAddonFiles(
            mcaddonFile = mcaddonFile,
            mcpackBpFile = mcpackBpFile,
            mcpackRpFile = mcpackRpFile,
            totalSizeBytes = mcaddonFile.length(),
        )
    }

    private fun zipMultipleFolders(targetZip: File, roots: List<Pair<File, String>>) {
        ZipOutputStream(BufferedOutputStream(FileOutputStream(targetZip))).use { zos ->
            roots.forEach { (dir, folderName) ->
                if (!dir.exists()) return@forEach
                dir.walkTopDown().filter { it.isFile }.forEach { file ->
                    val rel = file.relativeTo(dir).path.replace('\\', '/')
                    val entryName = "$folderName/$rel"
                    zos.putNextEntry(ZipEntry(entryName))
                    file.inputStream().use { it.copyTo(zos) }
                    zos.closeEntry()
                }
            }
        }
    }

    private fun zipFolderContentsAtRoot(sourceDir: File, targetZip: File) {
        ZipOutputStream(BufferedOutputStream(FileOutputStream(targetZip))).use { zos ->
            if (!sourceDir.exists()) return@use
            sourceDir.walkTopDown().filter { it.isFile }.forEach { file ->
                val rel = file.relativeTo(sourceDir).path.replace('\\', '/')
                zos.putNextEntry(ZipEntry(rel))
                file.inputStream().use { it.copyTo(zos) }
                zos.closeEntry()
            }
        }
    }
}
