package miso.ui

import androidx.compose.animation.animateColorAsState
import androidx.compose.animation.core.tween
import androidx.compose.foundation.BorderStroke
import androidx.compose.foundation.background
import androidx.compose.foundation.clickable
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.Spacer
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.height
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.size
import androidx.compose.foundation.layout.width
import androidx.compose.foundation.shape.CircleShape
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.material.icons.Icons
import androidx.compose.material.icons.outlined.Bluetooth
import androidx.compose.material.icons.outlined.Public
import androidx.compose.material3.AlertDialog
import androidx.compose.material3.Button
import androidx.compose.material3.ButtonDefaults
import androidx.compose.material3.Icon
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.OutlinedTextField
import androidx.compose.material3.OutlinedTextFieldDefaults
import androidx.compose.material3.Surface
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
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.hapticfeedback.HapticFeedbackType
import androidx.compose.ui.platform.LocalHapticFeedback
import androidx.compose.ui.text.style.TextOverflow
import androidx.compose.ui.unit.dp
import miso.MisoController
import miso.MisoUiState
import miso.core.InternetConnectionState

/**
 * Clean dual-mode selector allowing seamless switching between:
 * - INTERNET: Global messaging through the accountless encrypted relay.
 * - NEARBY: Offline device-to-device and mesh messaging over Bluetooth.
 *
 * Switching modes preserves the same local identity, contacts, and conversation history.
 */
