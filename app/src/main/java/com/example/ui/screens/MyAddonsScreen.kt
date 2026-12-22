package com.example.ui.screens

import android.graphics.BitmapFactory
import android.net.Uri
import androidx.activity.compose.rememberLauncherForActivityResult
import androidx.activity.result.contract.ActivityResultContracts
import androidx.compose.foundation.Image
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.PaddingValues
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.Spacer
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.height
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.size
import androidx.compose.foundation.layout.widthIn
import androidx.compose.foundation.lazy.LazyColumn
import androidx.compose.foundation.lazy.items
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.material.icons.Icons
import androidx.compose.material.icons.filled.Delete
import androidx.compose.material.icons.filled.Download
import androidx.compose.material.icons.filled.OpenInNew
import androidx.compose.material.icons.filled.Search
import androidx.compose.material.icons.filled.Share
import androidx.compose.material.icons.filled.VerifiedUser
import androidx.compose.material3.AlertDialog
import androidx.compose.material3.Button
import androidx.compose.material3.ButtonDefaults
import androidx.compose.material3.Icon
import androidx.compose.material3.IconButton
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.OutlinedButton
import androidx.compose.material3.OutlinedTextField
import androidx.compose.material3.Text
import androidx.compose.material3.TextButton
import androidx.compose.runtime.Composable
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.setValue
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.clip
import androidx.compose.ui.graphics.asImageBitmap
import androidx.compose.ui.layout.ContentScale
import androidx.compose.ui.platform.LocalContext
import androidx.compose.ui.platform.testTag
import androidx.compose.ui.res.painterResource
import androidx.compose.ui.unit.dp
import com.example.R
import com.example.core.export.AndroidExportHelper
import com.example.data.local.GeneratedAddonEntity
import com.example.domain.model.ValidationReport
import com.example.ui.components.CompatibilityBadgeFromLabel
import com.example.ui.components.FormatUtils
import com.example.ui.components.WorkshopPanel
import com.example.ui.theme.CrimsonError
import com.example.ui.theme.CyanScript
import com.example.ui.theme.EmeraldBright
import com.example.ui.theme.EmeraldDark
import com.example.ui.theme.EmeraldPrimary
import com.example.ui.theme.TextMuted
import com.example.ui.theme.TextSecondary
import java.io.File

