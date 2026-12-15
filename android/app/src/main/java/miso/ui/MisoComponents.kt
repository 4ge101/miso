package miso.ui

import androidx.compose.foundation.BorderStroke
import androidx.compose.foundation.Canvas
import androidx.compose.foundation.background
import androidx.compose.foundation.border
import androidx.compose.foundation.clickable
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.ColumnScope
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.Spacer
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.height
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.size
import androidx.compose.foundation.layout.width
import androidx.compose.foundation.shape.CircleShape
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.material3.HorizontalDivider
import androidx.compose.material3.Icon
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.Surface
import androidx.compose.material3.Text
import androidx.compose.runtime.Composable
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.clip
import androidx.compose.ui.geometry.Offset
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.graphics.StrokeCap
import androidx.compose.ui.graphics.drawscope.Stroke
import androidx.compose.ui.graphics.vector.ImageVector
import androidx.compose.ui.semantics.Role
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.text.style.TextOverflow
import androidx.compose.ui.unit.Dp
import androidx.compose.ui.unit.dp
import java.text.DateFormat
import java.text.SimpleDateFormat
import java.util.Calendar
import java.util.Date
import java.util.Locale

@Composable
fun MisoMark(
    modifier: Modifier = Modifier
) {
    val colors = MaterialTheme.miso
    Canvas(modifier = modifier) {
        val w = size.width
        val h = size.height
        val stroke = w * 0.085f
        drawCircle(
            color = colors.border,
            radius = w * 0.48f,
            style = Stroke(width = w * 0.025f)
        )
        drawLine(
            color = colors.textPrimary,
            start = Offset(w * 0.22f, h * 0.72f),
            end = Offset(w * 0.22f, h * 0.34f),
            strokeWidth = stroke,
            cap = StrokeCap.Round
        )
        drawLine(
            color = colors.textPrimary,
            start = Offset(w * 0.22f, h * 0.34f),
            end = Offset(w * 0.50f, h * 0.56f),
            strokeWidth = stroke,
            cap = StrokeCap.Round
        )
        drawLine(
            color = colors.textPrimary,
            start = Offset(w * 0.50f, h * 0.56f),
            end = Offset(w * 0.78f, h * 0.34f),
            strokeWidth = stroke,
            cap = StrokeCap.Round
        )
        drawLine(
            color = colors.textPrimary,
            start = Offset(w * 0.78f, h * 0.34f),
            end = Offset(w * 0.78f, h * 0.72f),
            strokeWidth = stroke,
            cap = StrokeCap.Round
        )
        drawCircle(
            color = colors.accent,
            radius = w * 0.065f,
            center = Offset(w * 0.50f, h * 0.22f)
        )
    }
}

@Composable
fun MisoAvatar(
    label: String,
    modifier: Modifier = Modifier,
    size: Dp = 44.dp,
    isAccent: Boolean = false,
    showConnectedDot: Boolean = false,
    selected: Boolean = false
) {
    val colors = MaterialTheme.miso
    val initial = label.trim().firstOrNull()?.uppercase() ?: "M"
    val bgColor = when {
        selected -> colors.accent
        isAccent -> colors.accentSurface
        else -> colors.surfaceSecondary
    }
    val fgColor = when {
        selected -> colors.onAccent
        isAccent -> colors.onAccentSurface
        else -> colors.textPrimary
    }

    Box(modifier = modifier.size(size)) {
        Box(
            modifier = Modifier
                .size(size)
                .clip(CircleShape)
                .background(bgColor)
                .border(0.75.dp, colors.border.copy(alpha = 0.7f), CircleShape),
            contentAlignment = Alignment.Center
        ) {
            Text(
                text = initial,
                style = MaterialTheme.typography.titleMedium.copy(fontWeight = FontWeight.Medium),
                color = fgColor
            )
        }
        if (showConnectedDot && !selected) {
            Box(
                modifier = Modifier
                    .align(Alignment.BottomEnd)
                    .size(12.dp)
                    .clip(CircleShape)
                    .background(colors.background)
                    .padding(2.dp)
                    .clip(CircleShape)
                    .background(colors.positive)
            )
        }
    }
}

@Composable
fun MisoHairline(
    modifier: Modifier = Modifier,
    startIndent: Dp = 0.dp
) {
    HorizontalDivider(
        modifier = modifier.padding(start = startIndent),
        thickness = 0.6.dp,
        color = MaterialTheme.miso.divider
    )
}

@Composable
fun MisoSectionHeader(
    title: String,
    modifier: Modifier = Modifier,
    trailing: (@Composable () -> Unit)? = null
) {
    Row(
        modifier = modifier
            .fillMaxWidth()
            .padding(horizontal = 4.dp, vertical = 6.dp),
        horizontalArrangement = Arrangement.SpaceBetween,
        verticalAlignment = Alignment.CenterVertically
    ) {
        Text(
            text = title.uppercase(Locale.US),
            style = MaterialTheme.typography.labelMedium,
            color = MaterialTheme.miso.textSecondary
        )
        trailing?.invoke()
    }
}

