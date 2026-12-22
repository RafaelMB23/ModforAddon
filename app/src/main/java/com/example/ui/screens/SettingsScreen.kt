package com.example.ui.screens

import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.PaddingValues
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.Spacer
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.height
import androidx.compose.foundation.layout.size
import androidx.compose.foundation.layout.widthIn
import androidx.compose.foundation.lazy.LazyColumn
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.material.icons.Icons
import androidx.compose.material.icons.filled.CleaningServices
import androidx.compose.material3.FilterChip
import androidx.compose.material3.FilterChipDefaults
import androidx.compose.material3.Icon
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.OutlinedButton
import androidx.compose.material3.Switch
import androidx.compose.material3.Text
import androidx.compose.runtime.Composable
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.platform.testTag
import androidx.compose.ui.unit.dp
import com.example.data.local.AppSettings
import com.example.data.local.StorageStats
import com.example.ui.components.FormatUtils
import com.example.ui.components.WorkshopPanel
import com.example.ui.theme.EmeraldBright
import com.example.ui.theme.EmeraldContainer
import com.example.ui.theme.TextMuted
import com.example.ui.theme.TextSecondary

@Composable
fun SettingsScreen(
    settings: AppSettings,
    storageStats: StorageStats,
    onAiToggle: (Boolean) -> Unit,
    onScriptApiToggle: (Boolean) -> Unit,
    onBedrockVersionChange: (String) -> Unit,
    onSeparatePacksToggle: (Boolean) -> Unit,
    onTechCommentsToggle: (Boolean) -> Unit,
    onAutoCleanToggle: (Boolean) -> Unit,
    onClearTempStorage: () -> Unit,
    modifier: Modifier = Modifier,
) {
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
                    text = "Configurações",
                    style = MaterialTheme.typography.headlineMedium,
                )
            }

            item {
                WorkshopPanel(modifier = Modifier.fillMaxWidth()) {
                    Text(
                        text = "Inteligência Artificial e Script API",
                        style = MaterialTheme.typography.titleSmall,
                        color = EmeraldBright,
                    )
                    Spacer(modifier = Modifier.height(8.dp))
                    SettingSwitchRow(
                        title = "Módulo de IA (Firebase AI Logic)",
                        subtitle = "Interpreta bytecode Java complexo e gera reconstruções em Script API quando conectado.",
                        checked = settings.aiEnabled,
                        onCheckedChange = onAiToggle,
                        testTag = "setting_ai_switch",
                    )
                    SettingSwitchRow(
                        title = "Gerar Script API (@minecraft/server)",
                        subtitle = "Cria scripts JS para habilidades, cultivos, armas e máquinas.",
                        checked = settings.scriptApiEnabled,
                        onCheckedChange = onScriptApiToggle,
                        testTag = "setting_script_switch",
                    )
                    SettingSwitchRow(
                        title = "Comentários técnicos nos scripts",
                        subtitle = "Inclui anotações explicativas no código gerado.",
                        checked = settings.includeTechnicalComments,
                        onCheckedChange = onTechCommentsToggle,
                        testTag = "setting_comments_switch",
                    )
                }
            }

            item {
                WorkshopPanel(modifier = Modifier.fillMaxWidth()) {
                    Text(
                        text = "Versão Alvo do Minecraft Bedrock",
                        style = MaterialTheme.typography.titleSmall,
                        color = EmeraldBright,
                    )
                    Spacer(modifier = Modifier.height(8.dp))
                    Row(
                        modifier = Modifier.fillMaxWidth(),
                        horizontalArrangement = Arrangement.spacedBy(8.dp),
                    ) {
                        listOf("1.21.40", "1.21.0", "1.20.80").forEach { version ->
                            FilterChip(
                                selected = settings.targetBedrockVersion == version,
                                onClick = { onBedrockVersionChange(version) },
                                label = { Text(version, style = MaterialTheme.typography.labelMedium) },
                                colors = FilterChipDefaults.filterChipColors(
                                    selectedContainerColor = EmeraldContainer,
                                    selectedLabelColor = EmeraldBright,
                                ),
                                modifier = Modifier.weight(1f),
                            )
                        }
                    }
                    Spacer(modifier = Modifier.height(8.dp))
                    SettingSwitchRow(
                        title = "Separar BP e RP por padrão",
                        subtitle = "Destaca exportação em .mcpack separado além do .mcaddon.",
                        checked = settings.exportSeparatePacksDefault,
                        onCheckedChange = onSeparatePacksToggle,
                        testTag = "setting_separate_switch",
                    )
                }
            }

            item {
                WorkshopPanel(modifier = Modifier.fillMaxWidth()) {
                    Text(
                        text = "Armazenamento e Manutenção",
                        style = MaterialTheme.typography.titleSmall,
                        color = EmeraldBright,
                    )
                    Spacer(modifier = Modifier.height(8.dp))
                    SettingSwitchRow(
                        title = "Limpar arquivo importado após conversão",
                        subtitle = "Remove cópias temporárias do .jar após empacotar o Add-on.",
                        checked = settings.autoCleanImports,
                        onCheckedChange = onAutoCleanToggle,
                        testTag = "setting_autoclean_switch",
                    )
                    Spacer(modifier = Modifier.height(8.dp))
                    Text(
                        text = "Temporários e extrações: ${FormatUtils.formatBytes(storageStats.importsBytes + storageStats.workspacesBytes)}",
                        style = MaterialTheme.typography.labelSmall,
                        color = TextMuted,
                    )
                    Spacer(modifier = Modifier.height(10.dp))
                    OutlinedButton(
                        onClick = onClearTempStorage,
                        modifier = Modifier
                            .fillMaxWidth()
                            .height(48.dp)
                            .testTag("clear_temp_storage_button"),
                        shape = RoundedCornerShape(12.dp),
                    ) {
                        Icon(Icons.Filled.CleaningServices, null, modifier = Modifier.size(18.dp))
                        Spacer(modifier = Modifier.size(8.dp))
                        Text("LIMPAR CACHE E TEMPORÁRIOS")
                    }
                }
            }
        }
    }
}

@Composable
private fun SettingSwitchRow(
    title: String,
    subtitle: String,
    checked: Boolean,
    onCheckedChange: (Boolean) -> Unit,
    testTag: String,
) {
    Row(
        modifier = Modifier
            .fillMaxWidth()
            .height(64.dp),
        horizontalArrangement = Arrangement.SpaceBetween,
        verticalAlignment = Alignment.CenterVertically,
    ) {
        Column(modifier = Modifier.weight(1f)) {
            Text(text = title, style = MaterialTheme.typography.bodyMedium)
            Text(
                text = subtitle,
                style = MaterialTheme.typography.labelSmall,
                color = TextSecondary,
                maxLines = 2,
            )
        }
        Switch(
            checked = checked,
            onCheckedChange = onCheckedChange,
            modifier = Modifier.testTag(testTag),
        )
    }
}
