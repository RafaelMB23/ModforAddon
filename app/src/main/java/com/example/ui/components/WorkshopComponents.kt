package com.example.ui.components

import androidx.compose.foundation.BorderStroke
import androidx.compose.foundation.background
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.BoxScope
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.ColumnScope
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.size
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.material.icons.Icons
import androidx.compose.material.icons.filled.CheckCircle
import androidx.compose.material.icons.filled.Error
import androidx.compose.material.icons.filled.Warning
import androidx.compose.material3.Icon
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.Surface
import androidx.compose.material3.Text
import androidx.compose.runtime.Composable
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.drawBehind
import androidx.compose.ui.geometry.Offset
import androidx.compose.ui.graphics.Brush
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.unit.dp
import com.example.domain.model.CompatibilityRating
import com.example.domain.model.ConvertibilityStatus
import com.example.ui.theme.AmberContainer
import com.example.ui.theme.AmberWarning
import com.example.ui.theme.BasaltSurface
import com.example.ui.theme.CrimsonContainer
import com.example.ui.theme.CrimsonError
import com.example.ui.theme.EmeraldBright
import com.example.ui.theme.EmeraldContainer
import com.example.ui.theme.EmeraldPrimary
import com.example.ui.theme.GridStroke
import com.example.ui.theme.ObsidianBg
import com.example.ui.theme.SlateCard
import java.text.SimpleDateFormat
import java.util.Date
import java.util.Locale

@Composable
fun VoxelWorkshopBackground(
    modifier: Modifier = Modifier,
    content: @Composable BoxScope.() -> Unit,
) {
    Box(
        modifier = modifier
            .fillMaxSize()
            .background(
                Brush.verticalGradient(
                    colors = listOf(ObsidianBg, BasaltSurface, ObsidianBg),
                )
            )
            .drawBehind {
                val step = 32.dp.toPx()
                val lineColor = Color(0xFF17261E)
                var x = 0f
                while (x < size.width) {
                    drawLine(
                        color = lineColor,
                        start = Offset(x, 0f),
                        end = Offset(x, size.height),
                        strokeWidth = 1f,
                    )
                    x += step
                }
                var y = 0f
                while (y < size.height) {
                    drawLine(
                        color = lineColor,
                        start = Offset(0f, y),
                        end = Offset(size.width, y),
                        strokeWidth = 1f,
                    )
                    y += step
                }
                drawCircle(
                    brush = Brush.radialGradient(
                        colors = listOf(Color(0x1C22C55E), Color.Transparent),
                        center = Offset(size.width * 0.85f, size.height * 0.1f),
                        radius = size.width * 0.7f,
                    ),
                    center = Offset(size.width * 0.85f, size.height * 0.1f),
                    radius = size.width * 0.7f,
                )
            },
        content = content,
    )
}

@Composable
fun WorkshopPanel(
    modifier: Modifier = Modifier,
    borderColor: Color = GridStroke,
    containerColor: Color = SlateCard,
    content: @Composable ColumnScope.() -> Unit,
) {
    Surface(
        modifier = modifier,
        shape = RoundedCornerShape(14.dp),
        color = containerColor,
        border = BorderStroke(1.dp, borderColor),
        tonalElevation = 2.dp,
    ) {
        Column(
            modifier = Modifier.padding(16.dp),
            content = content,
        )
    }
}

@Composable
fun CompatibilityBadge(
    rating: CompatibilityRating,
    percent: Int? = null,
    modifier: Modifier = Modifier,
) {
    val (bg, fg, icon) = when (rating) {
        CompatibilityRating.HIGH -> Triple(EmeraldContainer, EmeraldBright, Icons.Filled.CheckCircle)
        CompatibilityRating.PARTIAL -> Triple(AmberContainer, AmberWarning, Icons.Filled.Warning)
        CompatibilityRating.LOW -> Triple(CrimsonContainer, CrimsonError, Icons.Filled.Error)
    }
    CompatibilityBadgeRaw(
        label = if (percent != null) "${rating.label} ($percent%)" else rating.label,
        bg = bg,
        fg = fg,
        icon = icon,
        modifier = modifier,
    )
}

@Composable
fun CompatibilityBadgeFromLabel(
    ratingLabel: String,
    percent: Int,
    modifier: Modifier = Modifier,
) {
    val rating = CompatibilityRating.entries.firstOrNull { it.label == ratingLabel }
        ?: CompatibilityRating.PARTIAL
    CompatibilityBadge(rating = rating, percent = percent, modifier = modifier)
}

@Composable
fun StatusPill(
    status: ConvertibilityStatus,
    modifier: Modifier = Modifier,
) {
    val (bg, fg) = when (status) {
        ConvertibilityStatus.CONVERTIBLE -> EmeraldContainer to EmeraldBright
        ConvertibilityStatus.PARTIALLY_CONVERTIBLE -> AmberContainer to AmberWarning
        ConvertibilityStatus.INCOMPATIBLE -> CrimsonContainer to CrimsonError
    }
    Surface(
        modifier = modifier,
        shape = RoundedCornerShape(8.dp),
        color = bg,
        border = BorderStroke(1.dp, fg.copy(alpha = 0.35f)),
    ) {
        Text(
            text = status.label,
            style = MaterialTheme.typography.labelSmall.copy(fontWeight = FontWeight.SemiBold),
            color = fg,
            modifier = Modifier.padding(horizontal = 8.dp, vertical = 4.dp),
        )
    }
}

@Composable
private fun CompatibilityBadgeRaw(
    label: String,
    bg: Color,
    fg: Color,
    icon: androidx.compose.ui.graphics.vector.ImageVector,
    modifier: Modifier = Modifier,
) {
    Surface(
        modifier = modifier,
        shape = RoundedCornerShape(10.dp),
        color = bg,
        border = BorderStroke(1.dp, fg.copy(alpha = 0.4f)),
    ) {
        Row(
            modifier = Modifier.padding(horizontal = 10.dp, vertical = 5.dp),
            verticalAlignment = Alignment.CenterVertically,
            horizontalArrangement = Arrangement.spacedBy(6.dp),
        ) {
            Icon(
                imageVector = icon,
                contentDescription = null,
                tint = fg,
                modifier = Modifier.size(15.dp),
            )
            Text(
                text = label,
                style = MaterialTheme.typography.labelSmall.copy(fontWeight = FontWeight.SemiBold),
                color = fg,
            )
        }
    }
}

object FormatUtils {
    fun formatBytes(bytes: Long): String {
        if (bytes < 1024L) return "$bytes B"
        val kb = bytes / 1024.0
        if (kb < 1024.0) return String.format(Locale.US, "%.1f KB", kb)
        val mb = kb / 1024.0
        return String.format(Locale.US, "%.2f MB", mb)
    }

    fun formatDate(epochMs: Long): String {
        val sdf = SimpleDateFormat("dd/MM/yyyy HH:mm", Locale.getDefault())
        return sdf.format(Date(epochMs))
    }
}
