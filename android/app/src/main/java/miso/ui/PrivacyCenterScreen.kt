package miso.ui

import android.Manifest
import android.content.pm.PackageManager
import android.os.Build
import androidx.activity.compose.BackHandler
import androidx.compose.foundation.BorderStroke
import androidx.compose.foundation.background
import androidx.compose.foundation.clickable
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
import androidx.compose.foundation.layout.width
import androidx.compose.foundation.lazy.LazyColumn
import androidx.compose.foundation.shape.CircleShape
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.material.icons.Icons
import androidx.compose.material.icons.automirrored.outlined.ArrowBack
import androidx.compose.material.icons.outlined.Bluetooth
import androidx.compose.material.icons.outlined.CloudUpload
import androidx.compose.material.icons.outlined.EnhancedEncryption
import androidx.compose.material.icons.outlined.Fingerprint
import androidx.compose.material.icons.outlined.Lock
import androidx.compose.material.icons.outlined.PhoneLocked
import androidx.compose.material.icons.outlined.Public
import androidx.compose.material.icons.outlined.ScreenshotMonitor
import androidx.compose.material.icons.outlined.Shield
import androidx.compose.material.icons.outlined.Storage
import androidx.compose.material.icons.outlined.VerifiedUser
import androidx.compose.material.icons.outlined.VisibilityOff
import androidx.compose.material.icons.outlined.WifiOff
import androidx.compose.material3.ExperimentalMaterial3Api
import androidx.compose.material3.Icon
import androidx.compose.material3.IconButton
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.Scaffold
import androidx.compose.material3.Surface
import androidx.compose.material3.Text
import androidx.compose.material3.TextButton
import androidx.compose.material3.TopAppBar
import androidx.compose.material3.TopAppBarDefaults
import androidx.compose.runtime.Composable
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.setValue
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.clip
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.graphics.vector.ImageVector
import androidx.compose.ui.platform.LocalContext
import androidx.compose.ui.unit.dp
import androidx.core.content.ContextCompat
import miso.MisoController
import miso.MisoUiState
import miso.core.InternetConnectionState
import miso.permissions.PermissionHelper

/**
 * Dedicated MISO Privacy & Security Center.
 * Displays strictly verified local device, cryptographic, Bluetooth, storage, and backup telemetry
 * without fabricated security scores or misleading claims.
 */
