package miso.ui

import androidx.compose.animation.core.FastOutSlowInEasing
import androidx.compose.animation.core.LinearEasing
import androidx.compose.animation.core.RepeatMode
import androidx.compose.animation.core.animateFloat
import androidx.compose.animation.core.infiniteRepeatable
import androidx.compose.animation.core.rememberInfiniteTransition
import androidx.compose.animation.core.tween
import androidx.compose.foundation.Canvas
import androidx.compose.foundation.background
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
import androidx.compose.foundation.layout.statusBarsPadding
import androidx.compose.foundation.layout.width
import androidx.compose.foundation.lazy.LazyColumn
import androidx.compose.foundation.shape.CircleShape
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.material3.MaterialTheme
import androidx.compose.runtime.Composable
import androidx.compose.runtime.getValue
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.clip
import androidx.compose.ui.geometry.Offset
import androidx.compose.ui.graphics.Brush
import androidx.compose.ui.graphics.StrokeCap
import androidx.compose.ui.graphics.drawscope.Stroke
import androidx.compose.ui.unit.Dp
import androidx.compose.ui.unit.dp

/**
 * Restrained neutral shimmer brush derived from the active light or dark theme.
 * Respects reduced-motion settings by rendering a clean static tone.
 */
@Composable
fun rememberSkeletonBrush(): Brush {
    val colors = MaterialTheme.miso
    val reducedMotion = rememberReducedMotion()
    val base = if (colors.isDark) colors.surfaceSecondary else colors.surfaceSecondary
    val highlight = if (colors.isDark) {
        colors.border.copy(alpha = 0.75f)
    } else {
        colors.surface.copy(alpha = 0.92f)
    }

    if (reducedMotion) {
        return Brush.linearGradient(colors = listOf(base, base))
    }

    val transition = rememberInfiniteTransition(label = "misoSkeletonShimmer")
    val progress by transition.animateFloat(
        initialValue = -0.5f,
        targetValue = 1.5f,
        animationSpec = infiniteRepeatable(
            animation = tween(durationMillis = 1350, easing = LinearEasing),
            repeatMode = RepeatMode.Restart
        ),
        label = "shimmerOffset"
    )
    return Brush.linearGradient(
        colors = listOf(base, highlight, base),
        start = Offset(x = progress * 600f - 280f, y = 0f),
        end = Offset(x = progress * 600f + 280f, y = 120f)
    )
}

@Composable
private fun SkeletonBar(
    brush: Brush,
    widthFraction: Float = 1f,
    width: Dp? = null,
    height: Dp = 12.dp,
    radius: Dp = 6.dp
) {
    val mod = if (width != null) {
        Modifier.width(width).height(height)
    } else {
        Modifier.fillMaxWidth(widthFraction).height(height)
    }
    Box(
        modifier = mod
            .clip(RoundedCornerShape(radius))
            .background(brush)
    )
}

/**
 * Home / Chats loading skeleton preserving the exact proportions of [ConversationRow]
 * so there is zero layout shift when encrypted local storage finishes initializing.
 */
