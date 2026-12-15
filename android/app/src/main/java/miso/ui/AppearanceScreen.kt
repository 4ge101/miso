package miso.ui

import android.graphics.Color as AndroidColor
import androidx.activity.compose.BackHandler
import androidx.compose.animation.AnimatedVisibility
import androidx.compose.animation.animateColorAsState
import androidx.compose.animation.core.Spring
import androidx.compose.animation.core.animateDpAsState
import androidx.compose.animation.core.animateFloatAsState
import androidx.compose.animation.core.spring
import androidx.compose.animation.core.tween
import androidx.compose.animation.expandVertically
import androidx.compose.animation.fadeIn
import androidx.compose.animation.fadeOut
import androidx.compose.animation.shrinkVertically
import androidx.compose.foundation.BorderStroke
import androidx.compose.foundation.Canvas
import androidx.compose.foundation.background
import androidx.compose.foundation.border
import androidx.compose.foundation.clickable
import androidx.compose.foundation.gestures.detectDragGestures
import androidx.compose.foundation.gestures.detectTapGestures
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.PaddingValues
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.Spacer
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.height
import androidx.compose.foundation.layout.navigationBarsPadding
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.size
import androidx.compose.foundation.layout.width
import androidx.compose.foundation.lazy.LazyColumn
import androidx.compose.foundation.shape.CircleShape
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.foundation.text.KeyboardActions
import androidx.compose.foundation.text.KeyboardOptions
import androidx.compose.material.icons.Icons
import androidx.compose.material.icons.automirrored.outlined.ArrowBack
import androidx.compose.material.icons.outlined.Check
import androidx.compose.material.icons.outlined.Colorize
import androidx.compose.material.icons.outlined.DarkMode
import androidx.compose.material.icons.outlined.DoneAll
import androidx.compose.material.icons.outlined.LightMode
import androidx.compose.material.icons.outlined.Refresh
import androidx.compose.material.icons.outlined.SettingsBrightness
import androidx.compose.material3.Button
import androidx.compose.material3.ButtonDefaults
import androidx.compose.material3.ExperimentalMaterial3Api
import androidx.compose.material3.Icon
import androidx.compose.material3.IconButton
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.OutlinedButton
import androidx.compose.material3.OutlinedTextField
import androidx.compose.material3.OutlinedTextFieldDefaults
import androidx.compose.material3.Scaffold
import androidx.compose.material3.Surface
import androidx.compose.material3.Switch
import androidx.compose.material3.SwitchDefaults
import androidx.compose.material3.Text
import androidx.compose.material3.TextButton
import androidx.compose.material3.TopAppBar
import androidx.compose.material3.TopAppBarDefaults
import androidx.compose.runtime.Composable
import androidx.compose.runtime.LaunchedEffect
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableFloatStateOf
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.setValue
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.clip
import androidx.compose.ui.draw.scale
import androidx.compose.ui.geometry.CornerRadius
import androidx.compose.ui.geometry.Offset
import androidx.compose.ui.geometry.Size
import androidx.compose.ui.graphics.Brush
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.graphics.drawscope.Stroke
import androidx.compose.ui.graphics.toArgb
import androidx.compose.ui.hapticfeedback.HapticFeedbackType
import androidx.compose.ui.input.pointer.pointerInput
import androidx.compose.ui.platform.LocalHapticFeedback
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.text.input.ImeAction
import androidx.compose.ui.text.style.TextOverflow
import androidx.compose.ui.unit.dp
import androidx.compose.ui.unit.sp

