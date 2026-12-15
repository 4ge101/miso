package miso.ui

import android.app.Activity
import android.graphics.Color as AndroidColor
import android.provider.Settings
import androidx.compose.animation.animateColorAsState
import androidx.compose.animation.core.snap
import androidx.compose.animation.core.tween
import androidx.compose.foundation.isSystemInDarkTheme
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.Shapes
import androidx.compose.material3.Typography
import androidx.compose.material3.darkColorScheme
import androidx.compose.material3.lightColorScheme
import androidx.compose.runtime.Composable
import androidx.compose.runtime.CompositionLocalProvider
import androidx.compose.runtime.Immutable
import androidx.compose.runtime.SideEffect
import androidx.compose.runtime.getValue
import androidx.compose.runtime.remember
import androidx.compose.runtime.staticCompositionLocalOf
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.graphics.lerp
import androidx.compose.ui.graphics.luminance
import androidx.compose.ui.graphics.toArgb
import androidx.compose.ui.hapticfeedback.HapticFeedback
import androidx.compose.ui.hapticfeedback.HapticFeedbackType
import androidx.compose.ui.platform.LocalContext
import androidx.compose.ui.platform.LocalView
import androidx.compose.ui.text.TextStyle
import androidx.compose.ui.text.font.FontFamily
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.unit.dp
import androidx.compose.ui.unit.sp
import androidx.core.view.WindowCompat
import kotlin.math.max
import kotlin.math.min

enum class ThemeMode(val code: Int, val label: String) {
    SYSTEM(0, "System"),
    LIGHT(1, "Light"),
    DARK(2, "Dark");

    companion object {
        fun fromCode(code: Int): ThemeMode = entries.firstOrNull { it.code == code } ?: SYSTEM
    }
}

enum class MessageTextScale(val code: Int, val label: String, val factor: Float) {
    COMPACT(0, "Compact", 0.90f),
    DEFAULT(1, "Default", 1.00f),
    LARGE(2, "Large", 1.15f);

    companion object {
        fun fromCode(code: Int): MessageTextScale =
            entries.firstOrNull { it.code == code } ?: DEFAULT
    }
}

@Immutable
data class AccentPreset(
    val name: String,
    val hex: String,
    val argb: Int
) {
    val color: Color get() = Color(argb)
}

const val DEFAULT_ACCENT_ARGB: Int = 0xFF8B5360.toInt()

val MisoAccentPresets: List<AccentPreset> = listOf(
    AccentPreset("Rosewood", "#8B5360", 0xFF8B5360.toInt()),
    AccentPreset("Garnet", "#793B4B", 0xFF793B4B.toInt()),
    AccentPreset("Ruby", "#A44657", 0xFFA44657.toInt()),
    AccentPreset("Dusty Rose", "#B77983", 0xFFB77983.toInt()),
    AccentPreset("Cranberry", "#94445A", 0xFF94445A.toInt()),
    AccentPreset("Plum", "#76566F", 0xFF76566F.toInt()),
    AccentPreset("Sage", "#71836F", 0xFF71836F.toInt()),
    AccentPreset("Deep Forest", "#526B59", 0xFF526B59.toInt()),
    AccentPreset("Teal", "#477A76", 0xFF477A76.toInt()),
    AccentPreset("Midnight Slate", "#58697B", 0xFF58697B.toInt()),
    AccentPreset("Cocoa", "#805F4E", 0xFF805F4E.toInt()),
    AccentPreset("Champagne Bronze", "#A18460", 0xFFA18460.toInt())
)

@Immutable
data class MisoColors(
    val background: Color,
    val surface: Color,
    val surfaceSecondary: Color,
    val surfaceElevated: Color,
    val textPrimary: Color,
    val textSecondary: Color,
    val textTertiary: Color,
    val border: Color,
    val divider: Color,
    val accent: Color,
    val onAccent: Color,
    val accentSurface: Color,
    val onAccentSurface: Color,
    val accentSubtle: Color,
    val positive: Color,
    val positiveSurface: Color,
    val warning: Color,
    val warningSurface: Color,
    val destructive: Color,
    val destructiveSurface: Color,
    val scrim: Color,
    val isDark: Boolean
)

