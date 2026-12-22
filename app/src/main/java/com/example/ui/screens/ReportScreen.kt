package com.example.ui.screens

import androidx.activity.compose.BackHandler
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
import androidx.compose.material.icons.filled.AutoAwesome
import androidx.compose.material.icons.filled.Build
import androidx.compose.material.icons.filled.Code
import androidx.compose.material3.Button
import androidx.compose.material3.ButtonDefaults
import androidx.compose.material3.FilterChip
import androidx.compose.material3.FilterChipDefaults
import androidx.compose.material3.Icon
import androidx.compose.material3.LinearProgressIndicator
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.Switch
import androidx.compose.material3.Text
import androidx.compose.runtime.Composable
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableIntStateOf
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.setValue
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.clip
import androidx.compose.ui.platform.testTag
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.unit.dp
import com.example.data.local.AppSettings
import com.example.domain.model.AnalysisReport
import com.example.domain.model.AnalyzedFeature
import com.example.domain.model.ConversionConfig
import com.example.domain.model.ConvertibilityStatus
import com.example.ui.components.CompatibilityBadge
import com.example.ui.components.StatusPill
import com.example.ui.components.WorkshopPanel
import com.example.ui.theme.AmberWarning
import com.example.ui.theme.CrimsonError
import com.example.ui.theme.CyanScript
import com.example.ui.theme.EmeraldBright
import com.example.ui.theme.EmeraldContainer
import com.example.ui.theme.EmeraldDark
import com.example.ui.theme.EmeraldPrimary
import com.example.ui.theme.ObsidianBg
import com.example.ui.theme.TextMuted
import com.example.ui.theme.TextSecondary