@OptIn(ExperimentalMaterial3Api::class)
@Composable
fun AppearanceScreen(
    themeMode: ThemeMode,
    accentColorArgb: Int,
    messageTextScale: MessageTextScale,
    hapticsEnabled: Boolean,
    reducedMotion: Boolean,
    onBack: () -> Unit,
    onUpdateThemeMode: (ThemeMode) -> Unit,
    onUpdateAccentColor: (Int) -> Unit,
    onUpdateMessageTextScale: (MessageTextScale) -> Unit,
    onUpdateHapticsEnabled: (Boolean) -> Unit,
    onUpdateReducedMotion: (Boolean) -> Unit
) {
    val colors = MaterialTheme.miso
    val haptic = LocalHapticFeedback.current
    val hapticsOn = LocalHapticsEnabled.current

    var customPickerOpen by remember { mutableStateOf(false) }

    // Synchronize HSV state with active accentColorArgb
    val initialHsv = remember(accentColorArgb) {
        FloatArray(3).also { AndroidColor.colorToHSV(accentColorArgb, it) }
    }
    var hue by remember { mutableFloatStateOf(initialHsv[0]) }
    var sat by remember { mutableFloatStateOf(initialHsv[1]) }
    var value by remember { mutableFloatStateOf(initialHsv[2]) }
    var hexInput by remember { mutableStateOf(colorToHex(accentColorArgb)) }
    var hexError by remember { mutableStateOf(false) }

    LaunchedEffect(accentColorArgb) {
        val hsv = FloatArray(3)
        AndroidColor.colorToHSV(accentColorArgb, hsv)
        hue = hsv[0]
        sat = hsv[1]
        value = hsv[2]
        hexInput = colorToHex(accentColorArgb)
        hexError = false
    }

    val activePreset = remember(accentColorArgb) {
        MisoAccentPresets.firstOrNull { (it.argb and 0xFFFFFF) == (accentColorArgb and 0xFFFFFF) }
    }

    BackHandler(onBack = onBack)

    Scaffold(
        containerColor = colors.background,
        topBar = {
            TopAppBar(
                colors = TopAppBarDefaults.topAppBarColors(
                    containerColor = colors.background,
                    titleContentColor = colors.textPrimary,
                    navigationIconContentColor = colors.textPrimary,
                    actionIconContentColor = colors.textPrimary
                ),
                navigationIcon = {
                    IconButton(onClick = onBack) {
                        Icon(Icons.AutoMirrored.Outlined.ArrowBack, contentDescription = "Back")
                    }
                },
                title = { Text("Appearance", style = MaterialTheme.typography.titleLarge) },
                actions = {
                    if ((accentColorArgb and 0xFFFFFF) != (DEFAULT_ACCENT_ARGB and 0xFFFFFF)) {
                        TextButton(
                            onClick = {
                                haptic.performIfEnabled(hapticsOn, HapticFeedbackType.TextHandleMove)
                                onUpdateAccentColor(DEFAULT_ACCENT_ARGB)
                            }
                        ) {
                            Icon(
                                Icons.Outlined.Refresh,
                                contentDescription = null,
                                tint = colors.accent,
                                modifier = Modifier.size(16.dp)
                            )
                            Spacer(modifier = Modifier.width(4.dp))
                            Text("Reset", color = colors.accent)
                        }
                    }
                }
            )
        }
    ) { padding ->
        LazyColumn(
            modifier = Modifier
                .fillMaxSize()
                .padding(padding),
            contentPadding = PaddingValues(start = 16.dp, end = 16.dp, top = 6.dp, bottom = 48.dp),
            verticalArrangement = Arrangement.spacedBy(20.dp)
        ) {
            // 1. Live Interactive Preview
            item(key = "live_preview") {
                LiveThemePreviewCard(
                    accentName = activePreset?.name ?: "Custom · ${colorToHex(accentColorArgb)}",
                    textScale = messageTextScale
                )
            }

            // 2. Theme Mode Selector (System / Light / Dark)
            item(key = "theme_mode") {
                Column(verticalArrangement = Arrangement.spacedBy(8.dp)) {
                    MisoSectionHeader(title = "Theme")
                    Row(
                        modifier = Modifier
                            .fillMaxWidth()
                            .clip(RoundedCornerShape(16.dp))
                            .background(colors.surfaceSecondary)
                            .padding(4.dp),
                        horizontalArrangement = Arrangement.spacedBy(4.dp)
                    ) {
                        ThemeMode.entries.forEach { mode ->
                            val selected = mode == themeMode
                            val bg by animateColorAsState(
                                targetValue = if (selected) colors.surface else Color.Transparent,
                                animationSpec = tween(180),
                                label = "modeBg"
                            )
                            val icon = when (mode) {
                                ThemeMode.SYSTEM -> Icons.Outlined.SettingsBrightness
                                ThemeMode.LIGHT -> Icons.Outlined.LightMode
                                ThemeMode.DARK -> Icons.Outlined.DarkMode
                            }
                            Surface(
                                color = bg,
                                shape = RoundedCornerShape(12.dp),
                                border = if (selected) BorderStroke(0.75.dp, colors.border) else null,
                                shadowElevation = if (selected && !colors.isDark) 1.dp else 0.dp,
                                modifier = Modifier
                                    .weight(1f)
                                    .clip(RoundedCornerShape(12.dp))
                                    .clickable {
                                        haptic.performIfEnabled(hapticsOn, HapticFeedbackType.TextHandleMove)
                                        onUpdateThemeMode(mode)
                                    }
                            ) {
                                Row(
                                    modifier = Modifier.padding(vertical = 11.dp),
                                    horizontalArrangement = Arrangement.Center,
                                    verticalAlignment = Alignment.CenterVertically
                                ) {
                                    Icon(
                                        imageVector = icon,
                                        contentDescription = null,
                                        tint = if (selected) colors.accent else colors.textSecondary,
                                        modifier = Modifier.size(16.dp)
                                    )
                                    Spacer(modifier = Modifier.width(6.dp))
                                    Text(
                                        text = mode.label,
                                        style = MaterialTheme.typography.labelLarge,
                                        color = if (selected) colors.textPrimary else colors.textSecondary
                                    )
                                }
                            }
                        }
                    }
                }
            }

            // 3. Curated 12 Solid Accent Presets
            item(key = "accent_presets") {
                Column(verticalArrangement = Arrangement.spacedBy(10.dp)) {
                    MisoSectionHeader(
                        title = "Accent color",
                        trailing = {
                            Text(
                                text = activePreset?.name ?: colorToHex(accentColorArgb),
                                style = MaterialTheme.typography.labelMedium,
                                color = colors.accent
                            )
                        }
                    )
                    MisoGroupedSurface {
                        Column(
                            modifier = Modifier.padding(16.dp),
                            verticalArrangement = Arrangement.spacedBy(14.dp)
                        ) {
                            MisoAccentPresets.chunked(4).forEach { rowPresets ->
                                Row(
                                    modifier = Modifier.fillMaxWidth(),
                                    horizontalArrangement = Arrangement.SpaceBetween
                                ) {
                                    rowPresets.forEach { preset ->
                                        val isSelected =
                                            (preset.argb and 0xFFFFFF) == (accentColorArgb and 0xFFFFFF)
                                        AccentSwatchItem(
                                            preset = preset,
                                            selected = isSelected,
                                            onClick = {
                                                haptic.performIfEnabled(hapticsOn, HapticFeedbackType.TextHandleMove)
                                                onUpdateAccentColor(preset.argb)
                                            },
                                            modifier = Modifier.weight(1f)
                                        )
                                    }
                                }
                            }

                            MisoHairline()

                            // Toggleable custom color picker row
                            Row(
                                modifier = Modifier
                                    .fillMaxWidth()
                                    .clip(RoundedCornerShape(12.dp))
                                    .clickable {
                                        haptic.performIfEnabled(hapticsOn, HapticFeedbackType.TextHandleMove)
                                        customPickerOpen = !customPickerOpen
                                    }
                                    .padding(vertical = 4.dp),
                                verticalAlignment = Alignment.CenterVertically,
                                horizontalArrangement = Arrangement.SpaceBetween
                            ) {
                                Row(
                                    verticalAlignment = Alignment.CenterVertically,
                                    horizontalArrangement = Arrangement.spacedBy(12.dp)
                                ) {
                                    Box(
                                        modifier = Modifier
                                            .size(32.dp)
                                            .clip(CircleShape)
                                            .background(Color(accentColorArgb))
                                            .border(1.dp, colors.border, CircleShape),
                                        contentAlignment = Alignment.Center
                                    ) {
                                        Icon(
                                            imageVector = Icons.Outlined.Colorize,
                                            contentDescription = null,
                                            tint = colors.onAccent,
                                            modifier = Modifier.size(16.dp)
                                        )
                                    }
                                    Column {
                                        Text(
                                            text = "Custom color",
                                            style = MaterialTheme.typography.titleSmall,
                                            color = colors.textPrimary
                                        )
                                        Text(
                                            text = "Adjust hue, saturation, brightness or HEX",
                                            style = MaterialTheme.typography.bodySmall,
                                            color = colors.textSecondary
                                        )
                                    }
                                }
                                Text(
                                    text = if (customPickerOpen) "Hide" else "Customize",
                                    style = MaterialTheme.typography.labelLarge,
                                    color = colors.accent
                                )
                            }

                            AnimatedVisibility(
                                visible = customPickerOpen,
                                enter = fadeIn(tween(180)) + expandVertically(),
                                exit = fadeOut(tween(140)) + shrinkVertically()
                            ) {
                                CustomColorPickerPanel(
                                    hue = hue,
                                    sat = sat,
                                    value = value,
                                    hexInput = hexInput,
                                    hexError = hexError,
                                    onHsvChanged = { h, s, v ->
                                        hue = h
                                        sat = s
                                        value = v
                                        val argb = AndroidColor.HSVToColor(floatArrayOf(h, s, v))
                                        hexInput = colorToHex(argb)
                                        hexError = false
                                        // Live instant update as user drags!
                                        onUpdateAccentColor(argb)
                                    },
                                    onHexChanged = { text ->
                                        val cleaned = text.uppercase().filter { it in "#0123456789ABCDEF" }.take(7)
                                        hexInput = cleaned
                                        val parsed = parseHexColor(cleaned)
                                        if (parsed != null) {
                                            hexError = false
                                            val hsv = FloatArray(3)
                                            AndroidColor.colorToHSV(parsed, hsv)
                                            hue = hsv[0]
                                            sat = hsv[1]
                                            value = hsv[2]
                                            onUpdateAccentColor(parsed)
                                        } else {
                                            hexError = cleaned.removePrefix("#").length == 6
                                        }
                                    },
                                    onResetDefault = {
                                        haptic.performIfEnabled(hapticsOn, HapticFeedbackType.TextHandleMove)
                                        onUpdateAccentColor(DEFAULT_ACCENT_ARGB)
                                    }
                                )
                            }
                        }
                    }
                }
            }

            // 4. Typography & Interaction Preferences
            item(key = "interface_prefs") {
                Column(verticalArrangement = Arrangement.spacedBy(8.dp)) {
                    MisoSectionHeader(title = "Reading & motion")
                    MisoGroupedSurface {
                        Column(
                            modifier = Modifier.padding(16.dp),
                            verticalArrangement = Arrangement.spacedBy(10.dp)
                        ) {
                            Row(
                                modifier = Modifier.fillMaxWidth(),
                                horizontalArrangement = Arrangement.SpaceBetween,
                                verticalAlignment = Alignment.CenterVertically
                            ) {
                                Text(
                                    text = "Message text size",
                                    style = MaterialTheme.typography.titleSmall,
                                    color = colors.textPrimary
                                )
                                Text(
                                    text = messageTextScale.label,
                                    style = MaterialTheme.typography.labelMedium,
                                    color = colors.accent
                                )
                            }
                            Row(
                                modifier = Modifier
                                    .fillMaxWidth()
                                    .clip(RoundedCornerShape(12.dp))
                                    .background(colors.surfaceSecondary)
                                    .padding(4.dp),
                                horizontalArrangement = Arrangement.spacedBy(4.dp)
                            ) {
                                MessageTextScale.entries.forEach { scale ->
                                    val selected = scale == messageTextScale
                                    Surface(
                                        color = if (selected) colors.surface else Color.Transparent,
                                        shape = RoundedCornerShape(9.dp),
                                        border = if (selected) BorderStroke(0.75.dp, colors.border) else null,
                                        modifier = Modifier
                                            .weight(1f)
                                            .clip(RoundedCornerShape(9.dp))
                                            .clickable {
                                                haptic.performIfEnabled(hapticsOn, HapticFeedbackType.TextHandleMove)
                                                onUpdateMessageTextScale(scale)
                                            }
                                    ) {
                                        Box(
                                            modifier = Modifier.padding(vertical = 9.dp),
                                            contentAlignment = Alignment.Center
                                        ) {
                                            Text(
                                                text = scale.label,
                                                style = MaterialTheme.typography.labelLarge,
                                                color = if (selected) colors.accent else colors.textSecondary
                                            )
                                        }
                                    }
                                }
                            }
                        }

                        MisoHairline(startIndent = 16.dp)

                        Row(
                            modifier = Modifier
                                .fillMaxWidth()
                                .padding(horizontal = 16.dp, vertical = 12.dp),
                            verticalAlignment = Alignment.CenterVertically,
                            horizontalArrangement = Arrangement.SpaceBetween
                        ) {
                            Column(modifier = Modifier.weight(1f)) {
                                Text(
                                    text = "Haptic feedback",
                                    style = MaterialTheme.typography.titleSmall,
                                    color = colors.textPrimary
                                )
                                Text(
                                    text = "Subtle tactile confirmation for navigation, swipes, and controls.",
                                    style = MaterialTheme.typography.bodySmall,
                                    color = colors.textSecondary
                                )
                            }
                            Spacer(modifier = Modifier.width(12.dp))
                            Switch(
                                checked = hapticsEnabled,
                                onCheckedChange = onUpdateHapticsEnabled,
                                colors = SwitchDefaults.colors(
                                    checkedThumbColor = colors.onAccent,
                                    checkedTrackColor = colors.accent,
                                    uncheckedThumbColor = colors.textSecondary,
                                    uncheckedTrackColor = colors.surfaceSecondary,
                                    uncheckedBorderColor = colors.border
                                )
                            )
                        }

                        MisoHairline(startIndent = 16.dp)

                        Row(
                            modifier = Modifier
                                .fillMaxWidth()
                                .padding(horizontal = 16.dp, vertical = 12.dp),
                            verticalAlignment = Alignment.CenterVertically,
                            horizontalArrangement = Arrangement.SpaceBetween
                        ) {
                            Column(modifier = Modifier.weight(1f)) {
                                Text(
                                    text = "Reduce motion",
                                    style = MaterialTheme.typography.titleSmall,
                                    color = colors.textPrimary
                                )
                                Text(
                                    text = "Minimize spring transitions, radar pulses, and shimmer motion.",
                                    style = MaterialTheme.typography.bodySmall,
                                    color = colors.textSecondary
                                )
                            }
                            Spacer(modifier = Modifier.width(12.dp))
                            Switch(
                                checked = reducedMotion,
                                onCheckedChange = onUpdateReducedMotion,
                                colors = SwitchDefaults.colors(
                                    checkedThumbColor = colors.onAccent,
                                    checkedTrackColor = colors.accent,
                                    uncheckedThumbColor = colors.textSecondary,
                                    uncheckedTrackColor = colors.surfaceSecondary,
                                    uncheckedBorderColor = colors.border
                                )
                            )
                        }
                    }
                }
            }
        }
    }
}

