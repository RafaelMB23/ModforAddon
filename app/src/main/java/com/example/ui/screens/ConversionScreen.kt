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
import androidx.compose.material3.Button
import androidx.compose.material3.ButtonDefaults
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
import com.example.ui.components.WorkshopPanel
import com.example.ui.theme.CrimsonError
import com.example.ui.theme.CyanScript
import com.example.ui.theme.EmeraldBright
import com.example.ui.theme.EmeraldDark
import com.example.ui.theme.EmeraldPrimary
import com.example.ui.theme.ObsidianBg
import com.example.ui.theme.TextMuted
import com.example.ui.theme.TextSecondary
import com.example.ui.viewmodel.ConversionUiState

@Composable
fun ConversionScreen(
    conversionState: ConversionUiState,
    onCancel: () -> Unit,
    onRetry: () -> Unit,
    onBackToReport: () -> Unit,
    modifier: Modifier = Modifier,
) {
    BackHandler {
        if (conversionState is ConversionUiState.Running) {
            onCancel()
        } else {
            onBackToReport()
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
                    text = "Motor de Conversão Bedrock",
                    style = MaterialTheme.typography.headlineMedium,
                )
            }

            when (conversionState) {
                is ConversionUiState.Running -> {
                    val prog = conversionState.progress
                    item {
                        WorkshopPanel(modifier = Modifier.fillMaxWidth()) {
                            Row(
                                modifier = Modifier.fillMaxWidth(),
                                horizontalArrangement = Arrangement.SpaceBetween,
                                verticalAlignment = Alignment.CenterVertically,
                            ) {
                                Text(
                                    text = prog.currentPhase,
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
                                text = "Processando: ${prog.currentFile}",
                                style = MaterialTheme.typography.labelSmall,
                                color = CyanScript,
                            )
                            Spacer(modifier = Modifier.height(10.dp))
                            Row(
                                modifier = Modifier.fillMaxWidth(),
                                horizontalArrangement = Arrangement.SpaceBetween,
                            ) {
                                Text(
                                    text = "Convertidos: ${prog.convertedCount}",
                                    style = MaterialTheme.typography.labelMedium,
                                    color = EmeraldBright,
                                )
                                Text(
                                    text = "Erros/Avisos: ${prog.errorCount}",
                                    style = MaterialTheme.typography.labelMedium,
                                    color = if (prog.errorCount > 0) CrimsonError else TextMuted,
                                )
                            }
                        }
                    }

                    if (prog.convertedComponents.isNotEmpty()) {
                        item {
                            WorkshopPanel(modifier = Modifier.fillMaxWidth()) {
                                Text(
                                    text = "Componentes Gerados Recentemente",
                                    style = MaterialTheme.typography.titleSmall,
                                )
                                Spacer(modifier = Modifier.height(6.dp))
                                prog.convertedComponents.takeLast(8).reversed().forEach { itemPath ->
                                    Row(
                                        verticalAlignment = Alignment.CenterVertically,
                                        horizontalArrangement = Arrangement.spacedBy(6.dp),
                                    ) {
                                        Icon(
                                            imageVector = Icons.Filled.CheckCircle,
                                            contentDescription = null,
                                            tint = EmeraldPrimary,
                                            modifier = Modifier.size(14.dp),
                                        )
                                        Text(
                                            text = itemPath,
                                            style = MaterialTheme.typography.labelSmall,
                                            color = TextSecondary,
                                        )
                                    }
                                }
                            }
                        }
                    }

                    if (prog.errors.isNotEmpty()) {
                        item {
                            WorkshopPanel(
                                modifier = Modifier.fillMaxWidth(),
                                borderColor = CrimsonError.copy(alpha = 0.5f),
                            ) {
                                Text(
                                    text = "Ocorrências Registradas",
                                    style = MaterialTheme.typography.titleSmall,
                                    color = CrimsonError,
                                )
                                Spacer(modifier = Modifier.height(6.dp))
                                prog.errors.forEach { err ->
                                    Text(
                                        text = "• $err",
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
                                .testTag("cancel_conversion_button"),
                            shape = RoundedCornerShape(12.dp),
                        ) {
                            Icon(Icons.Filled.Cancel, null, tint = CrimsonError, modifier = Modifier.size(18.dp))
                            Spacer(modifier = Modifier.size(8.dp))
                            Text(
                                text = "CANCELAR OPERAÇÃO",
                                color = CrimsonError,
                                style = MaterialTheme.typography.labelLarge,
                            )
                        }
                    }
                }

                is ConversionUiState.Cancelled -> {
                    item {
                        WorkshopPanel(modifier = Modifier.fillMaxWidth()) {
                            Text(
                                text = "Conversão Cancelada",
                                style = MaterialTheme.typography.titleMedium,
                            )
                            Spacer(modifier = Modifier.height(6.dp))
                            Text(
                                text = "A geração do Add-on foi interrompida pelo usuário.",
                                style = MaterialTheme.typography.bodySmall,
                                color = TextSecondary,
                            )
                            Spacer(modifier = Modifier.height(12.dp))
                            Row(horizontalArrangement = Arrangement.spacedBy(10.dp)) {
                                OutlinedButton(
                                    onClick = onBackToReport,
                                    modifier = Modifier
                                        .weight(1f)
                                        .height(48.dp),
                                ) {
                                    Text("VOLTAR AO RELATÓRIO")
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
                                    Text("REINICIAR")
                                }
                            }
                        }
                    }
                }

                is ConversionUiState.Error -> {
                    item {
                        WorkshopPanel(
                            modifier = Modifier.fillMaxWidth(),
                            borderColor = CrimsonError.copy(alpha = 0.6f),
                        ) {
                            Row(
                                verticalAlignment = Alignment.CenterVertically,
                                horizontalArrangement = Arrangement.spacedBy(8.dp),
                            ) {
                                Icon(Icons.Filled.ErrorOutline, null, tint = CrimsonError, modifier = Modifier.size(22.dp))
                                Text(
                                    text = "Erro na Conversão",
                                    style = MaterialTheme.typography.titleMedium,
                                    color = CrimsonError,
                                )
                            }
                            Spacer(modifier = Modifier.height(8.dp))
                            Text(
                                text = conversionState.message,
                                style = MaterialTheme.typography.bodySmall,
                                color = TextSecondary,
                            )
                            Spacer(modifier = Modifier.height(12.dp))
                            Row(horizontalArrangement = Arrangement.spacedBy(10.dp)) {
                                OutlinedButton(onClick = onBackToReport, modifier = Modifier.weight(1f).height(48.dp)) {
                                    Text("VOLTAR")
                                }
                                Button(
                                    onClick = onRetry,
                                    modifier = Modifier.weight(1f).height(48.dp),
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

                else -> Unit
            }
        }
    }
}