/**
 * Computes WCAG 2.1 contrast ratio between two opaque colors.
 */
fun contrastRatio(a: Color, b: Color): Float {
    val la = a.luminance() + 0.05f
    val lb = b.luminance() + 0.05f
    return max(la, lb) / min(la, lb)
}

/**
 * Generates an accessible, restrained semantic MISO color palette from any user-chosen
 * accent seed color while strictly preserving semantic positive, warning, and destructive roles.
 */
fun generateMisoPalette(seedColor: Color, darkTheme: Boolean): MisoColors {
    val hsv = FloatArray(3)
    AndroidColor.colorToHSV(seedColor.toArgb(), hsv)
    val hue = hsv[0]
    val rawSat = hsv[1]
    val rawVal = hsv[2]

    if (!darkTheme) {
        val bg = Color(0xFFF7F6F3)
        val surface = Color(0xFFFFFFFF)
        val surfaceSecondary = Color(0xFFF0EFEB)
        val surfaceElevated = Color(0xFFFFFFFF)

        // Ensure readable primary accent on light surfaces (target >= 4.5:1 against surface)
        var v = rawVal.coerceIn(0.24f, 0.72f)
        val s = rawSat.coerceIn(0.08f, 0.85f)
        var accent = Color(AndroidColor.HSVToColor(floatArrayOf(hue, s, v)))
        var steps = 0
        while (contrastRatio(accent, surface) < 4.5f && v > 0.22f && steps < 18) {
            v = (v - 0.03f).coerceAtLeast(0.22f)
            accent = Color(AndroidColor.HSVToColor(floatArrayOf(hue, s, v)))
            steps++
        }

        val onAccent = if (contrastRatio(Color.White, accent) >= contrastRatio(Color(0xFF1A1B1D), accent)) {
            Color.White
        } else {
            Color(0xFF1A1B1D)
        }
        val accentSurface = lerp(surface, accent, 0.11f)
        val onAccentSurface = Color(
            AndroidColor.HSVToColor(floatArrayOf(hue, (s * 0.85f).coerceIn(0.15f, 0.75f), 0.24f))
        )
        val accentSubtle = lerp(bg, accent, 0.06f)

        return MisoColors(
            background = bg,
            surface = surface,
            surfaceSecondary = surfaceSecondary,
            surfaceElevated = surfaceElevated,
            textPrimary = Color(0xFF1D1F21),
            textSecondary = Color(0xFF63666C),
            textTertiary = Color(0xFF8C8F96),
            border = Color(0xFFE5E2DC),
            divider = Color(0xFFECE9E3),
            accent = accent,
            onAccent = onAccent,
            accentSurface = accentSurface,
            onAccentSurface = onAccentSurface,
            accentSubtle = accentSubtle,
            positive = Color(0xFF3E6F55),
            positiveSurface = Color(0xFFE7F1EB),
            warning = Color(0xFF946B2D),
            warningSurface = Color(0xFFF6EFE2),
            destructive = Color(0xFFB3383F),
            destructiveSurface = Color(0xFFF9E8E9),
            scrim = Color(0x52141516),
            isDark = false
        )
    } else {
        val bg = Color(0xFF121315)
        val surface = Color(0xFF1A1C1F)
        val surfaceSecondary = Color(0xFF23262A)
        val surfaceElevated = Color(0xFF212428)

        // Refined luminous accent for dark theme with guaranteed readability on dark surfaces
        var v = max(rawVal, 0.74f).coerceAtMost(0.88f)
        val s = (rawSat * 0.72f).coerceIn(0.12f, 0.56f)
        var accent = Color(AndroidColor.HSVToColor(floatArrayOf(hue, s, v)))
        var steps = 0
        while (contrastRatio(accent, surface) < 4.5f && v < 0.94f && steps < 12) {
            v = (v + 0.03f).coerceAtMost(0.94f)
            accent = Color(AndroidColor.HSVToColor(floatArrayOf(hue, s, v)))
            steps++
        }

        val darkInk = Color(AndroidColor.HSVToColor(floatArrayOf(hue, (s * 0.8f).coerceAtMost(0.55f), 0.14f)))
        val onAccent = if (contrastRatio(darkInk, accent) >= contrastRatio(Color.White, accent)) {
            darkInk
        } else {
            Color.White
        }
        val accentSurface = lerp(surface, Color(AndroidColor.HSVToColor(floatArrayOf(hue, rawSat.coerceAtMost(0.65f), 0.52f))), 0.24f)
        val onAccentSurface = lerp(Color(0xFFF4F3F1), accent, 0.18f)
        val accentSubtle = lerp(surface, accent, 0.12f)

        return MisoColors(
            background = bg,
            surface = surface,
            surfaceSecondary = surfaceSecondary,
            surfaceElevated = surfaceElevated,
            textPrimary = Color(0xFFF2F1EE),
            textSecondary = Color(0xFFA5A6A3),
            textTertiary = Color(0xFF7B7D7B),
            border = Color(0xFF2E3136),
            divider = Color(0xFF25282C),
            accent = accent,
            onAccent = onAccent,
            accentSurface = accentSurface,
            onAccentSurface = onAccentSurface,
            accentSubtle = accentSubtle,
            positive = Color(0xFF7DB093),
            positiveSurface = Color(0xFF1D2B23),
            warning = Color(0xFFD0A969),
            warningSurface = Color(0xFF2D261C),
            destructive = Color(0xFFDC787E),
            destructiveSurface = Color(0xFF341F22),
            scrim = Color(0x8C08090A),
            isDark = true
        )
    }
}

