package com.example.data.local

import android.content.Context
import android.net.Uri
import android.provider.OpenableColumns
import com.example.domain.model.ImportedFileInfo
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.withContext
import java.io.File
import java.security.MessageDigest
import java.util.UUID

data class StorageStats(
    val importsBytes: Long,
    val workspacesBytes: Long,
    val addonsBytes: Long,
    val totalBytes: Long,
)

class StorageManager(private val context: Context) {
    val importsDir: File
        get() = File(context.filesDir, "imports").apply { mkdirs() }

    val workspacesDir: File
        get() = File(context.filesDir, "workspaces").apply { mkdirs() }

    val addonsDir: File
        get() = File(context.filesDir, "addons").apply { mkdirs() }

    val exportsCacheDir: File
        get() = File(context.cacheDir, "exports").apply { mkdirs() }

    suspend fun importFromUri(uri: Uri): Result<ImportedFileInfo> = withContext(Dispatchers.IO) {
        runCatching {
            val fileName = resolveDisplayName(uri) ?: "mod_${System.currentTimeMillis()}.jar"
            val sanitizedName = fileName.replace(Regex("[^A-Za-z0-9._-]"), "_")
            val id = UUID.randomUUID().toString().take(8)
            val targetFile = File(importsDir, "${id}_$sanitizedName")

            val digest = MessageDigest.getInstance("SHA-256")
            var totalBytes = 0L

            context.contentResolver.openInputStream(uri)?.use { input ->
                targetFile.outputStream().use { output ->
                    val buffer = ByteArray(16 * 1024)
                    while (true) {
                        val read = input.read(buffer)
                        if (read <= 0) break
                        output.write(buffer, 0, read)
                        digest.update(buffer, 0, read)
                        totalBytes += read
                    }
                }
            } ?: error("Não foi possível ler o arquivo selecionado.")

            if (totalBytes == 0L) {
                targetFile.delete()
                error("O arquivo selecionado está vazio.")
            }

            val shaShort = digest.digest().take(6).joinToString("") { "%02x".format(it) }
            val lower = sanitizedName.lowercase()
            ImportedFileInfo(
                id = id,
                displayName = fileName,
                localPath = targetFile.absolutePath,
                sizeBytes = totalBytes,
                sha256Short = shaShort,
                isZipArchive = lower.endsWith(".zip"),
            )
        }
    }

    suspend fun importAuxiliaryUri(uri: Uri, parentId: String): Result<String> = withContext(Dispatchers.IO) {
        runCatching {
            val fileName = resolveDisplayName(uri) ?: "aux_${System.currentTimeMillis()}.zip"
            val sanitizedName = fileName.replace(Regex("[^A-Za-z0-9._-]"), "_")
            val auxDir = File(importsDir, "aux_$parentId").apply { mkdirs() }
            val targetFile = File(auxDir, sanitizedName)
            context.contentResolver.openInputStream(uri)?.use { input ->
                targetFile.outputStream().use { output -> input.copyTo(output) }
            } ?: error("Não foi possível ler o arquivo auxiliar.")
            targetFile.absolutePath
        }
    }

    suspend fun copyFileToUri(sourceFile: File, destinationUri: Uri): Result<Unit> = withContext(Dispatchers.IO) {
        runCatching {
            require(sourceFile.exists()) { "Arquivo gerado não encontrado no armazenamento." }
            context.contentResolver.openOutputStream(destinationUri)?.use { out ->
                sourceFile.inputStream().use { input -> input.copyTo(out) }
            } ?: error("Não foi possível abrir o destino para exportação.")
            Unit
        }
    }

    suspend fun calculateStorageStats(): StorageStats = withContext(Dispatchers.IO) {
        val imports = dirSize(importsDir)
        val workspaces = dirSize(workspacesDir)
        val addons = dirSize(addonsDir) + dirSize(exportsCacheDir)
        StorageStats(
            importsBytes = imports,
            workspacesBytes = workspaces,
            addonsBytes = addons,
            totalBytes = imports + workspaces + addons,
        )
    }

    suspend fun clearImportsAndTempWorkspaces(): Unit = withContext(Dispatchers.IO) {
        importsDir.deleteRecursively()
        workspacesDir.deleteRecursively()
        exportsCacheDir.deleteRecursively()
        importsDir.mkdirs()
        workspacesDir.mkdirs()
        exportsCacheDir.mkdirs()
    }

    suspend fun deleteAddonFiles(addon: GeneratedAddonEntity): Unit = withContext(Dispatchers.IO) {
        listOf(
            addon.mcaddonPath,
            addon.mcpackBpPath,
            addon.mcpackRpPath,
        ).forEach { path ->
            if (path.isNotBlank()) File(path).delete()
        }
        if (addon.workspaceDirPath.isNotBlank()) {
            File(addon.workspaceDirPath).deleteRecursively()
        }
    }

    private fun resolveDisplayName(uri: Uri): String? {
        if (uri.scheme == "file") {
            return uri.lastPathSegment
        }
        return runCatching {
            context.contentResolver.query(uri, arrayOf(OpenableColumns.DISPLAY_NAME), null, null, null)?.use { cursor ->
                if (cursor.moveToFirst()) {
                    val idx = cursor.getColumnIndex(OpenableColumns.DISPLAY_NAME)
                    if (idx >= 0) cursor.getString(idx) else null
                } else null
            }
        }.getOrNull()
    }

    private fun dirSize(dir: File): Long {
        if (!dir.exists()) return 0L
        if (dir.isFile) return dir.length()
        return dir.walkTopDown().filter { it.isFile }.sumOf { it.length() }
    }
}