@Composable
fun ReportScreen(
    report: AnalysisReport,
    settings: AppSettings,
    onStartConversion: (ConversionConfig) -> Unit,
    onBack: () -> Unit,
    modifier: Modifier = Modifier,
) {
    BackHandler(onBack = onBack)

    var selectedTab by remember { mutableIntStateOf(0) }
    var useAi by remember(settings.aiEnabled) { mutableStateOf(settings.aiEnabled) }
    var useScriptApi by remember(settings.scriptApiEnabled) { mutableStateOf(settings.scriptApiEnabled) }

    val filteredFeatures = when (selectedTab) {
        1 -> report.convertibleFeatures
        2 -> report.partialFeatures
        3 -> report.incompatibleFeatures
        else -> report.features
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
                Column(verticalArrangement = Arrangement.spacedBy(4.dp)) {
                    Text(
                        text = "Relatório de Análise",
                        style = MaterialTheme.typography.headlineMedium,
                    )
                    Text(
                        text = "${report.modName} • v${report.modVersion}",
                        style = MaterialTheme.typography.titleMedium,
                        color = EmeraldBright,
                    )
                }
            }

            // Mod Metadata & Compatibility Gauge
            item {
                WorkshopPanel(modifier = Modifier.fillMaxWidth()) {
                    Row(
                        modifier = Modifier.fillMaxWidth(),
                        horizontalArrangement = Arrangement.SpaceBetween,
                        verticalAlignment = Alignment.CenterVertically,
                    ) {
                        Column(modifier = Modifier.weight(1f)) {
                            Text(
                                text = "Loader: ${report.loader.displayName}",
                                style = MaterialTheme.typography.labelMedium,
                            )
                            Text(
                                text = "MC Java: ${report.javaMinecraftVersion} • ID: ${report.modId}",
                                style = MaterialTheme.typography.labelSmall,
                                color = TextMuted,
                            )
                            Text(
                                text = "${report.classCount} classes Java • ${report.assetCatalog.textures.size} texturas • ${report.assetCatalog.recipes.size} receitas",
                                style = MaterialTheme.typography.labelSmall,
                                color = TextSecondary,
                            )
                        }
                    }

                    Spacer(modifier = Modifier.height(12.dp))

                    Row(
                        modifier = Modifier.fillMaxWidth(),
                        horizontalArrangement = Arrangement.SpaceBetween,
                        verticalAlignment = Alignment.CenterVertically,
                    ) {
                        Text(
                            text = "Estimativa de Compatibilidade",
                            style = MaterialTheme.typography.titleSmall,
                        )
                        CompatibilityBadge(
                            rating = report.estimatedRating,
                            percent = report.estimatedCompatibilityPercent,
                        )
                    }

                    Spacer(modifier = Modifier.height(8.dp))

                    LinearProgressIndicator(
                        progress = { report.estimatedCompatibilityPercent / 100f },
                        modifier = Modifier
                            .fillMaxWidth()
                            .height(8.dp)
                            .clip(RoundedCornerShape(4.dp)),
                        color = when {
                            report.estimatedCompatibilityPercent >= 72 -> EmeraldPrimary
                            report.estimatedCompatibilityPercent >= 38 -> AmberWarning
                            else -> CrimsonError
                        },
                        trackColor = ObsidianBg,
                    )

                    Spacer(modifier = Modifier.height(10.dp))

                    Row(
                        modifier = Modifier.fillMaxWidth(),
                        horizontalArrangement = Arrangement.SpaceBetween,
                    ) {
                        CountStat("Convertíveis", report.convertibleFeatures.size, EmeraldBright)
                        CountStat("Parciais", report.partialFeatures.size, AmberWarning)
                        CountStat("Incompatíveis", report.incompatibleFeatures.size, CrimsonError)
                    }
                }
            }

            // Dependencies
            if (report.dependencies.isNotEmpty()) {
                item {
                    WorkshopPanel(modifier = Modifier.fillMaxWidth()) {
                        Text(
                            text = "Dependências Identificadas (${report.dependencies.size})",
                            style = MaterialTheme.typography.titleSmall,
                        )
                        Spacer(modifier = Modifier.height(6.dp))
                        report.dependencies.forEach { dep ->
                            Row(
                                modifier = Modifier
                                    .fillMaxWidth()
                                    .padding(vertical = 3.dp),
                                horizontalArrangement = Arrangement.SpaceBetween,
                            ) {
                                Text(
                                    text = "${dep.modId} (${dep.versionRange})",
                                    style = MaterialTheme.typography.labelMedium,
                                )
                                Text(
                                    text = if (dep.mandatory) "Obrigatória" else "Opcional",
                                    style = MaterialTheme.typography.labelSmall,
                                    color = if (dep.mandatory) AmberWarning else TextMuted,
                                )
                            }
                        }
                    }
                }
            }

            // Filter Chips
            item {
                Row(
                    modifier = Modifier.fillMaxWidth(),
                    horizontalArrangement = Arrangement.spacedBy(8.dp),
                ) {
                    val tabs = listOf(
                        "Todos (${report.features.size})",
                        "Convertíveis (${report.convertibleFeatures.size})",
                        "Parciais (${report.partialFeatures.size})",
                        "Incompat. (${report.incompatibleFeatures.size})",
                    )
                    tabs.forEachIndexed { idx, label ->
                        FilterChip(
                            selected = selectedTab == idx,
                            onClick = { selectedTab = idx },
                            label = {
                                Text(
                                    text = label,
                                    style = MaterialTheme.typography.labelSmall,
                                )
                            },
                            colors = FilterChipDefaults.filterChipColors(
                                selectedContainerColor = EmeraldContainer,
                                selectedLabelColor = EmeraldBright,
                            ),
                            modifier = Modifier.weight(1f),
                        )
                    }
                }
            }

            items(filteredFeatures, key = { it.id }) { feature ->
                FeatureDetailCard(feature = feature)
            }

            // Conversion Strategy Options
            item {
                WorkshopPanel(modifier = Modifier.fillMaxWidth()) {
                    Text(
                        text = "Opções de Reconstrução",
                        style = MaterialTheme.typography.titleSmall,
                    )
                    Spacer(modifier = Modifier.height(8.dp))
                    Row(
                        modifier = Modifier.fillMaxWidth(),
                        horizontalArrangement = Arrangement.SpaceBetween,
                        verticalAlignment = Alignment.CenterVertically,
                    ) {
                        Row(
                            modifier = Modifier.weight(1f),
                            verticalAlignment = Alignment.CenterVertically,
                            horizontalArrangement = Arrangement.spacedBy(8.dp),
                        ) {
                            Icon(Icons.Filled.AutoAwesome, null, tint = CyanScript, modifier = Modifier.size(18.dp))
                            Column {
                                Text("Assistência de IA (Gemini)", style = MaterialTheme.typography.bodyMedium)
                                Text(
                                    "Interpreta bytecode Java e sugere Script API",
                                    style = MaterialTheme.typography.labelSmall,
                                    color = TextMuted,
                                )
                            }
                        }
                        Switch(checked = useAi, onCheckedChange = { useAi = it })
                    }
                    Spacer(modifier = Modifier.height(6.dp))
                    Row(
                        modifier = Modifier.fillMaxWidth(),
                        horizontalArrangement = Arrangement.SpaceBetween,
                        verticalAlignment = Alignment.CenterVertically,
                    ) {
                        Row(
                            modifier = Modifier.weight(1f),
                            verticalAlignment = Alignment.CenterVertically,
                            horizontalArrangement = Arrangement.spacedBy(8.dp),
                        ) {
                            Icon(Icons.Filled.Code, null, tint = EmeraldPrimary, modifier = Modifier.size(18.dp))
                            Column {
                                Text("Gerar Script API (@minecraft/server)", style = MaterialTheme.typography.bodyMedium)
                                Text(
                                    "Reconstruir habilidades, cultivos e ticks",
                                    style = MaterialTheme.typography.labelSmall,
                                    color = TextMuted,
                                )
                            }
                        }
                        Switch(checked = useScriptApi, onCheckedChange = { useScriptApi = it })
                    }
                }
            }

            item {
                Button(
                    onClick = {
                        onStartConversion(
                            settings.toConversionConfig().copy(
                                useAiReconstruction = useAi,
                                enableScriptApi = useScriptApi,
                            )
                        )
                    },
                    modifier = Modifier
                        .fillMaxWidth()
                        .height(52.dp)
                        .testTag("start_conversion_button"),
                    shape = RoundedCornerShape(12.dp),
                    colors = ButtonDefaults.buttonColors(
                        containerColor = EmeraldPrimary,
                        contentColor = EmeraldDark,
                    ),
                ) {
                    Icon(Icons.Filled.Build, null, modifier = Modifier.size(20.dp))
                    Spacer(modifier = Modifier.size(8.dp))
                    Text(
                        text = "CONVERTER PARA BEDROCK",
                        style = MaterialTheme.typography.labelLarge.copy(fontWeight = FontWeight.Bold),
                    )
                }
            }
        }
    }
}