@Composable
private fun LiveThemePreviewCard(
    accentName: String,
    textScale: MessageTextScale
) {
    val colors = MaterialTheme.miso
    val scaledSize = (14f * textScale.factor).sp

    Surface(
        color = colors.surface,
        shape = RoundedCornerShape(22.dp),
        border = BorderStroke(0.75.dp, colors.border),
        modifier = Modifier.fillMaxWidth()
    ) {
        Column(
            modifier = Modifier.padding(16.dp),
            verticalArrangement = Arrangement.spacedBy(10.dp)
        ) {
            Row(
                modifier = Modifier.fillMaxWidth(),
                horizontalArrangement = Arrangement.SpaceBetween,
                verticalAlignment = Alignment.CenterVertically
            ) {
                Row(
                    verticalAlignment = Alignment.CenterVertically,
                    horizontalArrangement = Arrangement.spacedBy(8.dp)
                ) {
                    MisoAvatar(label = "M", size = 30.dp, isAccent = true, showConnectedDot = true)
                    Column {
                        Text(
                            text = "Live preview",
                            style = MaterialTheme.typography.titleSmall,
                            color = colors.textPrimary
                        )
                        Text(
                            text = accentName,
                            style = MaterialTheme.typography.bodySmall,
                            color = colors.textSecondary
                        )
                    }
                }
                Box(
                    modifier = Modifier
                        .clip(CircleShape)
                        .background(colors.accentSurface)
                        .padding(horizontal = 10.dp, vertical = 4.dp)
                ) {
                    Text(
                        text = if (colors.isDark) "Dark" else "Light",
                        style = MaterialTheme.typography.labelMedium,
                        color = colors.onAccentSurface
                    )
                }
            }

            // Incoming bubble
            Box(modifier = Modifier.fillMaxWidth(), contentAlignment = Alignment.CenterStart) {
                Surface(
                    color = colors.surfaceSecondary,
                    shape = RoundedCornerShape(topStart = 16.dp, topEnd = 16.dp, bottomStart = 5.dp, bottomEnd = 16.dp),
                    border = BorderStroke(0.5.dp, colors.border)
                ) {
                    Text(
                        text = "Safety numbers match — ready to relay offline.",
                        fontSize = scaledSize,
                        lineHeight = (20f * textScale.factor).sp,
                        color = colors.textPrimary,
                        modifier = Modifier.padding(horizontal = 12.dp, vertical = 8.dp)
                    )
                }
            }

            // Outgoing bubble showing live accent surface & delivery check
            Box(modifier = Modifier.fillMaxWidth(), contentAlignment = Alignment.CenterEnd) {
                Surface(
                    color = colors.accentSurface,
                    shape = RoundedCornerShape(topStart = 16.dp, topEnd = 16.dp, bottomStart = 16.dp, bottomEnd = 5.dp),
                    border = BorderStroke(0.5.dp, colors.accent.copy(alpha = 0.22f))
                ) {
                    Row(
                        modifier = Modifier.padding(horizontal = 12.dp, vertical = 8.dp),
                        verticalAlignment = Alignment.Bottom,
                        horizontalArrangement = Arrangement.spacedBy(6.dp)
                    ) {
                        Text(
                            text = "Received over Bluetooth mesh.",
                            fontSize = scaledSize,
                            lineHeight = (20f * textScale.factor).sp,
                            color = colors.onAccentSurface
                        )
                        Icon(
                            imageVector = Icons.Outlined.DoneAll,
                            contentDescription = null,
                            tint = colors.accent,
                            modifier = Modifier.size(14.dp)
                        )
                    }
                }
            }

            // Mini pill preview strip showing selected navigation highlight & primary CTA
            Row(
                modifier = Modifier.fillMaxWidth(),
                horizontalArrangement = Arrangement.SpaceBetween,
                verticalAlignment = Alignment.CenterVertically
            ) {
                Row(
                    modifier = Modifier
                        .clip(CircleShape)
                        .background(colors.background)
                        .border(0.75.dp, colors.border, CircleShape)
                        .padding(horizontal = 6.dp, vertical = 4.dp),
                    horizontalArrangement = Arrangement.spacedBy(6.dp),
                    verticalAlignment = Alignment.CenterVertically
                ) {
                    Box(
                        modifier = Modifier
                            .clip(CircleShape)
                            .background(colors.accentSurface)
                            .padding(horizontal = 10.dp, vertical = 4.dp)
                    ) {
                        Text(
                            text = "Chats",
                            style = MaterialTheme.typography.labelSmall,
                            color = colors.onAccentSurface
                        )
                    }
                    Text(
                        text = "Nearby",
                        style = MaterialTheme.typography.labelSmall,
                        color = colors.textTertiary,
                        modifier = Modifier.padding(horizontal = 4.dp)
                    )
                }
                Box(
                    modifier = Modifier
                        .clip(RoundedCornerShape(10.dp))
                        .background(colors.accent)
                        .padding(horizontal = 12.dp, vertical = 6.dp)
                ) {
                    Text(
                        text = "Action",
                        style = MaterialTheme.typography.labelMedium,
                        color = colors.onAccent
                    )
                }
            }
        }
    }
}

