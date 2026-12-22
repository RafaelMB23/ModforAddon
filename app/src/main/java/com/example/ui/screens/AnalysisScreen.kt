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
import androidx.compose.foundation.layout.size
import androidx.compose.foundation.layout.widthIn
import androidx.compose.foundation.lazy.LazyColumn
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.material.icons.Icons
import androidx.compose.material.icons.filled.Cancel
import androidx.compose.material.icons.filled.CheckCircle
import androidx.compose.material.icons.filled.ErrorOutline
import androidx.compose.material.icons.filled.RadioButtonUnchecked
import androidx.compose.material3.Button
import androidx.compose.material3.ButtonDefaults
import androidx.compose.material3.CircularProgressIndicator
import androidx.compose.material3.Icon
import androidx.compose.material3.LinearProgressIndicator
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.OutlinedButton
import androidx.compose.material3.Text
import androidx.compose.runtime.Composable
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.clip
import androidx.compose.ui.platform.testTag
import androidx.compose.ui.unit.dp
import com.example.domain.model.AnalysisStage
import com.example.ui.components.WorkshopPanel
import com.example.ui.theme.CrimsonError
import com.example.ui.theme.EmeraldBright
import com.example.ui.theme.EmeraldDark
import com.example.ui.theme.EmeraldPrimary
import com.example.ui.theme.ObsidianBg
import com.example.ui.theme.TextMuted
import com.example.ui.theme.TextSecondary
import com.example.ui.viewmodel.AnalysisUiState