private val DefaultLightPalette = generateMisoPalette(Color(DEFAULT_ACCENT_ARGB), darkTheme = false)

val LocalMisoColors = staticCompositionLocalOf { DefaultLightPalette }
val LocalReducedMotion = staticCompositionLocalOf { false }
val LocalHapticsEnabled = staticCompositionLocalOf { true }
val LocalMessageTextScale = staticCompositionLocalOf { MessageTextScale.DEFAULT }

object MisoSpacing {
    val xxs = 4.dp
    val xs = 6.dp
    val sm = 8.dp
    val md = 12.dp
    val lg = 16.dp
    val xl = 20.dp
    val xxl = 24.dp
    val xxxl = 32.dp
}

private val MisoShapes = Shapes(
    extraSmall = RoundedCornerShape(8.dp),
    small = RoundedCornerShape(12.dp),
    medium = RoundedCornerShape(16.dp),
    large = RoundedCornerShape(22.dp),
    extraLarge = RoundedCornerShape(28.dp)
)

private val MisoTypography = Typography(
    headlineLarge = TextStyle(
        fontFamily = FontFamily.SansSerif,
        fontWeight = FontWeight.SemiBold,
        fontSize = 29.sp,
        lineHeight = 35.sp,
        letterSpacing = (-0.6).sp
    ),
    headlineMedium = TextStyle(
        fontFamily = FontFamily.SansSerif,
        fontWeight = FontWeight.SemiBold,
        fontSize = 22.sp,
        lineHeight = 28.sp,
        letterSpacing = (-0.35).sp
    ),
    titleLarge = TextStyle(
        fontFamily = FontFamily.SansSerif,
        fontWeight = FontWeight.SemiBold,
        fontSize = 18.sp,
        lineHeight = 24.sp,
        letterSpacing = (-0.2).sp
    ),
    titleMedium = TextStyle(
        fontFamily = FontFamily.SansSerif,
        fontWeight = FontWeight.Medium,
        fontSize = 15.5.sp,
        lineHeight = 21.sp,
        letterSpacing = (-0.1).sp
    ),
    titleSmall = TextStyle(
        fontFamily = FontFamily.SansSerif,
        fontWeight = FontWeight.Medium,
        fontSize = 14.sp,
        lineHeight = 19.sp
    ),
    bodyLarge = TextStyle(
        fontFamily = FontFamily.SansSerif,
        fontWeight = FontWeight.Normal,
        fontSize = 15.sp,
        lineHeight = 21.5.sp
    ),
    bodyMedium = TextStyle(
        fontFamily = FontFamily.SansSerif,
        fontWeight = FontWeight.Normal,
        fontSize = 13.5.sp,
        lineHeight = 19.sp
    ),
    bodySmall = TextStyle(
        fontFamily = FontFamily.SansSerif,
        fontWeight = FontWeight.Normal,
        fontSize = 12.sp,
        lineHeight = 16.sp,
        letterSpacing = 0.1.sp
    ),
    labelLarge = TextStyle(
        fontFamily = FontFamily.SansSerif,
        fontWeight = FontWeight.Medium,
        fontSize = 14.sp,
        lineHeight = 18.sp
    ),
    labelMedium = TextStyle(
        fontFamily = FontFamily.SansSerif,
        fontWeight = FontWeight.Medium,
        fontSize = 11.5.sp,
        lineHeight = 15.sp,
        letterSpacing = 0.4.sp
    ),
    labelSmall = TextStyle(
        fontFamily = FontFamily.SansSerif,
        fontWeight = FontWeight.Medium,
        fontSize = 10.5.sp,
        lineHeight = 14.sp,
        letterSpacing = 0.3.sp
    )
)