@Composable
private fun AccentSwatchItem(
    preset: AccentPreset,
    selected: Boolean,
    onClick: () -> Unit,
    modifier: Modifier = Modifier
) {
    val colors = MaterialTheme.miso
    val reducedMotion = rememberReducedMotion()
    val scale by animateFloatAsState(
        targetValue = if (selected && !reducedMotion) 1.07f else 1f,
        animationSpec = spring(
            dampingRatio = Spring.DampingRatioMediumBouncy,
            stiffness = Spring.StiffnessMedium
        ),
        label = "swatchScale"
    )
    val ringWidth by animateDpAsState(
        targetValue = if (selected) 2.5.dp else 0.dp,
        animationSpec = tween(160),
        label = "swatchRing"
    )

    Column(
        modifier = modifier
            .clip(RoundedCornerShape(12.dp))
            .clickable(onClick = onClick)
            .padding(vertical = 4.dp, horizontal = 2.dp),
        horizontalAlignment = Alignment.CenterHorizontally,
        verticalArrangement = Arrangement.spacedBy(6.dp)
    ) {
        Box(
            modifier = Modifier
                .size(44.dp)
                .scale(scale)
                .clip(CircleShape)
                .then(
                    if (selected) {
                        Modifier
                            .border(ringWidth, colors.accent, CircleShape)
                            .padding(4.dp)
                    } else {
                        Modifier.padding(2.dp)
                    }
                )
                .clip(CircleShape)
                .background(preset.color),
            contentAlignment = Alignment.Center
        ) {
            if (selected) {
                Icon(
                    imageVector = Icons.Outlined.Check,
                    contentDescription = "${preset.name} selected",
                    tint = Color.White,
                    modifier = Modifier.size(18.dp)
                )
            }
        }
        Text(
            text = preset.name,
            style = MaterialTheme.typography.labelSmall.copy(
                fontWeight = if (selected) FontWeight.SemiBold else FontWeight.Normal
            ),
            color = if (selected) colors.textPrimary else colors.textSecondary,
            maxLines = 2,
            textAlign = androidx.compose.ui.text.style.TextAlign.Center,
            overflow = TextOverflow.Ellipsis
        )
    }
}