@Composable
fun AnalysisScreen(
    analysisState: AnalysisUiState,
    onCancel: () -> Unit,
    onRetry: () -> Unit,
    onBackToImport: () -> Unit,
    modifier: Modifier = Modifier,
) {
    BackHandler {
        if (analysisState is AnalysisUiState.Running) {
            onCancel()
        } else {
            onBackToImport()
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
            verticalArrangement = Arrangement.spacedBy(16.dp),
        ) {
            item {
                Text(
                    text = "Análise Inteligente do Mod",
                    style = MaterialTheme.typography.headlineMedium,
                )
            }

            when (analysisState) {
                is AnalysisUiState.Running -> {
                    val prog = analysisState.progress
                    item {
                        WorkshopPanel(modifier = Modifier.fillMaxWidth()) {
                            Row(
                                modifier = Modifier.fillMaxWidth(),
                                horizontalArrangement = Arrangement.SpaceBetween,
                                verticalAlignment = Alignment.CenterVertically,
                            ) {
                                Text(
                                    text = prog.stage.label,
                                    style = MaterialTheme.typography.titleMedium,
                                    color = EmeraldBright,
                                )
                                Text(
                                    text = "${(prog.progressFraction * 100).toInt()}%",
                                    style = MaterialTheme.typography.labelLarge,
                                    color = EmeraldBright,
                                )
                            }
                            Spacer(modifier = Modifier.height(10.dp))
                            LinearProgressIndicator(
                                progress = { prog.progressFraction },
                                modifier = Modifier
                                    .fillMaxWidth()
                                    .height(8.dp)
                                    .clip(RoundedCornerShape(4.dp)),
                                color = EmeraldPrimary,
                                trackColor = ObsidianBg,
                            )
                            Spacer(modifier = Modifier.height(8.dp))
                            Text(
                                text = prog.currentDetail,
                                style = MaterialTheme.typography.labelSmall,
                                color = TextSecondary,
                            )
                        }
                    }

                    item {
                        WorkshopPanel(modifier = Modifier.fillMaxWidth()) {
                            Text(
                                text = "Etapas do Pipeline",
                                style = MaterialTheme.typography.titleSmall,
                            )
                            Spacer(modifier = Modifier.height(10.dp))
                            AnalysisStage.entries.forEach { stage ->
                                val completed = stage.stepIndex < prog.stage.stepIndex ||
                                    (stage.stepIndex == 6 && prog.progressFraction >= 1f)
                                val active = stage.stepIndex == prog.stage.stepIndex && !completed
                                Row(
                                    modifier = Modifier
                                        .fillMaxWidth()
                                        .height(34.dp),
                                    verticalAlignment = Alignment.CenterVertically,
                                    horizontalArrangement = Arrangement.spacedBy(10.dp),
                                ) {
                                    when {
                                        completed -> Icon(
                                            imageVector = Icons.Filled.CheckCircle,
                                            contentDescription = "Concluída",
                                            tint = EmeraldPrimary,
                                            modifier = Modifier.size(18.dp),
                                        )
                                        active -> CircularProgressIndicator(
                                            modifier = Modifier.size(18.dp),
                                            strokeWidth = 2.dp,
                                            color = EmeraldBright,
                                        )
                                        else -> Icon(
                                            imageVector = Icons.Filled.RadioButtonUnchecked,
                                            contentDescription = "Pendente",
                                            tint = TextMuted,
                                            modifier = Modifier.size(18.dp),
                                        )
                                    }
                                    Text(
                                        text = "${stage.stepIndex}. ${stage.label}",
                                        style = MaterialTheme.typography.bodyMedium,
                                        color = when {
                                            completed -> EmeraldBright
                                            active -> MaterialTheme.colorScheme.onSurface
                                            else -> TextMuted
                                        },
                                    )
                                }
                            }
                        }
                    }

                    if (prog.logs.isNotEmpty()) {
                        item {
                            WorkshopPanel(modifier = Modifier.fillMaxWidth()) {
                                Text(
                                    text = "Log de Inspeção",
                                    style = MaterialTheme.typography.titleSmall,
                                )
                                Spacer(modifier = Modifier.height(8.dp))
                                prog.logs.takeLast(8).forEach { line ->
                                    Text(
                                        text = line,
                                        style = MaterialTheme.typography.labelSmall,
                                        color = TextSecondary,
                                    )
                                }
                            }
                        }
                    }

                    item {
                        OutlinedButton(
                            onClick = onCancel,
                            modifier = Modifier
                                .fillMaxWidth()
                                .height(48.dp)
                                .testTag("cancel_analysis_button"),
                            shape = RoundedCornerShape(12.dp),
                        ) {
                            Icon(
                                imageVector = Icons.Filled.Cancel,
                                contentDescription = null,
                                tint = CrimsonError,
                                modifier = Modifier.size(18.dp),
                            )
                            Spacer(modifier = Modifier.size(8.dp))
                            Text(
                                text = "CANCELAR ANÁLISE",
                                color = CrimsonError,
                                style = MaterialTheme.typography.labelLarge,
                            )
                        }
                    }
                }

                is AnalysisUiState.Error -> {
                    item {
                        WorkshopPanel(
                            modifier = Modifier.fillMaxWidth(),
                            borderColor = CrimsonError.copy(alpha = 0.6f),
                        ) {
                            Row(
                                verticalAlignment = Alignment.CenterVertically,
                                horizontalArrangement = Arrangement.spacedBy(10.dp),
                            ) {
                                Icon(
                                    imageVector = Icons.Filled.ErrorOutline,
                                    contentDescription = "Erro",
                                    tint = CrimsonError,
                                    modifier = Modifier.size(24.dp),
                                )
                                Text(
                                    text = "Falha na Análise",
                                    style = MaterialTheme.typography.titleMedium,
                                    color = CrimsonError,
                                )
                            }
                            Spacer(modifier = Modifier.height(8.dp))
                            Text(
                                text = analysisState.message,
                                style = MaterialTheme.typography.bodyMedium,
                                color = TextSecondary,
                            )
                            Spacer(modifier = Modifier.height(14.dp))
                            Row(horizontalArrangement = Arrangement.spacedBy(10.dp)) {
                                OutlinedButton(
                                    onClick = onBackToImport,
                                    modifier = Modifier
                                        .weight(1f)
                                        .height(48.dp),
                                ) {
                                    Text("VOLTAR")
                                }
                                Button(
                                    onClick = onRetry,
                                    modifier = Modifier
                                        .weight(1f)
                                        .height(48.dp),
                                    colors = ButtonDefaults.buttonColors(
                                        containerColor = EmeraldPrimary,
                                        contentColor = EmeraldDark,
                                    ),
                                ) {
                                    Text("TENTAR NOVAMENTE")
                                }
                            }
                        }
                    }
                }

                else -> {
                    item {
                        WorkshopPanel(modifier = Modifier.fillMaxWidth()) {
                            Text(
                                text = "Preparando análise...",
                                style = MaterialTheme.typography.bodyMedium,
                                color = TextSecondary,
                            )
                        }
                    }
                }
            }
        }
    }
}