@Composable
fun ChatsHomeSkeleton(modifier: Modifier = Modifier) {
    val colors = MaterialTheme.miso
    val brush = rememberSkeletonBrush()
    val rowSpec = listOf(
        0.46f to 0.78f,
        0.38f to 0.62f,
        0.54f to 0.85f,
        0.42f to 0.70f,
        0.50f to 0.56f,
        0.36f to 0.74f,
        0.48f to 0.66f
    )

    Column(
        modifier = modifier
            .fillMaxSize()
            .background(colors.background)
            .statusBarsPadding()
    ) {
        // Collapsing header skeleton
        Column(
            modifier = Modifier
                .fillMaxWidth()
                .padding(horizontal = 20.dp, vertical = 14.dp),
            verticalArrangement = Arrangement.spacedBy(18.dp)
        ) {
            Row(
                modifier = Modifier.fillMaxWidth(),
                horizontalArrangement = Arrangement.SpaceBetween,
                verticalAlignment = Alignment.CenterVertically
            ) {
                Box(modifier = Modifier.size(28.dp).clip(CircleShape).background(brush))
                Row(horizontalArrangement = Arrangement.spacedBy(12.dp)) {
                    Box(modifier = Modifier.size(28.dp).clip(CircleShape).background(brush))
                    Box(modifier = Modifier.size(28.dp).clip(CircleShape).background(brush))
                }
            }
            SkeletonBar(brush = brush, width = 112.dp, height = 28.dp, radius = 8.dp)
            SkeletonBar(brush = brush, width = 146.dp, height = 24.dp, radius = 12.dp)
        }

        // Exact conversation row placeholders
        LazyColumn(
            modifier = Modifier.weight(1f),
            userScrollEnabled = false,
            contentPadding = PaddingValues(bottom = 104.dp)
        ) {
            items(rowSpec.size) { index ->
                val (nameFrac, previewFrac) = rowSpec[index]
                Row(
                    modifier = Modifier
                        .fillMaxWidth()
                        .padding(horizontal = 20.dp, vertical = 13.dp),
                    verticalAlignment = Alignment.CenterVertically
                ) {
                    Box(
                        modifier = Modifier
                            .size(46.dp)
                            .clip(CircleShape)
                            .background(brush)
                    )
                    Spacer(modifier = Modifier.width(14.dp))
                    Column(
                        modifier = Modifier.weight(1f),
                        verticalArrangement = Arrangement.spacedBy(8.dp)
                    ) {
                        Row(
                            modifier = Modifier.fillMaxWidth(),
                            horizontalArrangement = Arrangement.SpaceBetween,
                            verticalAlignment = Alignment.CenterVertically
                        ) {
                            SkeletonBar(brush = brush, widthFraction = nameFrac, height = 14.dp)
                            SkeletonBar(brush = brush, width = 42.dp, height = 10.dp)
                        }
                        SkeletonBar(brush = brush, widthFraction = previewFrac, height = 12.dp)
                    }
                }
                MisoHairline(startIndent = 80.dp)
            }
        }
    }
}

/**
 * Conversation message skeleton matching [MessageBubble] alignment and proportions.
 * Shown only while messages are genuinely loading from the encrypted database.
 */
@Composable
fun ChatMessagesSkeleton(modifier: Modifier = Modifier) {
    val brush = rememberSkeletonBrush()
    val bubbles = listOf(
        Triple(false, 0.68f, 54.dp),
        Triple(true, 0.56f, 44.dp),
        Triple(false, 0.74f, 68.dp),
        Triple(true, 0.48f, 42.dp),
        Triple(true, 0.66f, 56.dp),
        Triple(false, 0.52f, 44.dp)
    )
    Column(
        modifier = modifier
            .fillMaxSize()
            .padding(horizontal = 16.dp, vertical = 16.dp),
        verticalArrangement = Arrangement.spacedBy(10.dp, Alignment.Bottom)
    ) {
        bubbles.forEach { (outgoing, widthFrac, height) ->
            val shape = if (outgoing) {
                RoundedCornerShape(topStart = 18.dp, topEnd = 18.dp, bottomStart = 18.dp, bottomEnd = 5.dp)
            } else {
                RoundedCornerShape(topStart = 18.dp, topEnd = 18.dp, bottomStart = 5.dp, bottomEnd = 18.dp)
            }
            Box(
                modifier = Modifier.fillMaxWidth(),
                contentAlignment = if (outgoing) Alignment.CenterEnd else Alignment.CenterStart
            ) {
                Box(
                    modifier = Modifier
                        .fillMaxWidth(widthFrac)
                        .height(height)
                        .clip(shape)
                        .background(brush)
                )
            }
        }
    }
}

/**
 * Restrained concentric Bluetooth discovery radar indicator.
 * Animates strictly when real BLE discovery is active and Bluetooth is enabled.
 */