@OptIn(ExperimentalMaterial3Api::class)
@Composable
fun PrivacyCenterScreen(
    state: MisoUiState,
    onBack: () -> Unit,
    onManualLock: () -> Unit,
    onExportBackup: () -> Unit,
    onVerifyContacts: () -> Unit
) {
    val colors = MaterialTheme.miso
    val context = LocalContext.current
    val sec = state.securityStatus

    val hasBtPerm = remember(state.discoveryActive) { PermissionHelper.hasBluetoothPermissions(context) }
    val hasCamPerm = remember { PermissionHelper.hasCameraPermission(context) }
    val hasMicPerm = remember {
        ContextCompat.checkSelfPermission(context, Manifest.permission.RECORD_AUDIO) == PackageManager.PERMISSION_GRANTED
    }
    val hasNotifPerm = remember {
        if (Build.VERSION.SDK_INT >= Build.VERSION_CODES.TIRAMISU) {
            ContextCompat.checkSelfPermission(context, Manifest.permission.POST_NOTIFICATIONS) == PackageManager.PERMISSION_GRANTED
        } else {
            true
        }
    }

    var expandedExplainer by remember { mutableStateOf<String?>(null) }

    BackHandler(onBack = onBack)

    Scaffold(
        containerColor = colors.background,
        topBar = {
            TopAppBar(
                colors = TopAppBarDefaults.topAppBarColors(
                    containerColor = colors.background,
                    titleContentColor = colors.textPrimary,
                    navigationIconContentColor = colors.textPrimary
                ),
                navigationIcon = {
                    IconButton(onClick = onBack) {
                        Icon(Icons.AutoMirrored.Outlined.ArrowBack, contentDescription = "Back")
                    }
                },
                title = { Text("Privacy & Security Center", style = MaterialTheme.typography.titleLarge) }
            )
        }
    ) { padding ->
        LazyColumn(
            modifier = Modifier
                .fillMaxSize()
                .padding(padding),
            contentPadding = PaddingValues(start = 16.dp, end = 16.dp, top = 6.dp, bottom = 48.dp),
            verticalArrangement = Arrangement.spacedBy(18.dp)
        ) {
            // Honest architectural posture header
            item(key = "sec_posture") {
                Surface(
                    color = colors.surface,
                    shape = RoundedCornerShape(20.dp),
                    border = BorderStroke(0.75.dp, colors.border),
                    modifier = Modifier.fillMaxWidth()
                ) {
                    Column(
                        modifier = Modifier.padding(18.dp),
                        verticalArrangement = Arrangement.spacedBy(12.dp)
                    ) {
                        Row(
                            verticalAlignment = Alignment.CenterVertically,
                            horizontalArrangement = Arrangement.spacedBy(12.dp)
                        ) {
                            Box(
                                modifier = Modifier
                                    .size(44.dp)
                                    .clip(RoundedCornerShape(13.dp))
                                    .background(colors.accentSurface),
                                contentAlignment = Alignment.Center
                            ) {
                                Icon(
                                    imageVector = Icons.Outlined.Shield,
                                    contentDescription = null,
                                    tint = colors.accent,
                                    modifier = Modifier.size(22.dp)
                                )
                            }
                            Column(modifier = Modifier.weight(1f)) {
                                Text(
                                    text = "Accountless E2E Cryptography",
                                    style = MaterialTheme.typography.titleMedium,
                                    color = colors.textPrimary
                                )
                                Text(
                                    text = "No phone number · No cloud accounts · Same keys for Internet & Nearby",
                                    style = MaterialTheme.typography.bodySmall,
                                    color = colors.textSecondary
                                )
                            }
                        }

                        Row(
                            modifier = Modifier.fillMaxWidth(),
                            horizontalArrangement = Arrangement.spacedBy(8.dp)
                        ) {
                            TelemetryBadge(
                                label = "Verified contacts",
                                value = if (sec != null) "${sec.verifiedContacts}/${sec.totalContacts}" else "0/0",
                                accent = sec != null && sec.totalContacts > 0u && sec.verifiedContacts == sec.totalContacts,
                                modifier = Modifier.weight(1f)
                            )
                            TelemetryBadge(
                                label = "Olm sessions",
                                value = "${sec?.activeSessions ?: 0}",
                                accent = false,
                                modifier = Modifier.weight(1f)
                            )
                            TelemetryBadge(
                                label = "Mesh queue",
                                value = "${(sec?.pendingOwnPackets ?: 0u) + (sec?.queuedRelayPackets ?: 0u)}",
                                accent = false,
                                modifier = Modifier.weight(1f)
                            )
                        }
                    }
                }
            }

            // Live device & encryption telemetry
            item(key = "sec_telemetry") {
                Column(verticalArrangement = Arrangement.spacedBy(6.dp)) {
                    MisoSectionHeader(title = "Verified runtime status")
                    MisoGroupedSurface {
                        StatusDetailRow(
                            icon = Icons.Outlined.Fingerprint,
                            title = "Local identity",
                            value = if (state.hasIdentity) "Active · Keystore wrapped" else "Not created",
                            valueColor = if (state.hasIdentity) colors.positive else colors.warning
                        )
                        MisoHairline(startIndent = 52.dp)
                        StatusDetailRow(
                            icon = Icons.Outlined.EnhancedEncryption,
                            title = "Messaging encryption",
                            value = "Olm Double Ratchet + RFC 9180 HPKE",
                            valueColor = colors.textSecondary
                        )
                        MisoHairline(startIndent = 52.dp)
                        StatusDetailRow(
                            icon = Icons.Outlined.Storage,
                            title = "Encrypted database",
                            value = "XChaCha20-Poly1305 · ${formatByteSize(sec?.dbSizeBytes?.toLong() ?: 0L)}",
                            valueColor = colors.textSecondary
                        )
                        MisoHairline(startIndent = 52.dp)
                        StatusDetailRow(
                            icon = Icons.Outlined.Bluetooth,
                            title = "Bluetooth & mesh",
                            value = when {
                                state.prefs.invisibleMode -> "Invisible mode (not advertising)"
                                !state.bluetoothEnabled -> "Bluetooth radio off"
                                state.discoveryActive -> "Active · ${state.connectedPeers.size} linked · ${sec?.pendingOwnPackets ?: 0} pending"
                                else -> "Discovery paused"
                            },
                            valueColor = if (state.discoveryActive && !state.prefs.invisibleMode) colors.positive else colors.textSecondary
                        )
                        MisoHairline(startIndent = 52.dp)
                        StatusDetailRow(
                            icon = Icons.Outlined.Public,
                            title = "Internet messaging relay",
                            value = when {
                                state.transportStatus.relayUrl.isBlank() -> "Not configured (offline-only until set)"
                                state.transportStatus.transportMode.toInt() == MisoController.MODE_NEARBY ->
                                    "Paused in Nearby mode · ${state.transportStatus.relayUrl}"
                                state.transportStatus.internetState == InternetConnectionState.CONNECTED ->
                                    "Connected · opaque envelopes only"
                                state.transportStatus.internetState == InternetConnectionState.CONNECTING ||
                                    state.transportStatus.internetState == InternetConnectionState.AUTHENTICATING ->
                                    "Connecting · Ed25519 challenge auth"
                                !state.internetAvailable -> "No device internet connection"
                                else -> state.transportStatus.internetError ?: "Disconnected"
                            },
                            valueColor = if (state.transportStatus.internetState == InternetConnectionState.CONNECTED) {
                                colors.positive
                            } else {
                                colors.textSecondary
                            }
                        )
                        MisoHairline(startIndent = 52.dp)
                        StatusDetailRow(
                            icon = Icons.Outlined.CloudUpload,
                            title = "Encrypted backup",
                            value = if ((sec?.lastBackupAt ?: 0uL) > 0uL) {
                                "${formatTimestamp(sec!!.lastBackupAt.toLong())} · ${formatByteSize(sec.lastBackupSize.toLong())}"
                            } else {
                                "No backup recorded"
                            },
                            valueColor = if ((sec?.lastBackupAt ?: 0uL) > 0uL) colors.positive else colors.warning,
                            actionLabel = "Export",
                            onAction = onExportBackup
                        )
                        MisoHairline(startIndent = 52.dp)
                        StatusDetailRow(
                            icon = Icons.Outlined.PhoneLocked,
                            title = "App lock",
                            value = if (state.prefs.appLockEnabled) "Enabled" else "Off",
                            valueColor = if (state.prefs.appLockEnabled) colors.positive else colors.textSecondary,
                            actionLabel = if (state.prefs.appLockEnabled) "Lock now" else null,
                            onAction = if (state.prefs.appLockEnabled) onManualLock else null
                        )
                        MisoHairline(startIndent = 52.dp)
                        StatusDetailRow(
                            icon = Icons.Outlined.ScreenshotMonitor,
                            title = "Screenshot protection",
                            value = if (state.prefs.screenshotProtection) "FLAG_SECURE active" else "Off",
                            valueColor = if (state.prefs.screenshotProtection) colors.positive else colors.textSecondary
                        )
                        MisoHairline(startIndent = 52.dp)
                        StatusDetailRow(
                            icon = Icons.Outlined.VerifiedUser,
                            title = "Identity verification",
                            value = "${sec?.verifiedContacts ?: 0} verified · ${sec?.blockedContacts ?: 0} blocked",
                            valueColor = colors.textSecondary,
                            actionLabel = "Review",
                            onAction = onVerifyContacts
                        )
                    }
                }
            }

            // Permissions audit
            item(key = "sec_permissions") {
                Column(verticalArrangement = Arrangement.spacedBy(6.dp)) {
                    MisoSectionHeader(title = "Android permissions")
                    MisoGroupedSurface {
                        PermissionAuditRow("Bluetooth (Nearby BLE)", hasBtPerm, "Requested only when enabling discovery")
                        MisoHairline(startIndent = 16.dp)
                        PermissionAuditRow("Camera (QR scanner)", hasCamPerm, "Requested only when scanning an invite")
                        MisoHairline(startIndent = 16.dp)
                        PermissionAuditRow("Microphone (Voice notes)", hasMicPerm, "Requested only when recording audio")
                        MisoHairline(startIndent = 16.dp)
                        PermissionAuditRow("Notifications", hasNotifPerm, "Local alerts only — never push servers")
                    }
                }
            }

            // Plain-language honest security explainers
            item(key = "sec_explainers") {
                Column(verticalArrangement = Arrangement.spacedBy(6.dp)) {
                    MisoSectionHeader(title = "How MISO protects you")
                    MisoGroupedSurface {
                        val topics = listOf(
                            "End-to-end encryption & forward secrecy" to
                                "Every 1-to-1 message is encrypted with vodozemac Olm (3DH + Double Ratchet) inside an RFC 9180 HPKE envelope sealed to the recipient's mailbox key. Intermediate Bluetooth relay phones only hold padded ciphertext and cannot read messages or identify senders.",
                            "Identity verification & key changes" to
                                "Scanning a QR invite in person or comparing 60-digit safety numbers verifies you are talking to the right device. MISO refuses to silently swap a contact's Curve25519 key for an existing Ed25519 identity.",
                            "Private keys & local database" to
                                "Your local SQLite database is encrypted field-by-field with XChaCha20-Poly1305 under a 256-bit key wrapped by Android Keystore (TEE/StrongBox). Cloud auto-backup is disabled.",
                            "Backups & recovery limitations" to
                                "Exported .misobak files use Argon2id (64 MiB) + XChaCha20-Poly1305 independent of Android Keystore so they restore cleanly on a new phone. Because MISO has no servers, losing both your phone and backups permanently loses access.",
                            "Dual-mode privacy (Internet vs Nearby)" to
                                "Both modes use the same local cryptographic identity and end-to-end encryption (Olm + HPKE). In Internet mode, the minimal Rust relay only routes opaque encrypted envelopes temporarily when recipients are offline — it never has plaintext or private keys, though it may still observe connection IP addresses, timing, and routing IDs. In Nearby mode, MISO communicates purely over Bluetooth with zero internet or relay servers.",
                            "Bluetooth privacy & metadata limitations" to
                                "BLE advertisements carry only a random 8-byte ID rotated every 15 minutes — never your name or keys. Invisible mode stops advertising completely, though active Bluetooth scanning or OS radio activity can still be observed by nearby RF monitors."
                        )
                        topics.forEachIndexed { idx, (title, body) ->
                            if (idx > 0) MisoHairline(startIndent = 16.dp)
                            val open = expandedExplainer == title
                            Column(
                                modifier = Modifier
                                    .fillMaxWidth()
                                    .clickable { expandedExplainer = if (open) null else title }
                                    .padding(horizontal = 16.dp, vertical = 13.dp),
                                verticalArrangement = Arrangement.spacedBy(6.dp)
                            ) {
                                Row(
                                    modifier = Modifier.fillMaxWidth(),
                                    horizontalArrangement = Arrangement.SpaceBetween,
                                    verticalAlignment = Alignment.CenterVertically
                                ) {
                                    Text(
                                        text = title,
                                        style = MaterialTheme.typography.titleSmall,
                                        color = colors.textPrimary,
                                        modifier = Modifier.weight(1f)
                                    )
                                    Text(
                                        text = if (open) "Hide" else "Read",
                                        style = MaterialTheme.typography.labelMedium,
                                        color = colors.accent
                                    )
                                }
                                if (open) {
                                    Text(
                                        text = body,
                                        style = MaterialTheme.typography.bodySmall,
                                        color = colors.textSecondary
                                    )
                                }
                            }
                        }
                    }
                }
            }
        }
    }
}