@Composable
private fun CountStat(label: String, count: Int, color: androidx.compose.ui.graphics.Color) {
    Column(horizontalAlignment = Alignment.CenterHorizontally) {
        Text(text = count.toString(), style = MaterialTheme.typography.titleLarge, color = color)
        Text(text = label, style = MaterialTheme.typography.labelSmall, color = TextMuted)
    }
}

@Composable
private fun FeatureDetailCard(feature: AnalyzedFeature) {
    val borderColor = when (feature.status) {
        ConvertibilityStatus.CONVERTIBLE -> EmeraldPrimary.copy(alpha = 0.25f)
        ConvertibilityStatus.PARTIALLY_CONVERTIBLE -> AmberWarning.copy(alpha = 0.35f)
        ConvertibilityStatus.INCOMPATIBLE -> CrimsonError.copy(alpha = 0.35f)
    }
    WorkshopPanel(modifier = Modifier.fillMaxWidth(), borderColor = borderColor) {
        Row(
            modifier = Modifier.fillMaxWidth(),
            horizontalArrangement = Arrangement.SpaceBetween,
            verticalAlignment = Alignment.CenterVertically,
        ) {
            Text(
                text = feature.name,
                style = MaterialTheme.typography.titleSmall,
                modifier = Modifier.weight(1f),
            )
            StatusPill(status = feature.status)
        }
        Spacer(modifier = Modifier.height(6.dp))
        Text(
            text = "Origem: ${feature.sourcePath}",
            style = MaterialTheme.typography.labelSmall,
            color = TextMuted,
        )
        Text(
            text = "Destino Bedrock: ${feature.bedrockTarget}",
            style = MaterialTheme.typography.labelSmall,
            color = CyanScript,
        )
        Spacer(modifier = Modifier.height(4.dp))
        Text(
            text = feature.explanation,
            style = MaterialTheme.typography.bodySmall,
            color = TextSecondary,
        )
        if (!feature.alternativeSuggestion.isNullOrBlank()) {
            Spacer(modifier = Modifier.height(4.dp))
            Text(
                text = "Alternativa: ${feature.alternativeSuggestion}",
                style = MaterialTheme.typography.labelSmall,
                color = EmeraldBright,
            )
        }
    }
}