@Composable
fun NearbyRadarGlyph(
    active: Boolean,
    modifier: Modifier = Modifier
) {
    val colors = MaterialTheme.miso
    val reducedMotion = rememberReducedMotion()

    val ringPhase = if (active && !reducedMotion) {
        val transition = rememberInfiniteTransition(label = "nearbyRadar")
        transition.animateFloat(
            initialValue = 0f,
            targetValue = 1f,
            animationSpec = infiniteRepeatable(
                animation = tween(durationMillis = 2400, easing = FastOutSlowInEasing),
                repeatMode = RepeatMode.Restart
            ),
            label = "radarPhase"
        ).value
    } else {
        0.35f
    }

    Canvas(modifier = modifier) {
        val center = Offset(size.width / 2f, size.height / 2f)
        val maxR = size.minDimension * 0.48f
        val strokeW = size.minDimension * 0.032f

        // Static subtle reference rings
        drawCircle(
            color = colors.border.copy(alpha = 0.7f),
            radius = maxR * 0.55f,
            center = center,
            style = Stroke(width = strokeW * 0.7f)
        )
        drawCircle(
            color = colors.border.copy(alpha = 0.45f),
            radius = maxR * 0.92f,
            center = center,
            style = Stroke(width = strokeW * 0.7f)
        )

        if (active) {
            val r1 = maxR * (0.24f + 0.74f * ringPhase)
            val a1 = (1f - ringPhase).coerceIn(0f, 1f) * 0.55f
            drawCircle(
                color = colors.accent.copy(alpha = a1),
                radius = r1,
                center = center,
                style = Stroke(width = strokeW)
            )
            val p2 = (ringPhase + 0.5f) % 1f
            val r2 = maxR * (0.24f + 0.74f * p2)
            val a2 = (1f - p2).coerceIn(0f, 1f) * 0.42f
            drawCircle(
                color = colors.positive.copy(alpha = a2),
                radius = r2,
                center = center,
                style = Stroke(width = strokeW * 0.85f)
            )
        }

        // Core node dot
        drawCircle(
            color = if (active) colors.positive else colors.textTertiary,
            radius = maxR * 0.17f,
            center = center
        )
    }
}

/**
 * Restrained original geometric vector illustrations for empty states.
 */
@Composable
fun EmptyChatsIllustration(modifier: Modifier = Modifier) {
    val colors = MaterialTheme.miso
    Canvas(modifier = modifier) {
        val w = size.width
        val h = size.height
        val stroke = w * 0.028f

        // Subtle circular backdrop
        drawCircle(
            color = colors.accentSurface.copy(alpha = 0.65f),
            radius = w * 0.40f,
            center = Offset(w * 0.50f, h * 0.50f)
        )
        // Left message capsule
        drawRoundRect(
            color = colors.surface,
            topLeft = Offset(w * 0.16f, h * 0.28f),
            size = androidx.compose.ui.geometry.Size(w * 0.48f, h * 0.24f),
            cornerRadius = androidx.compose.ui.geometry.CornerRadius(w * 0.11f, w * 0.11f)
        )
        drawRoundRect(
            color = colors.border,
            topLeft = Offset(w * 0.16f, h * 0.28f),
            size = androidx.compose.ui.geometry.Size(w * 0.48f, h * 0.24f),
            cornerRadius = androidx.compose.ui.geometry.CornerRadius(w * 0.11f, w * 0.11f),
            style = Stroke(width = stroke)
        )
        drawLine(
            color = colors.textTertiary.copy(alpha = 0.6f),
            start = Offset(w * 0.26f, h * 0.40f),
            end = Offset(w * 0.52f, h * 0.40f),
            strokeWidth = stroke * 1.1f,
            cap = StrokeCap.Round
        )

        // Right accent message capsule
        drawRoundRect(
            color = colors.accentSurface,
            topLeft = Offset(w * 0.36f, h * 0.54f),
            size = androidx.compose.ui.geometry.Size(w * 0.48f, h * 0.24f),
            cornerRadius = androidx.compose.ui.geometry.CornerRadius(w * 0.11f, w * 0.11f)
        )
        drawRoundRect(
            color = colors.accent.copy(alpha = 0.42f),
            topLeft = Offset(w * 0.36f, h * 0.54f),
            size = androidx.compose.ui.geometry.Size(w * 0.48f, h * 0.24f),
            cornerRadius = androidx.compose.ui.geometry.CornerRadius(w * 0.11f, w * 0.11f),
            style = Stroke(width = stroke)
        )
        drawLine(
            color = colors.accent,
            start = Offset(w * 0.46f, h * 0.66f),
            end = Offset(w * 0.72f, h * 0.66f),
            strokeWidth = stroke * 1.1f,
            cap = StrokeCap.Round
        )

        // Encrypted node dots
        drawCircle(color = colors.positive, radius = w * 0.045f, center = Offset(w * 0.77f, h * 0.30f))
        drawCircle(color = colors.accent, radius = w * 0.032f, center = Offset(w * 0.24f, h * 0.70f))
    }
}
