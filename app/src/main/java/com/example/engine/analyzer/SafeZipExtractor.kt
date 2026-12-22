package com.example.engine.analyzer

import kotlinx.coroutines.currentCoroutineContext
import kotlinx.coroutines.ensureActive
import java.io.BufferedInputStream
import java.io.File
import java.io.FileInputStream
import java.util.zip.ZipEntry
import java.util.zip.ZipInputStream

data class ExtractionSummary(
    val rootDir: File,
    val entryCount: Int,
    val totalUncompressedBytes: Long,
    val extractedFiles: List<String>,
    val nestedModJars: List<File>,
)

object SafeZipExtractor {
    private const val MAX_ENTRIES = 25_000
    private const val MAX_TOTAL_BYTES = 256L * 1024L * 1024L // 256 MB safety cap

    suspend fun extractArchive(
        archiveFile: File,
        destinationDir: File,
        auxiliaryArchives: List<File> = emptyList(),
        onFileExtracted: ((extractedCount: Int, entryName: String) -> Unit)? = null,
    ): ExtractionSummary {
        require(archiveFile.exists() && archiveFile.isFile) {
            "Arquivo de entrada não encontrado: ${archiveFile.name}"
        }
        if (destinationDir.exists()) {
            destinationDir.deleteRecursively()
        }
        destinationDir.mkdirs()

        val canonicalRoot = destinationDir.canonicalFile
        var entryCount = 0
        var totalBytes = 0L
        val extractedPaths = mutableListOf<String>()
        val nestedJars = mutableListOf<File>()

        suspend fun unpackSingleArchive(source: File, prefixSubdir: String? = null) {
            val targetBase = if (prefixSubdir != null) {
                File(canonicalRoot, prefixSubdir).apply { mkdirs() }
            } else {
                canonicalRoot
            }
            val targetBaseCanonical = targetBase.canonicalPath + File.separator

            ZipInputStream(BufferedInputStream(FileInputStream(source), 16 * 1024)).use { zis ->
                val buffer = ByteArray(16 * 1024)
                var entry: ZipEntry? = zis.nextEntry
                while (entry != null) {
                    currentCoroutineContext().ensureActive()
                    entryCount++
                    if (entryCount > MAX_ENTRIES) {
                        error("Arquivo excede o limite seguro de $MAX_ENTRIES entradas.")
                    }

                    val rawName = entry.name.replace('\\', '/').trimStart('/')
                    if (rawName.isNotBlank()) {
                        val outFile = File(targetBase, rawName)
                        val outCanonical = outFile.canonicalPath
                        // Zip Slip protection
                        if (!outCanonical.startsWith(targetBaseCanonical) && outCanonical != targetBase.canonicalPath) {
                            error("Entrada insegura detectada no arquivo (Zip Slip): $rawName")
                        }

                        if (entry.isDirectory) {
                            outFile.mkdirs()
                        } else {
                            outFile.parentFile?.mkdirs()
                            outFile.outputStream().use { fos ->
                                while (true) {
                                    val len = zis.read(buffer)
                                    if (len <= 0) break
                                    totalBytes += len
                                    if (totalBytes > MAX_TOTAL_BYTES) {
                                        error("Arquivo excede o limite seguro de descompressão (256 MB).")
                                    }
                                    fos.write(buffer, 0, len)
                                }
                            }
                            val relPath = outFile.relativeTo(canonicalRoot).path.replace('\\', '/')
                            extractedPaths.add(relPath)
                            if (relPath.lowercase().endsWith(".jar")) {
                                nestedJars.add(outFile)
                            }
                            onFileExtracted?.invoke(entryCount, relPath)
                        }
                    }
                    zis.closeEntry()
                    entry = zis.nextEntry
                }
            }
        }

        unpackSingleArchive(archiveFile)

        // If user imported a .zip containing mod .jar(s), unpack the primary mod .jar into root as well
        val hasModDescriptors = File(canonicalRoot, "META-INF/mods.toml").exists() ||
            File(canonicalRoot, "META-INF/neoforge.mods.toml").exists() ||
            File(canonicalRoot, "fabric.mod.json").exists() ||
            File(canonicalRoot, "quilt.mod.json").exists() ||
            File(canonicalRoot, "mcmod.info").exists()

        val rootNestedJars = nestedJars.filter {
            val rel = it.relativeTo(canonicalRoot).path.replace('\\', '/').lowercase()
            !rel.startsWith("meta-inf/jarjar/") && !rel.startsWith("meta-inf/jars/")
        }
        if (!hasModDescriptors && rootNestedJars.isNotEmpty()) {
            val primaryJar = rootNestedJars.maxByOrNull { it.length() }
            if (primaryJar != null) {
                unpackSingleArchive(primaryJar)
            }
        }

        // Unpack bundled Jar-in-Jar sub-mod resources (META-INF/jars/ or META-INF/jarjar/)
        // so embedded datapacks/resourcepacks/sub-mods also get converted cleanly.
        val jarInJars = nestedJars.filter {
            val rel = it.relativeTo(canonicalRoot).path.replace('\\', '/').lowercase()
            (rel.startsWith("meta-inf/jars/") || rel.startsWith("meta-inf/jarjar/")) &&
                !rel.contains("mixinextras") && !rel.contains("gson") && !rel.contains("guava") &&
                !rel.contains("asm-") && !rel.contains("kotlin-") && !rel.contains("annotations")
        }.take(12)
        for (jij in jarInJars) {
            unpackNestedModResourcesOnly(jij, canonicalRoot) { totalBytes += it }
        }

        // Unpack any auxiliary archives (e.g. complementary resourcepack/datapack zips)
        auxiliaryArchives.filter { it.exists() && it.isFile }.forEachIndexed { idx, aux ->
            unpackSingleArchive(aux, prefixSubdir = "_aux_$idx")
        }

        return ExtractionSummary(
            rootDir = canonicalRoot,
            entryCount = entryCount,
            totalUncompressedBytes = totalBytes,
            extractedFiles = extractedPaths,
            nestedModJars = nestedJars,
        )
    }

    private suspend fun unpackNestedModResourcesOnly(
        jarFile: File,
        canonicalRoot: File,
        onBytes: (Long) -> Unit,
    ) {
        val rootPath = canonicalRoot.canonicalPath + File.separator
        runCatching {
            ZipInputStream(BufferedInputStream(FileInputStream(jarFile), 16 * 1024)).use { zis ->
                val buffer = ByteArray(16 * 1024)
                var entry: ZipEntry? = zis.nextEntry
                var count = 0
                while (entry != null && count < 4000) {
                    currentCoroutineContext().ensureActive()
                    val rawName = entry.name.replace('\\', '/').trimStart('/')
                    val lower = rawName.lowercase()
                    val isUsefulResource = !entry.isDirectory && (
                        lower.startsWith("assets/") ||
                            lower.startsWith("data/") ||
                            lower.endsWith(".class")
                        )
                    if (isUsefulResource) {
                        val outFile = File(canonicalRoot, rawName)
                        val outCanonical = outFile.canonicalPath
                        if (outCanonical.startsWith(rootPath) && !outFile.exists()) {
                            outFile.parentFile?.mkdirs()
                            outFile.outputStream().use { fos ->
                                while (true) {
                                    val len = zis.read(buffer)
                                    if (len <= 0) break
                                    onBytes(len.toLong())
                                    fos.write(buffer, 0, len)
                                }
                            }
                            count++
                        }
                    }
                    zis.closeEntry()
                    entry = zis.nextEntry
                }
            }
        }
    }
}