@Composable
fun MisoGroupedSurface(
    modifier: Modifier = Modifier,
    content: @Composable ColumnScope.() -> Unit
) {
    val colors = MaterialTheme.miso
    Surface(
        modifier = modifier.fillMaxWidth(),
        color = colors.surface,
        shape = RoundedCornerShape(16.dp),
        border = BorderStroke(0.75.dp, colors.border),
        tonalElevation = 0.dp,
        shadowElevation = 0.dp
    ) {
        Column(content = content)
    }
}

@Composable
fun MisoSheetActionRow(
    icon: ImageVector,
    label: String,
    onClick: () -> Unit,
    modifier: Modifier = Modifier,
    subtitle: String? = null,
    destructive: Boolean = false,
    enabled: Boolean = true,
    trailingText: String? = null
) {
    val colors = MaterialTheme.miso
    val contentTint = when {
        !enabled -> colors.textTertiary
        destructive -> colors.destructive
        else -> colors.textPrimary
    }
    Row(
        modifier = modifier
            .fillMaxWidth()
            .clickable(enabled = enabled, role = Role.Button, onClick = onClick)
            .padding(horizontal = 20.dp, vertical = 14.dp),
        verticalAlignment = Alignment.CenterVertically
    ) {
        Icon(
            imageVector = icon,
            contentDescription = null,
            tint = if (destructive) colors.destructive else if (enabled) colors.textSecondary else colors.textTertiary,
            modifier = Modifier.size(21.dp)
        )
        Spacer(modifier = Modifier.width(16.dp))
        Column(modifier = Modifier.weight(1f)) {
            Text(
                text = label,
                style = MaterialTheme.typography.titleMedium,
                color = contentTint,
                maxLines = 1,
                overflow = TextOverflow.Ellipsis
            )
            if (subtitle != null) {
                Spacer(modifier = Modifier.height(2.dp))
                Text(
                    text = subtitle,
                    style = MaterialTheme.typography.bodySmall,
                    color = colors.textSecondary,
                    maxLines = 2,
                    overflow = TextOverflow.Ellipsis
                )
            }
        }
        if (trailingText != null) {
            Spacer(modifier = Modifier.width(12.dp))
            Text(
                text = trailingText,
                style = MaterialTheme.typography.bodySmall,
                color = colors.textSecondary
            )
        }
    }
}

@Composable
fun MisoStatusPill(
    label: String,
    dotColor: Color,
    modifier: Modifier = Modifier,
    backgroundColor: Color = MaterialTheme.miso.surfaceSecondary,
    textColor: Color = MaterialTheme.miso.textSecondary
) {
    Row(
        modifier = modifier
            .clip(CircleShape)
            .background(backgroundColor)
            .padding(horizontal = 10.dp, vertical = 5.dp),
        verticalAlignment = Alignment.CenterVertically,
        horizontalArrangement = Arrangement.spacedBy(6.dp)
    ) {
        Box(
            modifier = Modifier
                .size(6.dp)
                .clip(CircleShape)
                .background(dotColor)
        )
        Text(
            text = label,
            style = MaterialTheme.typography.labelMedium,
            color = textColor,
            maxLines = 1
        )
    }
}

fun formatTimestamp(epochSecs: Long): String {
    if (epochSecs <= 0L) return ""
    val msgDate = Date(epochSecs * 1000L)
    val nowCal = Calendar.getInstance()
    val msgCal = Calendar.getInstance().apply { time = msgDate }
    return when {
        nowCal.get(Calendar.YEAR) == msgCal.get(Calendar.YEAR) &&
            nowCal.get(Calendar.DAY_OF_YEAR) == msgCal.get(Calendar.DAY_OF_YEAR) -> {
            DateFormat.getTimeInstance(DateFormat.SHORT).format(msgDate)
        }
        nowCal.get(Calendar.YEAR) == msgCal.get(Calendar.YEAR) &&
            nowCal.get(Calendar.DAY_OF_YEAR) - msgCal.get(Calendar.DAY_OF_YEAR) == 1 -> {
            "Yesterday"
        }
        nowCal.get(Calendar.YEAR) == msgCal.get(Calendar.YEAR) -> {
            SimpleDateFormat("MMM d", Locale.getDefault()).format(msgDate)
        }
        else -> {
            SimpleDateFormat("MM/dd/yy", Locale.getDefault()).format(msgDate)
        }
    }
}

fun formatMessageTime(epochSecs: Long): String {
    if (epochSecs <= 0L) return ""
    return DateFormat.getTimeInstance(DateFormat.SHORT).format(Date(epochSecs * 1000L))
}

fun formatDisappearingDuration(secs: Long): String = when (secs) {
    0L -> "Off"
    60L -> "1 minute"
    300L -> "5 minutes"
    3_600L -> "1 hour"
    86_400L -> "24 hours"
    604_800L -> "7 days"
    2_592_000L -> "30 days"
    else -> when {
        secs < 3600L -> "${(secs / 60).coerceAtLeast(1)}m"
        secs < 86_400L -> "${secs / 3600}h"
        else -> "${secs / 86_400}d"
    }
}

val DisappearingOptions: List<Pair<Long, String>> = listOf(
    0L to "Off",
    60L to "1 minute",
    300L to "5 minutes",
    3_600L to "1 hour",
    86_400L to "24 hours",
    604_800L to "7 days",
    2_592_000L to "30 days"
)