@Composable
fun MyAddonsScreen(
    addons: List<GeneratedAddonEntity>,
    validationDialogData: Pair<String, ValidationReport>?,
    onDismissValidationDialog: () -> Unit,
    onRevalidateAddon: (GeneratedAddonEntity) -> Unit,
    onDeleteAddon: (GeneratedAddonEntity) -> Unit,
    onExportToUri: (sourcePath: String, destinationUri: Uri, label: String) -> Unit,
    onFeedbackMessage: (String) -> Unit,
    onGoImport: () -> Unit,
    modifier: Modifier = Modifier,
) {
    val context = LocalContext.current
    var searchQuery by remember { mutableStateOf("") }
    var pendingExportPath by remember { mutableStateOf<Pair<String, String>?>(null) }

    val createDocLauncher = rememberLauncherForActivityResult(
        contract = ActivityResultContracts.CreateDocument("application/octet-stream"),
        onResult = { uri ->
            val pending = pendingExportPath
            if (uri != null && pending != null) {
                onExportToUri(pending.first, uri, pending.second)
            }
            pendingExportPath = null
        },
    )

    if (validationDialogData != null) {
        val (name, report) = validationDialogData
        AlertDialog(
            onDismissRequest = onDismissValidationDialog,
            title = { Text("Validação: $name") },
            text = {
                Column(verticalArrangement = Arrangement.spacedBy(6.dp)) {
                    Text(
                        text = if (report.isValid) {
                            "Estrutura Bedrock válida (${report.checkedFileCount} arquivos checados)."
                        } else {
                            "Foram encontrados ${report.errorCount} erros críticos."
                        },
                        style = MaterialTheme.typography.bodyMedium,
                        color = if (report.isValid) EmeraldBright else CrimsonError,
                    )
                    report.issues.take(8).forEach { issue ->
                        Text(
                            text = "• [${issue.severity.name}] ${issue.filePath}: ${issue.message}",
                            style = MaterialTheme.typography.labelSmall,
                            color = TextSecondary,
                        )
                    }
                }
            },
            confirmButton = {
                TextButton(onClick = onDismissValidationDialog) {
                    Text("FECHAR", color = EmeraldBright)
                }
            },
        )
    }

    val filtered = remember(addons, searchQuery) {
        if (searchQuery.isBlank()) addons
        else addons.filter {
            it.addonName.contains(searchQuery, ignoreCase = true) ||
                it.modId.contains(searchQuery, ignoreCase = true)
        }
    }

    Box(
        modifier = modifier.fillMaxSize(),
        contentAlignment = Alignment.TopCenter,
    ) {
        LazyColumn(
            modifier = Modifier
                .widthIn(max = 720.dp)
                .fillMaxSize(),
            contentPadding = PaddingValues(16.dp),
            verticalArrangement = Arrangement.spacedBy(14.dp),
        ) {
            item {
                Text(
                    text = "Meus Add-ons",
                    style = MaterialTheme.typography.headlineMedium,
                )
            }

            if (addons.isNotEmpty()) {
                item {
                    OutlinedTextField(
                        value = searchQuery,
                        onValueChange = { searchQuery = it },
                        placeholder = { Text("Buscar Add-on ou modId...") },
                        leadingIcon = { Icon(Icons.Filled.Search, contentDescription = "Buscar") },
                        singleLine = true,
                        modifier = Modifier
                            .fillMaxWidth()
                            .testTag("search_addons_input"),
                        shape = RoundedCornerShape(12.dp),
                    )
                }
            }

            if (filtered.isEmpty()) {
                item {
                    WorkshopPanel(modifier = Modifier.fillMaxWidth()) {
                        Column(
                            modifier = Modifier.fillMaxWidth(),
                            horizontalAlignment = Alignment.CenterHorizontally,
                            verticalArrangement = Arrangement.spacedBy(10.dp),
                        ) {
                            Image(
                                painter = painterResource(id = R.drawable.img_empty_addons_1797972924067),
                                contentDescription = "Nenhum Add-on gerado",
                                modifier = Modifier
                                    .fillMaxWidth()
                                    .height(170.dp)
                                    .clip(RoundedCornerShape(12.dp)),
                                contentScale = ContentScale.Crop,
                            )
                            Text(
                                text = if (addons.isEmpty()) "Nenhum Add-on gerado ainda" else "Nenhum resultado para '$searchQuery'",
                                style = MaterialTheme.typography.titleMedium,
                            )
                            Text(
                                text = "Converta um mod Java para visualizar, validar e exportar pacotes .mcaddon e .mcpack aqui.",
                                style = MaterialTheme.typography.bodySmall,
                                color = TextSecondary,
                            )
                            if (addons.isEmpty()) {
                                Button(
                                    onClick = onGoImport,
                                    modifier = Modifier.height(48.dp),
                                    colors = ButtonDefaults.buttonColors(
                                        containerColor = EmeraldPrimary,
                                        contentColor = EmeraldDark,
                                    ),
                                ) {
                                    Text("IMPORTAR MOD AGORA")
                                }
                            }
                        }
                    }
                }
            } else {
                items(filtered, key = { it.id }) { addon ->
                    val bmp = remember(addon.iconPath) {
                        addon.iconPath?.let { p ->
                            runCatching { BitmapFactory.decodeFile(p)?.asImageBitmap() }.getOrNull()
                        }
                    }
                    WorkshopPanel(modifier = Modifier.fillMaxWidth()) {
                        Row(
                            verticalAlignment = Alignment.CenterVertically,
                            horizontalArrangement = Arrangement.spacedBy(12.dp),
                        ) {
                            if (bmp != null) {
                                Image(
                                    bitmap = bmp,
                                    contentDescription = addon.addonName,
                                    modifier = Modifier
                                        .size(52.dp)
                                        .clip(RoundedCornerShape(10.dp)),
                                    contentScale = ContentScale.Crop,
                                )
                            } else {
                                Image(
                                    painter = painterResource(id = R.drawable.ic_launcher_art_1797972923128),
                                    contentDescription = addon.addonName,
                                    modifier = Modifier
                                        .size(52.dp)
                                        .clip(RoundedCornerShape(10.dp)),
                                    contentScale = ContentScale.Crop,
                                )
                            }
                            Column(modifier = Modifier.weight(1f)) {
                                Text(text = addon.addonName, style = MaterialTheme.typography.titleMedium)
                                Text(
                                    text = "${addon.modId}.mcaddon • ${FormatUtils.formatBytes(addon.totalSizeBytes)}",
                                    style = MaterialTheme.typography.labelSmall,
                                    color = TextMuted,
                                )
                                Text(
                                    text = "Validação: ${addon.validationSummary}",
                                    style = MaterialTheme.typography.labelSmall,
                                    color = if (addon.isValid) EmeraldBright else CrimsonError,
                                )
                            }
                            IconButton(
                                onClick = { onDeleteAddon(addon) },
                                modifier = Modifier.testTag("delete_addon_${addon.id}"),
                            ) {
                                Icon(
                                    imageVector = Icons.Filled.Delete,
                                    contentDescription = "Excluir Add-on",
                                    tint = CrimsonError,
                                    modifier = Modifier.size(20.dp),
                                )
                            }
                        }

                        Spacer(modifier = Modifier.height(10.dp))
                        CompatibilityBadgeFromLabel(
                            ratingLabel = addon.compatibilityRating,
                            percent = addon.compatibilityPercent,
                        )
                        Spacer(modifier = Modifier.height(10.dp))

                        Row(
                            modifier = Modifier.fillMaxWidth(),
                            horizontalArrangement = Arrangement.spacedBy(8.dp),
                        ) {
                            OutlinedButton(
                                onClick = {
                                    pendingExportPath = addon.mcaddonPath to "Add-on (.mcaddon)"
                                    createDocLauncher.launch(File(addon.mcaddonPath).name)
                                },
                                modifier = Modifier
                                    .weight(1f)
                                    .height(48.dp),
                            ) {
                                Icon(Icons.Filled.Download, null, modifier = Modifier.size(16.dp))
                                Spacer(modifier = Modifier.size(4.dp))
                                Text(".mcaddon", style = MaterialTheme.typography.labelSmall)
                            }

                            OutlinedButton(
                                onClick = { onRevalidateAddon(addon) },
                                modifier = Modifier
                                    .weight(1f)
                                    .height(48.dp),
                            ) {
                                Icon(Icons.Filled.VerifiedUser, null, tint = EmeraldBright, modifier = Modifier.size(16.dp))
                                Spacer(modifier = Modifier.size(4.dp))
                                Text("Validar", style = MaterialTheme.typography.labelSmall, color = EmeraldBright)
                            }
                        }

                        Spacer(modifier = Modifier.height(8.dp))

                        Row(
                            modifier = Modifier.fillMaxWidth(),
                            horizontalArrangement = Arrangement.spacedBy(8.dp),
                        ) {
                            OutlinedButton(
                                onClick = {
                                    AndroidExportHelper.shareAddonFile(context, addon.mcaddonPath, addon.addonName)
                                        .onFailure { onFeedbackMessage(it.localizedMessage ?: "Erro ao compartilhar.") }
                                },
                                modifier = Modifier
                                    .weight(1f)
                                    .height(48.dp),
                            ) {
                                Icon(Icons.Filled.Share, null, modifier = Modifier.size(16.dp))
                                Spacer(modifier = Modifier.size(4.dp))
                                Text("Compartilhar", style = MaterialTheme.typography.labelSmall)
                            }

                            Button(
                                onClick = {
                                    AndroidExportHelper.openInMinecraft(context, addon.mcaddonPath)
                                        .onFailure { onFeedbackMessage(it.localizedMessage ?: "Minecraft não encontrado.") }
                                },
                                modifier = Modifier
                                    .weight(1f)
                                    .height(48.dp),
                                colors = ButtonDefaults.buttonColors(
                                    containerColor = MaterialTheme.colorScheme.secondaryContainer,
                                    contentColor = CyanScript,
                                ),
                            ) {
                                Icon(Icons.Filled.OpenInNew, null, modifier = Modifier.size(16.dp))
                                Spacer(modifier = Modifier.size(4.dp))
                                Text("Minecraft", style = MaterialTheme.typography.labelSmall)
                            }
                        }
                    }
                }
            }
        }
    }
}