@Composable
private fun CustomColorPickerPanel(
    hue: Float,
    sat: Float,
    value: Float,
    hexInput: String,
    hexError: Boolean,
    onHsvChanged: (Float, Float, Float) -> Unit,
    onHexChanged: (String) -> Unit,
    onResetDefault: () -> Unit
) {
    val colors = MaterialTheme.miso
    val pureHueColor = remember(hue) {
        Color(AndroidColor.HSVToColor(floatArrayOf(hue.coerceIn(0f, 360f), 1f, 1f)))
    }
    val selectedColor = remember(hue, sat, value) {
        Color(AndroidColor.HSVToColor(floatArrayOf(hue.coerceIn(0f, 360f), sat.coerceIn(0f, 1f), value.coerceIn(0f, 1f))))
    }

    Column(
        modifier = Modifier
            .fillMaxWidth()
            .padding(top = 8.dp),
        verticalArrangement = Arrangement.spacedBy(14.dp)
    ) {
        // 2D Saturation / Brightness canvas
        Box(
            modifier = Modifier
                .fillMaxWidth()
                .height(176.dp)
                .clip(RoundedCornerShape(14.dp))
                .border(0.75.dp, colors.border, RoundedCornerShape(14.dp))
                .pointerInput(hue) {
                    detectTapGestures { offset ->
                        val newS = (offset.x / size.width.coerceAtLeast(1)).coerceIn(0f, 1f)
                        val newV = (1f - (offset.y / size.height.coerceAtLeast(1))).coerceIn(0f, 1f)
                        onHsvChanged(hue, newS, newV)
                    }
                }
                .pointerInput(hue) {
                    detectDragGestures { change, _ ->
                        change.consume()
                        val newS = (change.position.x / size.width.coerceAtLeast(1)).coerceIn(0f, 1f)
                        val newV = (1f - (change.position.y / size.height.coerceAtLeast(1))).coerceIn(0f, 1f)
                        onHsvChanged(hue, newS, newV)
                    }
                }
        ) {
            Canvas(modifier = Modifier.fillMaxSize()) {
                // Horizontal saturation gradient (White -> Pure Hue)
                drawRect(
                    brush = Brush.horizontalGradient(
                        colors = listOf(Color.White, pureHueColor)
                    )
                )
                // Vertical brightness gradient (Transparent -> Black)
                drawRect(
                    brush = Brush.verticalGradient(
                        colors = listOf(Color.Transparent, Color.Black)
                    )
                )
                // Selection reticle (kept inside canvas bounds so edges never clip it)
                val pad = 11.dp.toPx()
                val cx = (sat.coerceIn(0f, 1f) * size.width).coerceIn(pad, (size.width - pad).coerceAtLeast(pad))
                val cy = ((1f - value.coerceIn(0f, 1f)) * size.height).coerceIn(pad, (size.height - pad).coerceAtLeast(pad))
                drawCircle(
                    color = Color.Black.copy(alpha = 0.45f),
                    radius = 10.dp.toPx(),
                    center = Offset(cx, cy),
                    style = Stroke(width = 3.dp.toPx())
                )
                drawCircle(
                    color = Color.White,
                    radius = 8.5.dp.toPx(),
                    center = Offset(cx, cy),
                    style = Stroke(width = 2.5.dp.toPx())
                )
                drawCircle(
                    color = selectedColor,
                    radius = 5.5.dp.toPx(),
                    center = Offset(cx, cy)
                )
            }
        }

        // Hue spectrum bar
        Column(verticalArrangement = Arrangement.spacedBy(6.dp)) {
            Row(
                modifier = Modifier.fillMaxWidth(),
                horizontalArrangement = Arrangement.SpaceBetween
            ) {
                Text("Hue", style = MaterialTheme.typography.labelMedium, color = colors.textSecondary)
                Text("${hue.toInt()}°", style = MonoStyle.copy(fontSize = 11.5.sp), color = colors.textTertiary)
            }
            Box(
                modifier = Modifier
                    .fillMaxWidth()
                    .height(30.dp)
                    .clip(RoundedCornerShape(15.dp))
                    .border(0.75.dp, colors.border, RoundedCornerShape(15.dp))
                    .pointerInput(sat, value) {
                        detectTapGestures { offset ->
                            val newH = ((offset.x / size.width.coerceAtLeast(1)) * 360f).coerceIn(0f, 359.9f)
                            onHsvChanged(newH, sat, value)
                        }
                    }
                    .pointerInput(sat, value) {
                        detectDragGestures { change, _ ->
                            change.consume()
                            val newH = ((change.position.x / size.width.coerceAtLeast(1)) * 360f).coerceIn(0f, 359.9f)
                            onHsvChanged(newH, sat, value)
                        }
                    }
            ) {
                val hueStops = remember {
                    listOf(
                        Color(0xFFFF0000),
                        Color(0xFFFFFF00),
                        Color(0xFF00FF00),
                        Color(0xFF00FFFF),
                        Color(0xFF0000FF),
                        Color(0xFFFF00FF),
                        Color(0xFFFF0000)
                    )
                }
                Canvas(modifier = Modifier.fillMaxSize()) {
                    drawRoundRect(
                        brush = Brush.horizontalGradient(hueStops),
                        cornerRadius = CornerRadius(size.height / 2f, size.height / 2f),
                        size = Size(size.width, size.height)
                    )
                    val hx = (hue.coerceIn(0f, 360f) / 360f) * size.width
                    val hy = size.height / 2f
                    drawCircle(
                        color = Color.Black.copy(alpha = 0.35f),
                        radius = 12.dp.toPx(),
                        center = Offset(hx.coerceIn(12.dp.toPx(), size.width - 12.dp.toPx()), hy)
                    )
                    drawCircle(
                        color = Color.White,
                        radius = 10.dp.toPx(),
                        center = Offset(hx.coerceIn(12.dp.toPx(), size.width - 12.dp.toPx()), hy)
                    )
                    drawCircle(
                        color = pureHueColor,
                        radius = 7.dp.toPx(),
                        center = Offset(hx.coerceIn(12.dp.toPx(), size.width - 12.dp.toPx()), hy)
                    )
                }
            }
        }

        // HEX input + live swatch preview + Reset button
        Row(
            modifier = Modifier.fillMaxWidth(),
            verticalAlignment = Alignment.CenterVertically,
            horizontalArrangement = Arrangement.spacedBy(10.dp)
        ) {
            Box(
                modifier = Modifier
                    .size(44.dp)
                    .clip(RoundedCornerShape(12.dp))
                    .background(selectedColor)
                    .border(0.75.dp, colors.border, RoundedCornerShape(12.dp))
            )
            OutlinedTextField(
                value = hexInput,
                onValueChange = onHexChanged,
                label = { Text("HEX") },
                isError = hexError,
                singleLine = true,
                textStyle = MonoStyle.copy(color = colors.textPrimary),
                shape = RoundedCornerShape(12.dp),
                keyboardOptions = KeyboardOptions(imeAction = ImeAction.Done),
                keyboardActions = KeyboardActions(onDone = {}),
                colors = OutlinedTextFieldDefaults.colors(
                    focusedBorderColor = colors.accent,
                    unfocusedBorderColor = colors.border,
                    focusedLabelColor = colors.accent,
                    cursorColor = colors.accent
                ),
                modifier = Modifier.weight(1f)
            )
            OutlinedButton(
                onClick = onResetDefault,
                shape = RoundedCornerShape(12.dp),
                border = BorderStroke(0.75.dp, colors.border),
                contentPadding = PaddingValues(horizontal = 12.dp, vertical = 12.dp)
            ) {
                Text("Default", color = colors.textPrimary, style = MaterialTheme.typography.labelLarge)
            }
        }

        val ratio = contrastRatio(colors.accent, colors.surface)
        Text(
            text = "Semantic contrast auto-tuned (${String.format("%.1f", ratio)}:1 on surface). Error, warning, and verified colors stay unchanged.",
            style = MaterialTheme.typography.bodySmall,
            color = colors.textSecondary
        )
    }
}