@Composable
fun TransportModeCard(
    state: MisoUiState,
    onSelectMode: (Int) -> Unit,
    onConfigureRelay: () -> Unit,
    onReconnectRelay: () -> Unit,
    onToggleDiscovery: (Boolean) -> Unit,
    modifier: Modifier = Modifier
) {
    val colors = MaterialTheme.miso
    val haptic = LocalHapticFeedback.current
    val hapticsOn = LocalHapticsEnabled.current
    val currentMode = state.transportStatus.transportMode.toInt()
    val isInternetMode = currentMode == MisoController.MODE_INTERNET
    val relayUrl = state.transportStatus.relayUrl.trim()

    Surface(
        color = colors.surface,
        shape = RoundedCornerShape(18.dp),
        border = BorderStroke(0.75.dp, colors.border),
        modifier = modifier.fillMaxWidth()
    ) {
        Column(
            modifier = Modifier.padding(12.dp),
            verticalArrangement = Arrangement.spacedBy(10.dp)
        ) {
            // Segmented INTERNET / NEARBY mode toggle
            Row(
                modifier = Modifier
                    .fillMaxWidth()
                    .clip(RoundedCornerShape(12.dp))
                    .background(colors.surfaceSecondary)
                    .padding(4.dp),
                horizontalArrangement = Arrangement.spacedBy(4.dp)
            ) {
                ModeSegment(
                    selected = isInternetMode,
                    icon = Icons.Outlined.Public,
                    title = "INTERNET",
                    subtitle = "Global messaging",
                    onClick = {
                        if (!isInternetMode) {
                            haptic.performIfEnabled(hapticsOn, HapticFeedbackType.TextHandleMove)
                            onSelectMode(MisoController.MODE_INTERNET)
                        }
                    },
                    modifier = Modifier.weight(1f)
                )
                ModeSegment(
                    selected = !isInternetMode,
                    icon = Icons.Outlined.Bluetooth,
                    title = "NEARBY",
                    subtitle = "Offline Bluetooth",
                    onClick = {
                        if (isInternetMode) {
                            haptic.performIfEnabled(hapticsOn, HapticFeedbackType.TextHandleMove)
                            onSelectMode(MisoController.MODE_NEARBY)
                        }
                    },
                    modifier = Modifier.weight(1f)
                )
            }

            // Live, honest connectivity status row for the active mode
            Row(
                modifier = Modifier
                    .fillMaxWidth()
                    .padding(horizontal = 4.dp),
                verticalAlignment = Alignment.CenterVertically,
                horizontalArrangement = Arrangement.SpaceBetween
            ) {
                val (dotColor, statusText, actionLabel, onAction) = if (isInternetMode) {
                    when {
                        relayUrl.isEmpty() -> StatusTuple(
                            colors.warning,
                            "Set a relay URL to message over the internet",
                            "Set relay",
                            onConfigureRelay
                        )
                        !state.internetAvailable -> StatusTuple(
                            colors.textTertiary,
                            "No internet · messages queue until online",
                            if (state.discoveryActive) null else "Nearby",
                            { onSelectMode(MisoController.MODE_NEARBY) }
                        )
                        state.transportStatus.internetState == InternetConnectionState.CONNECTED -> {
                            val online = state.transportStatus.internetOnlineContacts.toInt()
                            val detail = if (online > 0) {
                                "Relay connected · $online contact${if (online == 1) "" else "s"} online"
                            } else {
                                "Relay connected · ready globally"
                            }
                            StatusTuple(colors.positive, detail, null, null)
                        }
                        state.transportStatus.internetState == InternetConnectionState.CONNECTING ||
                            state.transportStatus.internetState == InternetConnectionState.AUTHENTICATING -> StatusTuple(
                            colors.warning,
                            "Connecting to encrypted relay...",
                            null,
                            null
                        )
                        state.transportStatus.internetState == InternetConnectionState.ERROR -> StatusTuple(
                            colors.destructive,
                            state.transportStatus.internetError ?: "Relay unreachable",
                            "Retry",
                            onReconnectRelay
                        )
                        else -> StatusTuple(
                            colors.warning,
                            "Relay disconnected",
                            "Connect",
                            onReconnectRelay
                        )
                    }
                } else {
                    when {
                        state.prefs.invisibleMode -> StatusTuple(
                            colors.textTertiary,
                            "Invisible mode · Bluetooth advertising paused",
                            "Start",
                            { onToggleDiscovery(true) }
                        )
                        !state.bluetoothEnabled -> StatusTuple(
                            colors.textTertiary,
                            "Bluetooth is off · turn on phone Bluetooth",
                            null,
                            null
                        )
                        state.discoveryActive -> {
                            val linked = state.connectedPeers.size
                            val detail = if (linked > 0) {
                                "$linked nearby linked · offline mesh ready"
                            } else {
                                "Scanning nearby MISO devices (offline)"
                            }
                            StatusTuple(colors.positive, detail, "Pause", { onToggleDiscovery(false) })
                        }
                        else -> StatusTuple(
                            colors.warning,
                            "Bluetooth discovery off · tap to scan nearby",
                            "Start",
                            { onToggleDiscovery(true) }
                        )
                    }
                }

                Row(
                    verticalAlignment = Alignment.CenterVertically,
                    horizontalArrangement = Arrangement.spacedBy(8.dp),
                    modifier = Modifier.weight(1f)
                ) {
                    Box(
                        modifier = Modifier
                            .size(8.dp)
                            .clip(CircleShape)
                            .background(dotColor)
                    )
                    Text(
                        text = statusText,
                        style = MaterialTheme.typography.bodySmall,
                        color = colors.textSecondary,
                        maxLines = 1,
                        overflow = TextOverflow.Ellipsis
                    )
                }

                if (actionLabel != null && onAction != null) {
                    Spacer(modifier = Modifier.width(8.dp))
                    Text(
                        text = actionLabel,
                        style = MaterialTheme.typography.labelMedium,
                        color = colors.accent,
                        modifier = Modifier
                            .clip(RoundedCornerShape(8.dp))
                            .clickable(onClick = onAction)
                            .padding(horizontal = 8.dp, vertical = 4.dp)
                    )
                }
            }
        }
    }
}

private data class StatusTuple(
    val dotColor: Color,
    val statusText: String,
    val actionLabel: String?,
    val onAction: (() -> Unit)?
)

