package com.example.ui.screens

import android.graphics.BitmapFactory
import android.net.Uri
import androidx.activity.compose.BackHandler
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
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.material.icons.Icons
import androidx.compose.material.icons.filled.Archive
import androidx.compose.material.icons.filled.AutoAwesome
import androidx.compose.material.icons.filled.CheckCircle
import androidx.compose.material.icons.filled.Download
import androidx.compose.material.icons.filled.Error
import androidx.compose.material.icons.filled.OpenInNew
import androidx.compose.material.icons.filled.Share
import androidx.compose.material.icons.filled.VerifiedUser
import androidx.compose.material.icons.filled.Warning
import androidx.compose.material3.AlertDialog
import androidx.compose.material3.Button
import androidx.compose.material3.ButtonDefaults
import androidx.compose.material3.Icon
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.OutlinedButton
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
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.unit.dp
import com.example.R
import com.example.core.export.AndroidExportHelper
import com.example.domain.model.ConversionResult
import com.example.domain.model.ValidationSeverity
import com.example.ui.components.CompatibilityBadge
import com.example.ui.components.FormatUtils
import com.example.ui.components.WorkshopPanel
import com.example.ui.theme.AmberWarning
import com.example.ui.theme.CrimsonError
import com.example.ui.theme.CyanScript
import com.example.ui.theme.EmeraldBright
import com.example.ui.theme.EmeraldDark
import com.example.ui.theme.EmeraldPrimary
import com.example.ui.theme.TextMuted
import com.example.ui.theme.TextSecondary
import java.io.File