val MonoStyle = TextStyle(
    fontFamily = FontFamily.Monospace,
    fontSize = 13.sp,
    lineHeight = 20.sp,
    letterSpacing = 0.4.sp
)

@Composable
fun MisoTheme(
    themeMode: ThemeMode = ThemeMode.SYSTEM,
    accentColorArgb: Int = DEFAULT_ACCENT_ARGB,
    messageTextScale: MessageTextScale = MessageTextScale.DEFAULT,
    hapticsEnabled: Boolean = true,
    userReducedMotion: Boolean = false,
    content: @Composable () -> Unit
) {
    val systemDark = isSystemInDarkTheme()
    val darkTheme = when (themeMode) {
        ThemeMode.SYSTEM -> systemDark
        ThemeMode.LIGHT -> false
        ThemeMode.DARK -> true
    }
    val systemReduced = rememberSystemReducedMotion()
    val reducedMotion = systemReduced || userReducedMotion

    val target = remember(accentColorArgb, darkTheme) {
        val safeSeed = if (accentColorArgb == 0) Color(DEFAULT_ACCENT_ARGB) else Color(accentColorArgb)
        generateMisoPalette(safeSeed, darkTheme)
    }

    val colorSpec = remember(reducedMotion) {
        if (reducedMotion) snap<Color>() else tween<Color>(durationMillis = 240)
    }

    val animBg by animateColorAsState(target.background, colorSpec, label = "themeBg")
    val animSurface by animateColorAsState(target.surface, colorSpec, label = "themeSurface")
    val animSurfaceSec by animateColorAsState(target.surfaceSecondary, colorSpec, label = "themeSurfaceSec")
    val animSurfaceElev by animateColorAsState(target.surfaceElevated, colorSpec, label = "themeSurfaceElev")
    val animAccent by animateColorAsState(target.accent, colorSpec, label = "themeAccent")
    val animOnAccent by animateColorAsState(target.onAccent, colorSpec, label = "themeOnAccent")
    val animAccentSurface by animateColorAsState(target.accentSurface, colorSpec, label = "themeAccentSurf")
    val animOnAccentSurface by animateColorAsState(target.onAccentSurface, colorSpec, label = "themeOnAccentSurf")
    val animAccentSubtle by animateColorAsState(target.accentSubtle, colorSpec, label = "themeAccentSubtle")

    val animatedPalette = target.copy(
        background = animBg,
        surface = animSurface,
        surfaceSecondary = animSurfaceSec,
        surfaceElevated = animSurfaceElev,
        accent = animAccent,
        onAccent = animOnAccent,
        accentSurface = animAccentSurface,
        onAccentSurface = animOnAccentSurface,
        accentSubtle = animAccentSubtle
    )

    val materialScheme = if (darkTheme) {
        darkColorScheme(
            primary = animatedPalette.accent,
            onPrimary = animatedPalette.onAccent,
            primaryContainer = animatedPalette.accentSurface,
            onPrimaryContainer = animatedPalette.onAccentSurface,
            secondary = animatedPalette.textSecondary,
            onSecondary = animatedPalette.background,
            secondaryContainer = animatedPalette.surfaceSecondary,
            onSecondaryContainer = animatedPalette.textPrimary,
            background = animatedPalette.background,
            onBackground = animatedPalette.textPrimary,
            surface = animatedPalette.surface,
            onSurface = animatedPalette.textPrimary,
            surfaceVariant = animatedPalette.surfaceSecondary,
            onSurfaceVariant = animatedPalette.textSecondary,
            outline = animatedPalette.border,
            outlineVariant = animatedPalette.divider,
            error = animatedPalette.destructive,
            onError = animatedPalette.background,
            errorContainer = animatedPalette.destructiveSurface,
            onErrorContainer = animatedPalette.destructive
        )
    } else {
        lightColorScheme(
            primary = animatedPalette.accent,
            onPrimary = animatedPalette.onAccent,
            primaryContainer = animatedPalette.accentSurface,
            onPrimaryContainer = animatedPalette.onAccentSurface,
            secondary = animatedPalette.textSecondary,
            onSecondary = Color.White,
            secondaryContainer = animatedPalette.surfaceSecondary,
            onSecondaryContainer = animatedPalette.textPrimary,
            background = animatedPalette.background,
            onBackground = animatedPalette.textPrimary,
            surface = animatedPalette.surface,
            onSurface = animatedPalette.textPrimary,
            surfaceVariant = animatedPalette.surfaceSecondary,
            onSurfaceVariant = animatedPalette.textSecondary,
            outline = animatedPalette.border,
            outlineVariant = animatedPalette.divider,
            error = animatedPalette.destructive,
            onError = Color.White,
            errorContainer = animatedPalette.destructiveSurface,
            onErrorContainer = animatedPalette.destructive
        )
    }

    val view = LocalView.current
    if (!view.isInEditMode) {
        SideEffect {
            val window = (view.context as? Activity)?.window ?: return@SideEffect
            val insetsController = WindowCompat.getInsetsController(window, view)
            insetsController.isAppearanceLightStatusBars = !darkTheme
            insetsController.isAppearanceLightNavigationBars = !darkTheme
        }
    }

    CompositionLocalProvider(
        LocalMisoColors provides animatedPalette,
        LocalReducedMotion provides reducedMotion,
        LocalHapticsEnabled provides hapticsEnabled,
        LocalMessageTextScale provides messageTextScale
    ) {
        MaterialTheme(
            colorScheme = materialScheme,
            typography = MisoTypography,
            shapes = MisoShapes,
            content = content
        )
    }
}