@Composable
private fun ModeSegment(
    selected: Boolean,
    icon: androidx.compose.ui.graphics.vector.ImageVector,
    title: String,
    subtitle: String,
    onClick: () -> Unit,
    modifier: Modifier = Modifier
) {
    val colors = MaterialTheme.miso
    val bg by animateColorAsState(
        targetValue = if (selected) colors.surface else Color.Transparent,
        animationSpec = tween(160),
        label = "modeSegBg"
    )
    val tint by animateColorAsState(
        targetValue = if (selected) colors.accent else colors.textSecondary,
        animationSpec = tween(160),
        label = "modeSegTint"
    )

    Surface(
        color = bg,
        shape = RoundedCornerShape(9.dp),
        border = if (selected) BorderStroke(0.75.dp, colors.border) else null,
        modifier = modifier
            .clip(RoundedCornerShape(9.dp))
            .clickable(onClick = onClick)
    ) {
        Row(
            modifier = Modifier
                .fillMaxWidth()
                .padding(horizontal = 10.dp, vertical = 9.dp),
            verticalAlignment = Alignment.CenterVertically,
            horizontalArrangement = Arrangement.spacedBy(8.dp)
        ) {
            Icon(
                imageVector = icon,
                contentDescription = null,
                tint = tint,
                modifier = Modifier.size(18.dp)
            )
            Column(modifier = Modifier.weight(1f)) {
                Text(
                    text = title,
                    style = MaterialTheme.typography.labelLarge,
                    color = if (selected) colors.textPrimary else colors.textSecondary,
                    maxLines = 1
                )
                Text(
                    text = subtitle,
                    style = MaterialTheme.typography.labelSmall,
                    color = colors.textTertiary,
                    maxLines = 1,
                    overflow = TextOverflow.Ellipsis
                )
            }
        }
    }
}

@Composable
fun RelayServerDialog(
    currentUrl: String,
    onSave: (String) -> Unit,
    onDismiss: () -> Unit
) {
    val colors = MaterialTheme.miso
    var input by remember(currentUrl) { mutableStateOf(currentUrl) }
    val trimmed = input.trim()
    val valid = trimmed.isEmpty() || trimmed.startsWith("wss://") || trimmed.startsWith("ws://")

    AlertDialog(
        onDismissRequest = onDismiss,
        containerColor = colors.surface,
        title = { Text("Internet relay server") },
        text = {
            Column(verticalArrangement = Arrangement.spacedBy(10.dp)) {
                Text(
                    text = "Enter a MISO WebSocket relay URL (use wss:// in production or ws://<lan-ip>:8443 for local testing). Messages stay end-to-end encrypted; the relay only routes opaque envelopes and may observe connection IP, timing, and routing IDs.",
                    style = MaterialTheme.typography.bodySmall,
                    color = colors.textSecondary
                )
                OutlinedTextField(
                    value = input,
                    onValueChange = { input = it },
                    label = { Text("Relay URL") },
                    placeholder = { Text("wss://relay.example.com/ws") },
                    singleLine = true,
                    isError = !valid,
                    supportingText = {
                        if (!valid) {
                            Text("Must start with wss:// or ws:// (or leave blank to disable)")
                        }
                    },
                    colors = OutlinedTextFieldDefaults.colors(
                        focusedBorderColor = colors.accent,
                        unfocusedBorderColor = colors.border,
                        focusedLabelColor = colors.accent
                    ),
                    modifier = Modifier.fillMaxWidth()
                )
            }
        },
        confirmButton = {
            Button(
                onClick = { onSave(trimmed) },
                enabled = valid,
                colors = ButtonDefaults.buttonColors(containerColor = colors.accent)
            ) {
                Text("Save")
            }
        },
        dismissButton = {
            Row {
                if (currentUrl.isNotBlank()) {
                    TextButton(onClick = { onSave("") }) {
                        Text("Clear", color = colors.destructive)
                    }
                }
                TextButton(onClick = onDismiss) {
                    Text("Cancel")
                }
            }
        }
    )
}
