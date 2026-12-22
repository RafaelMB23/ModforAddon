package com.example.core.export

import android.content.Context
import android.content.Intent
import android.content.pm.PackageManager
import android.net.Uri
import androidx.core.content.FileProvider
import com.example.BuildConfig
import java.io.File

object AndroidExportHelper {

    private const val MINECRAFT_PACKAGE = "com.mojang.minecraftpe"

    fun isMinecraftInstalled(context: Context): Boolean {
        return runCatching {
            @Suppress("DEPRECATION")
            context.packageManager.getPackageInfo(MINECRAFT_PACKAGE, 0)
            true
        }.getOrDefault(false)
    }

    fun getShareUri(context: Context, filePath: String): Uri? {
        val file = File(filePath)
        if (!file.exists()) return null
        return runCatching {
            FileProvider.getUriForFile(
                context,
                "${BuildConfig.APPLICATION_ID}.fileprovider",
                file,
            )
        }.getOrNull()
    }

    fun shareAddonFile(context: Context, filePath: String, title: String): Result<Unit> {
        val uri = getShareUri(context, filePath)
            ?: return Result.failure(IllegalStateException("Arquivo não encontrado para compartilhamento."))

        val intent = Intent(Intent.ACTION_SEND).apply {
            type = "application/octet-stream"
            putExtra(Intent.EXTRA_STREAM, uri)
            putExtra(Intent.EXTRA_SUBJECT, title)
            addFlags(Intent.FLAG_GRANT_READ_URI_PERMISSION)
        }
        val chooser = Intent.createChooser(intent, "Compartilhar $title").apply {
            addFlags(Intent.FLAG_ACTIVITY_NEW_TASK)
        }
        return runCatching {
            context.startActivity(chooser)
        }
    }

    fun openInMinecraft(context: Context, filePath: String): Result<Unit> {
        val uri = getShareUri(context, filePath)
            ?: return Result.failure(IllegalStateException("Arquivo .mcaddon/.mcpack não encontrado."))

        val minecraftInstalled = isMinecraftInstalled(context)
        val viewIntent = Intent(Intent.ACTION_VIEW).apply {
            setDataAndType(uri, "application/octet-stream")
            addFlags(Intent.FLAG_GRANT_READ_URI_PERMISSION or Intent.FLAG_ACTIVITY_NEW_TASK)
            if (minecraftInstalled) {
                setPackage(MINECRAFT_PACKAGE)
            }
        }

        val resolved = context.packageManager.queryIntentActivities(
            viewIntent,
            PackageManager.MATCH_DEFAULT_ONLY,
        )
        if (resolved.isEmpty()) {
            return Result.failure(
                IllegalStateException(
                    "Minecraft Bedrock não detectado neste dispositivo. Use 'EXPORTAR .mcaddon' ou 'COMPARTILHAR'."
                )
            )
        }

        return runCatching {
            context.startActivity(viewIntent)
        }
    }
}