@Composable
fun ResultScreen(
    result: ConversionResult,
    onExportToUri: (sourcePath: String, destinationUri: Uri, label: String) -> Unit,
    onFeedbackMessage: (String) -> Unit,
    onBackHome: () -> Unit,
    modifier: Modifier = Modifier,
) {
    BackHandler(onBack = onBackHome)

    val context = LocalContext.current
    var pendingExportPath by remember { mutableStateOf<Pair<String, String>?>(null) }
    var showMcpackDialog by remember { mutableStateOf(false) }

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

    val iconBitmap = remember(result.iconPath) {
        result.iconPath?.let { path ->
            runCatching { BitmapFactory.decodeFile(path)?.asImageBitmap() }.getOrNull()
        }
    }

    if (showMcpackDialog) {
        AlertDialog(
            onDismissRequest = { showMcpackDialog = false },
            title = { Text("Exportar .mcpack Separado") },
            text = {
                Text(
                    "Escolha qual pacote deseja exportar individualmente no formato .mcpack:",
                    style = MaterialTheme.typography.bodyMedium,
                )
            },
            confirmButton = {
                if (result.hasBehaviorPack) {
                    TextButton(
                        onClick = {
                            showMcpackDialog = false
                            pendingExportPath = result.mcpackBpPath to "Behavior Pack (.mcpack)"
                            createDocLauncher.launch("${result.modId}_BP.mcpack")
                        }
                    ) {
                        Text("Behavior Pack", color = EmeraldBright)
                    }
                } else {
                    // RP-only package (e.g. animation packs): no empty BP.
                    Text("Só Resource Pack, sem Behavior Pack", color = EmeraldBright)
                }
            },
            dismissButton = {
                TextButton(
                    onClick = {
                        showMcpackDialog = false
                        pendingExportPath = result.mcpackRpPath to "Resource Pack (.mcpack)"
                        createDocLauncher.launch("${result.modId}_RP.mcpack")
                    }
                ) {
                    Text("Resource Pack", color = CyanScript)
                }
            },
        )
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
            // Header with Add-on Name, Icon, and Calculated Compatibility
            item {
                WorkshopPanel(
                    modifier = Modifier.fillMaxWidth(),
                    borderColor = EmeraldPrimary.copy(alpha = 0.45f),
                ) {
                    Row(
                        verticalAlignment = Alignment.CenterVertically,
                        horizontalArrangement = Arrangement.spacedBy(14.dp),
                    ) {
                        if (iconBitmap != null) {
                            Image(
                                bitmap = iconBitmap,
                                contentDescription = "Ícone do Add-on ${result.addonName}",
                                modifier = Modifier
                                    .size(64.dp)
                                    .clip(RoundedCornerShape(12.dp)),
                                contentScale = ContentScale.Crop,
                            )
                        } else {
                            Image(
                                painter = painterResource(id = R.drawable.ic_launcher_art_1797972923128),
                                contentDescription = "Ícone padrão do Add-on",
                                modifier = Modifier
                                    .size(64.dp)
                                    .clip(RoundedCornerShape(12.dp)),
                                contentScale = ContentScale.Crop,
                            )
                        }
                        Column(modifier = Modifier.weight(1f)) {
                            Text(
                                text = result.addonName,
                                style = MaterialTheme.typography.headlineSmall,
                            )
                            Text(
                                text = "${result.modId}.mcaddon • ${FormatUtils.formatBytes(result.totalSizeBytes)}",
                                style = MaterialTheme.typography.labelSmall,
                                color = TextMuted,
                            )
                            Spacer(modifier = Modifier.height(6.dp))
                            CompatibilityBadge(
                                rating = result.compatibilityRating,
                                percent = result.compatibilityScorePercent,
                            )
                        }
                    }
                }
            }

            // Export & Minecraft Actions
            item {
                Column(verticalArrangement = Arrangement.spacedBy(10.dp)) {
                    Button(
                        onClick = {
                            pendingExportPath = result.mcaddonPath to "Add-on (.mcaddon)"
                            createDocLauncher.launch(File(result.mcaddonPath).name)
                        },
                        modifier = Modifier
                            .fillMaxWidth()
                            .height(52.dp)
                            .testTag("export_mcaddon_button"),
                        shape = RoundedCornerShape(12.dp),
                        colors = ButtonDefaults.buttonColors(
                            containerColor = EmeraldPrimary,
                            contentColor = EmeraldDark,
                        ),
                    ) {
                        Icon(Icons.Filled.Download, null, modifier = Modifier.size(20.dp))
                        Spacer(modifier = Modifier.size(8.dp))
                        Text(
                            text = "EXPORTAR \".mcaddon\"",
                            style = MaterialTheme.typography.labelLarge.copy(fontWeight = FontWeight.Bold),
                        )
                    }

                    Row(
                        modifier = Modifier.fillMaxWidth(),
                        horizontalArrangement = Arrangement.spacedBy(10.dp),
                    ) {
                        OutlinedButton(
                            onClick = { showMcpackDialog = true },
                            modifier = Modifier
                                .weight(1f)
                                .height(48.dp)
                                .testTag("export_mcpack_button"),
                            shape = RoundedCornerShape(12.dp),
                        ) {
                            Icon(Icons.Filled.Archive, null, tint = CyanScript, modifier = Modifier.size(18.dp))
                            Spacer(modifier = Modifier.size(6.dp))
                            Text("EXPORTAR \".mcpack\"", style = MaterialTheme.typography.labelMedium, color = CyanScript)
                        }

                        OutlinedButton(
                            onClick = {
                                AndroidExportHelper.shareAddonFile(
                                    context = context,
                                    filePath = result.mcaddonPath,
                                    title = "${result.addonName}.mcaddon",
                                ).onFailure {
                                    onFeedbackMessage(it.localizedMessage ?: "Falha ao compartilhar.")
                                }
                            },
                            modifier = Modifier
                                .weight(1f)
                                .height(48.dp)
                                .testTag("share_addon_button"),
                            shape = RoundedCornerShape(12.dp),
                        ) {
                            Icon(Icons.Filled.Share, null, modifier = Modifier.size(18.dp))
                            Spacer(modifier = Modifier.size(6.dp))
                            Text("COMPARTILHAR", style = MaterialTheme.typography.labelMedium)
                        }
                    }

                    Button(
                        onClick = {
                            AndroidExportHelper.openInMinecraft(context, result.mcaddonPath)
                                .onFailure {
                                    onFeedbackMessage(it.localizedMessage ?: "Não foi possível abrir no Minecraft.")
                                }
                        },
                        modifier = Modifier
                            .fillMaxWidth()
                            .height(48.dp)
                            .testTag("open_minecraft_button"),
                        shape = RoundedCornerShape(12.dp),
                        colors = ButtonDefaults.buttonColors(
                            containerColor = MaterialTheme.colorScheme.secondaryContainer,
                            contentColor = CyanScript,
                        ),
                    ) {
                        Icon(Icons.Filled.OpenInNew, null, modifier = Modifier.size(18.dp))
                        Spacer(modifier = Modifier.size(8.dp))
                        Text(
                            text = "ABRIR NO MINECRAFT",
                            style = MaterialTheme.typography.labelLarge,
                        )
                    }
                }
            }

            // Validation Summary
            item {
                val valRep = result.validationReport
                WorkshopPanel(
                    modifier = Modifier.fillMaxWidth(),
                    borderColor = if (valRep.isValid) EmeraldPrimary.copy(alpha = 0.35f) else CrimsonError.copy(alpha = 0.5f),
                ) {
                    Row(
                        verticalAlignment = Alignment.CenterVertically,
                        horizontalArrangement = Arrangement.spacedBy(8.dp),
                    ) {
                        Icon(
                            imageVector = Icons.Filled.VerifiedUser,
                            contentDescription = null,
                            tint = if (valRep.isValid) EmeraldPrimary else CrimsonError,
                            modifier = Modifier.size(20.dp),
                        )
                        Text(
                            text = if (valRep.isValid) {
                                "Validação Aprovada (${valRep.checkedFileCount} arquivos)"
                            } else {
                                "Validação com Erros (${valRep.errorCount} erros)"
                            },
                            style = MaterialTheme.typography.titleSmall,
                        )
                    }
                    Spacer(modifier = Modifier.height(6.dp))
                    Text(
                        text = "${valRep.errorCount} erros críticos • ${valRep.warningCount} avisos verificados (JSON, manifests, UUIDs, texturas, modelos e scripts).",
                        style = MaterialTheme.typography.bodySmall,
                        color = TextSecondary,
                    )
                    if (valRep.issues.isNotEmpty()) {
                        Spacer(modifier = Modifier.height(8.dp))
                        valRep.issues.take(10).forEach { issue ->
                            Row(
                                verticalAlignment = Alignment.CenterVertically,
                                horizontalArrangement = Arrangement.spacedBy(6.dp),
                                modifier = Modifier.padding(vertical = 2.dp),
                            ) {
                                Icon(
                                    imageVector = if (issue.severity == ValidationSeverity.ERROR) Icons.Filled.Error else Icons.Filled.Warning,
                                    contentDescription = null,
                                    tint = if (issue.severity == ValidationSeverity.ERROR) CrimsonError else AmberWarning,
                                    modifier = Modifier.size(14.dp),
                                )
                                Text(
                                    text = "[${issue.category}] ${issue.filePath}: ${issue.message}",
                                    style = MaterialTheme.typography.labelSmall,
                                    color = TextSecondary,
                                )
                            }
                        }
                    }
                }
            }

            // Converted vs Unconverted Components
            item {
                WorkshopPanel(modifier = Modifier.fillMaxWidth()) {
                    Text(
                        text = "Componentes Convertidos (${result.convertedComponents.size})",
                        style = MaterialTheme.typography.titleSmall,
                        color = EmeraldBright,
                    )
                    Spacer(modifier = Modifier.height(6.dp))
                    if (result.convertedComponents.isEmpty()) {
                        Text("Nenhum componente foi convertido.", style = MaterialTheme.typography.bodySmall, color = TextMuted)
                    } else {
                        result.convertedComponents.forEach { comp ->
                            Row(
                                verticalAlignment = Alignment.CenterVertically,
                                horizontalArrangement = Arrangement.spacedBy(6.dp),
                                modifier = Modifier.padding(vertical = 2.dp),
                            ) {
                                Icon(Icons.Filled.CheckCircle, null, tint = EmeraldPrimary, modifier = Modifier.size(14.dp))
                                Text(
                                    text = "${comp.name} → ${comp.bedrockTarget}",
                                    style = MaterialTheme.typography.labelSmall,
                                    color = TextSecondary,
                                )
                            }
                        }
                    }

                    if (result.unconvertedComponents.isNotEmpty()) {
                        Spacer(modifier = Modifier.height(12.dp))
                        Text(
                            text = "Não Convertidos / Incompatíveis (${result.unconvertedComponents.size})",
                            style = MaterialTheme.typography.titleSmall,
                            color = CrimsonError,
                        )
                        Spacer(modifier = Modifier.height(6.dp))
                        result.unconvertedComponents.forEach { comp ->
                            Column(modifier = Modifier.padding(vertical = 3.dp)) {
                                Text(
                                    text = "• ${comp.name}",
                                    style = MaterialTheme.typography.labelMedium,
                                    color = CrimsonError,
                                )
                                Text(
                                    text = comp.explanation,
                                    style = MaterialTheme.typography.labelSmall,
                                    color = TextSecondary,
                                )
                            }
                        }
                    }
                }
            }

            if (result.aiInsights.isNotEmpty()) {
                item {
                    WorkshopPanel(modifier = Modifier.fillMaxWidth()) {
                        Row(
                            verticalAlignment = Alignment.CenterVertically,
                            horizontalArrangement = Arrangement.spacedBy(8.dp),
                        ) {
                            Icon(Icons.Filled.AutoAwesome, null, tint = CyanScript, modifier = Modifier.size(18.dp))
                            Text(
                                text = "Notas Técnicas e IA",
                                style = MaterialTheme.typography.titleSmall,
                            )
                        }
                        Spacer(modifier = Modifier.height(6.dp))
                        result.aiInsights.forEach { note ->
                            Text(
                                text = "• $note",
                                style = MaterialTheme.typography.bodySmall,
                                color = TextSecondary,
                                modifier = Modifier.padding(vertical = 2.dp),
                            )
                        }
                    }
                }
            }
        }
    }
}