val MaterialTheme.miso: MisoColors
    @Composable
    get() = LocalMisoColors.current

@Composable
fun rememberSystemReducedMotion(): Boolean {
    val context = LocalContext.current
    return remember(context) {
        runCatching {
            val scale = Settings.Global.getFloat(
                context.contentResolver,
                Settings.Global.ANIMATOR_DURATION_SCALE,
                1f
            )
            scale == 0f
        }.getOrDefault(false)
    }
}

@Composable
fun rememberReducedMotion(): Boolean = LocalReducedMotion.current

fun HapticFeedback.performIfEnabled(enabled: Boolean, type: HapticFeedbackType) {
    if (enabled) performHapticFeedback(type)
}

fun formatGroupedDigits(digits: String, groupSize: Int = 5): String =
    digits.chunked(groupSize).joinToString(" ")

fun colorToHex(argb: Int): String = String.format("#%06X", argb and 0xFFFFFF)

fun parseHexColor(hex: String): Int? {
    val cleaned = hex.trim().removePrefix("#")
    if (cleaned.length != 6) return null
    val rgb = cleaned.toIntOrNull(16) ?: return null
    return (0xFF000000.toInt()) or rgb
}

fun formatByteSize(bytes: Long): String = when {
    bytes < 1024L -> "$bytes B"
    bytes < 1024L * 1024L -> String.format("%.1f KB", bytes / 1024.0)
    else -> String.format("%.2f MB", bytes / (1024.0 * 1024.0))
}