@Composable
private fun TelemetryBadge(
    label: String,
    value: String,
    accent: Boolean,
    modifier: Modifier = Modifier
) {
    val colors = MaterialTheme.miso
    Column(
        modifier = modifier
            .clip(RoundedCornerShape(12.dp))
            .background(if (accent) colors.positiveSurface else colors.surfaceSecondary)
            .padding(horizontal = 10.dp, vertical = 10.dp),
        verticalArrangement = Arrangement.spacedBy(2.dp)
    ) {
        Text(
            text = value,
            style = MaterialTheme.typography.titleMedium,
            color = if (accent) colors.positive else colors.textPrimary
        )
        Text(
            text = label,
            style = MaterialTheme.typography.labelSmall,
            color = colors.textSecondary
        )
    }
}

@Composable
private fun StatusDetailRow(
    icon: ImageVector,
    title: String,
    value: String,
    valueColor: Color,
    actionLabel: String? = null,
    onAction: (() -> Unit)? = null
) {
    val colors = MaterialTheme.miso
    Row(
        modifier = Modifier
            .fillMaxWidth()
            .padding(horizontal = 16.dp, vertical = 12.dp),
        verticalAlignment = Alignment.CenterVertically
    ) {
        Icon(
            imageVector = icon,
            contentDescription = null,
            tint = colors.textSecondary,
            modifier = Modifier.size(20.dp)
        )
        Spacer(modifier = Modifier.width(14.dp))
        Column(modifier = Modifier.weight(1f)) {
            Text(title, style = MaterialTheme.typography.titleSmall, color = colors.textPrimary)
            Spacer(modifier = Modifier.height(2.dp))
            Text(value, style = MaterialTheme.typography.bodySmall, color = valueColor)
        }
        if (actionLabel != null && onAction != null) {
            TextButton(onClick = onAction) {
                Text(actionLabel, color = colors.accent)
            }
        }
    }
}

@Composable
private fun PermissionAuditRow(title: String, granted: Boolean, note: String) {
    val colors = MaterialTheme.miso
    Row(
        modifier = Modifier
            .fillMaxWidth()
            .padding(horizontal = 16.dp, vertical = 11.dp),
        verticalAlignment = Alignment.CenterVertically,
        horizontalArrangement = Arrangement.SpaceBetween
    ) {
        Column(modifier = Modifier.weight(1f)) {
            Text(title, style = MaterialTheme.typography.titleSmall, color = colors.textPrimary)
            Text(note, style = MaterialTheme.typography.bodySmall, color = colors.textSecondary)
        }
        Spacer(modifier = Modifier.width(10.dp))
        Box(
            modifier = Modifier
                .clip(CircleShape)
                .background(if (granted) colors.positiveSurface else colors.surfaceSecondary)
                .padding(horizontal = 9.dp, vertical = 4.dp)
        ) {
            Text(
                text = if (granted) "Granted" else "Not granted",
                style = MaterialTheme.typography.labelSmall,
                color = if (granted) colors.positive else colors.textSecondary
            )
        }
    }
}
