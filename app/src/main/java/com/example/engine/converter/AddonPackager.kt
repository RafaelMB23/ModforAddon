package com.example.engine.converter

import java.io.BufferedOutputStream
import java.io.File
import java.io.FileOutputStream
import java.util.zip.ZipEntry
import java.util.zip.ZipOutputStream

data class PackagedAddonFiles(
    val mcaddonFile: File,
    /** Null when there is no behavior content: RP-only package. */
    val mcpackBpFile: File?,
    val mcpackRpFile: File,
    val totalSizeBytes: Long,
    val includesBehaviorPack: Boolean = true,
)

object AddonPackager {

    fun packageAddon(
        addonBaseName: String,
        bpDir: File,
        rpDir: File,
        outputDir: File,
        includeBehaviorPack: Boolean = true,
    ): PackagedAddonFiles {
        outputDir.mkdirs()
        val safeName = addonBaseName.replace(Regex("[^A-Za-z0-9._-]"), "_").trim('_').ifBlank { "bedrock_addon" }

        val mcaddonFile = File(outputDir, "$safeName.mcaddon")
        val mcpackBpFile = File(outputDir, "${safeName}_BP.mcpack")
        val mcpackRpFile = File(outputDir, "${safeName}_RP.mcpack")

        // .mcaddon contains the pack folders at root. Without behavior
        // content (animation/texture packs) it carries only the RP —
        // an empty BP folder would import as a useless pack.
        zipMultipleFolders(
            targetZip = mcaddonFile,
            roots = if (includeBehaviorPack) {
                listOf(bpDir to "${safeName}_BP", rpDir to "${safeName}_RP")
            } else {
                listOf(rpDir to "${safeName}_RP")
            }
        )

        // Individual .mcpack files have manifest.json at archive root
        if (includeBehaviorPack) zipFolderContentsAtRoot(bpDir, mcpackBpFile)
        zipFolderContentsAtRoot(rpDir, mcpackRpFile)

        return PackagedAddonFiles(
            mcaddonFile = mcaddonFile,
            mcpackBpFile = mcpackBpFile.takeIf { includeBehaviorPack },
            mcpackRpFile = mcpackRpFile,
            totalSizeBytes = mcaddonFile.length(),
            includesBehaviorPack = includeBehaviorPack,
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
