package miso.ui

import androidx.compose.animation.AnimatedVisibility
import androidx.compose.animation.core.tween
import androidx.compose.animation.fadeIn
import androidx.compose.animation.slideInVertically
import androidx.compose.foundation.BorderStroke
import androidx.compose.foundation.background
import androidx.compose.foundation.border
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
import androidx.compose.foundation.layout.navigationBarsPadding
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.size
import androidx.compose.foundation.layout.width
import androidx.compose.foundation.lazy.LazyColumn
import androidx.compose.foundation.shape.CircleShape
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.material.icons.Icons
import androidx.compose.material.icons.outlined.Block
import androidx.compose.material.icons.outlined.Bluetooth
import androidx.compose.material.icons.outlined.Check
import androidx.compose.material.icons.outlined.ChevronRight
import androidx.compose.material.icons.outlined.CleaningServices
import androidx.compose.material.icons.outlined.CloudDownload
import androidx.compose.material.icons.outlined.CloudUpload
import androidx.compose.material.icons.outlined.DeleteForever
import androidx.compose.material.icons.outlined.Edit
import androidx.compose.material.icons.outlined.Fingerprint
import androidx.compose.material.icons.outlined.Lock
import androidx.compose.material.icons.outlined.NotificationsNone
import androidx.compose.material.icons.outlined.Palette
import androidx.compose.material.icons.outlined.PhoneAndroid
import androidx.compose.material.icons.outlined.Public
import androidx.compose.material.icons.outlined.QrCode2
import androidx.compose.material.icons.outlined.QrCodeScanner
import androidx.compose.material.icons.outlined.Refresh
import androidx.compose.material.icons.outlined.Schedule
import androidx.compose.material.icons.outlined.Shield
import androidx.compose.material.icons.outlined.Storage
import androidx.compose.material.icons.outlined.Timer
import androidx.compose.material.icons.outlined.VerifiedUser
import androidx.compose.material.icons.outlined.VisibilityOff
import androidx.compose.material3.AlertDialog
import androidx.compose.material3.Button
import androidx.compose.material3.ButtonDefaults
import androidx.compose.material3.ExperimentalMaterial3Api
import androidx.compose.material3.Icon
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.ModalBottomSheet
import androidx.compose.material3.OutlinedTextField
import androidx.compose.material3.OutlinedTextFieldDefaults
import androidx.compose.material3.Surface
import androidx.compose.material3.Switch
import androidx.compose.material3.SwitchDefaults
import androidx.compose.material3.Text
import androidx.compose.material3.TextButton
import androidx.compose.material3.rememberModalBottomSheetState
import androidx.compose.runtime.Composable
import androidx.compose.runtime.LaunchedEffect
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.rememberCoroutineScope
import androidx.compose.runtime.setValue
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.clip
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.graphics.vector.ImageVector
import androidx.compose.ui.platform.LocalContext
import androidx.compose.ui.text.input.PasswordVisualTransformation
import androidx.compose.ui.text.style.TextOverflow
import androidx.compose.ui.unit.dp
import kotlinx.coroutines.delay
import kotlinx.coroutines.launch
import miso.MisoController
import miso.MisoUiState
import miso.core.ContactInfo
import miso.core.InternetConnectionState

private val LockTimeoutOptions = listOf(
    0L to "Immediately",
    60L to "After 1 minute",
    300L to "After 5 minutes",
    900L to "After 15 minutes"
)

private val NotificationPreviewOptions = listOf(
    0 to ("Hidden (private)" to "Shows \"New encrypted message\" only"),
    1 to ("Sender name only" to "Shows contact name without message text"),
    2 to ("Full preview" to "Shows contact name and message preview")
)

@OptIn(ExperimentalMaterial3Api::class)
@Composable
fun SettingsScreen(
    state: MisoUiState,
    onOpenAppearance: () -> Unit,
    onOpenPrivacyCenter: () -> Unit,
    onSetTransportMode: (Int) -> Unit,
    onSetAutoFallbackNearby: (Boolean) -> Unit,
    onSetRelayUrl: (String) -> Unit,
    onReconnectRelay: () -> Unit,
    onToggleDiscovery: (Boolean) -> Unit,
    onSetDiscoverable: (Boolean) -> Unit,
    onSetInvisibleMode: (Boolean) -> Unit,
    onUpdateNickname: (String) -> Unit,
    onShowMyInvite: () -> Unit,
    onAddInvite: () -> Unit,
    onRequestExportBackup: (String) -> Unit,
    onRequestRestoreBackup: (String) -> Unit,
    onVerifyContact: suspend (String) -> String?,
    onSetContactVerified: (String, Boolean) -> Unit,
    onOpenBlockedContacts: () -> Unit,
    onUpdateThemeMode: (ThemeMode) -> Unit,
    onSetAppLockEnabled: (Boolean) -> Unit,
    onSetAppLockTimeoutSecs: (Long) -> Unit,
    onManualLock: () -> Unit,
    onSetScreenshotProtection: (Boolean) -> Unit,
    onSetNotificationPreviewMode: (Int) -> Unit,
    onSetNotificationsEnabled: (Boolean) -> Unit,
    onSetDefaultDisappearing: (Long) -> Unit,
    onClearAttachmentCache: () -> Unit,
    onWipeAllData: () -> Unit
) {
    val colors = MaterialTheme.miso
    val context = LocalContext.current
    val scope = rememberCoroutineScope()
    val reducedMotion = rememberReducedMotion()
    val identity = state.identity
    val currentTheme = ThemeMode.fromCode(state.prefs.themeMode.toInt())
    val activeAccent = state.prefs.accentColorArgb.toInt()
    val activePresetName = remember(activeAccent) {
        MisoAccentPresets.firstOrNull { (it.argb and 0xFFFFFF) == (activeAccent and 0xFFFFFF) }?.name
            ?: colorToHex(activeAccent)
    }
    val deviceAuthAvailable = remember(context) {
        DeviceAuthHelper.isDeviceAuthenticationAvailable(context)
    }

    var entered by remember { mutableStateOf(reducedMotion) }
    LaunchedEffect(Unit) {
        if (!entered) {
            delay(16)
            entered = true
        }
    }

    var editNickDialog by remember { mutableStateOf(false) }
    var backupPassDialog by remember { mutableStateOf(false) }
    var restorePassDialog by remember { mutableStateOf(false) }
    var migrationDialog by remember { mutableStateOf(false) }
    var wipeDialog by remember { mutableStateOf(false) }
    var disappearingSheet by remember { mutableStateOf(false) }
    var lockTimeoutSheet by remember { mutableStateOf(false) }
    var notifPreviewSheet by remember { mutableStateOf(false) }
    var verifyContactsSheet by remember { mutableStateOf(false) }
    var verifyTarget by remember { mutableStateOf<Pair<ContactInfo, String>?>(null) }
    var relayUrlDialog by remember { mutableStateOf(false) }

    val blockedCount = remember(state.contacts) { state.contacts.count { it.blocked } }
    val verifiedCount = remember(state.contacts) { state.contacts.count { it.verified && !it.blocked } }
    val mutedCount = remember(state.contacts) { state.contacts.count { it.muted && !it.blocked } }
    val sec = state.securityStatus

    LazyColumn(
        modifier = Modifier.fillMaxSize(),
        contentPadding = PaddingValues(start = 16.dp, end = 16.dp, top = 4.dp, bottom = 116.dp),
        verticalArrangement = Arrangement.spacedBy(18.dp)
    ) {
        // 0. COMMUNICATION & RELAY (Dual-mode Internet + Nearby Bluetooth)
        item(key = "sec_communication") {
            StaggeredSection(visible = entered, index = 0, reducedMotion = reducedMotion) {
                Column(verticalArrangement = Arrangement.spacedBy(6.dp)) {
                    MisoSectionHeader(title = "Communication & Relay")
                    TransportModeCard(
                        state = state,
                        onSelectMode = onSetTransportMode,
                        onConfigureRelay = { relayUrlDialog = true },
                        onReconnectRelay = onReconnectRelay,
                        onToggleDiscovery = onToggleDiscovery
                    )
                    Spacer(modifier = Modifier.height(4.dp))
                    MisoGroupedSurface {
                        val relayUrl = state.transportStatus.relayUrl.trim()
                        val relaySubtitle = when {
                            relayUrl.isEmpty() -> "Not configured · tap to add a self-hosted or LAN relay"
                            state.transportStatus.internetState == InternetConnectionState.CONNECTED ->
                                "Connected · $relayUrl"
                            state.transportStatus.internetState == InternetConnectionState.CONNECTING ||
                                state.transportStatus.internetState == InternetConnectionState.AUTHENTICATING ->
                                "Connecting · $relayUrl"
                            state.transportStatus.internetState == InternetConnectionState.ERROR ->
                                "${state.transportStatus.internetError ?: "Error"} · $relayUrl"
                            else -> relayUrl
                        }
                        SettingsNavRow(
                            icon = Icons.Outlined.Public,
                            title = "Internet relay server",
                            subtitle = relaySubtitle,
                            trailing = if (relayUrl.isEmpty()) "Set" else "Edit",
                            onClick = { relayUrlDialog = true }
                        )
                        if (relayUrl.isNotEmpty() && state.transportStatus.transportMode.toInt() == MisoController.MODE_INTERNET) {
                            MisoHairline(startIndent = 16.dp)
                            SettingsNavRow(
                                icon = Icons.Outlined.Refresh,
                                title = "Reconnect to relay",
                                subtitle = if (state.internetAvailable) {
                                    "Re-establish TLS WebSocket connection and sync queued envelopes."
                                } else {
                                    "Waiting for device internet connection."
                                },
                                onClick = onReconnectRelay
                            )
                        }
                        MisoHairline(startIndent = 16.dp)
                        SettingsSwitchRow(
                            title = "Automatic Nearby fallback",
                            subtitle = "If internet is unavailable, route messages over active Bluetooth links without enabling Bluetooth silently.",
                            checked = state.transportStatus.autoFallbackNearby,
                            onCheckedChange = onSetAutoFallbackNearby
                        )
                    }
                }
            }
        }

        // 1. APPEARANCE
        item(key = "sec_appearance") {
            StaggeredSection(visible = entered, index = 0, reducedMotion = reducedMotion) {
                Column(verticalArrangement = Arrangement.spacedBy(6.dp)) {
                    MisoSectionHeader(title = "Appearance")
                    MisoGroupedSurface {
                        // Dedicated Appearance Studio entry with live swatch preview
                        Row(
                            modifier = Modifier
                                .fillMaxWidth()
                                .clickable(onClick = onOpenAppearance)
                                .padding(horizontal = 16.dp, vertical = 14.dp),
                            verticalAlignment = Alignment.CenterVertically
                        ) {
                            Box(
                                modifier = Modifier
                                    .size(36.dp)
                                    .clip(RoundedCornerShape(11.dp))
                                    .background(colors.accentSurface),
                                contentAlignment = Alignment.Center
                            ) {
                                Icon(
                                    imageVector = Icons.Outlined.Palette,
                                    contentDescription = null,
                                    tint = colors.accent,
                                    modifier = Modifier.size(19.dp)
                                )
                            }
                            Spacer(modifier = Modifier.width(14.dp))
                            Column(modifier = Modifier.weight(1f)) {
                                Text(
                                    text = "Theme & accent colors",
                                    style = MaterialTheme.typography.titleSmall,
                                    color = colors.textPrimary
                                )
                                Spacer(modifier = Modifier.height(2.dp))
                                Text(
                                    text = "${currentTheme.label} · $activePresetName · text & motion",
                                    style = MaterialTheme.typography.bodySmall,
                                    color = colors.textSecondary
                                )
                            }
                            Box(
                                modifier = Modifier
                                    .size(20.dp)
                                    .clip(CircleShape)
                                    .background(Color(activeAccent))
                                    .border(1.dp, colors.border, CircleShape)
                            )
                            Spacer(modifier = Modifier.width(6.dp))
                            Icon(
                                Icons.Outlined.ChevronRight,
                                contentDescription = null,
                                tint = colors.textTertiary,
                                modifier = Modifier.size(18.dp)
                            )
                        }

                        MisoHairline(startIndent = 16.dp)

                        // Quick Light / Dark / System switcher right inside Settings
                        Row(
                            modifier = Modifier
                                .fillMaxWidth()
                                .padding(horizontal = 16.dp, vertical = 12.dp)
                                .clip(RoundedCornerShape(12.dp))
                                .background(colors.surfaceSecondary)
                                .padding(4.dp),
                            horizontalArrangement = Arrangement.spacedBy(4.dp)
                        ) {
                            ThemeMode.entries.forEach { mode ->
                                val selected = mode == currentTheme
                                Surface(
                                    color = if (selected) colors.surface else Color.Transparent,
                                    shape = RoundedCornerShape(9.dp),
                                    border = if (selected) BorderStroke(0.75.dp, colors.border) else null,
                                    modifier = Modifier
                                        .weight(1f)
                                        .clip(RoundedCornerShape(9.dp))
                                        .clickable { onUpdateThemeMode(mode) }
                                ) {
                                    Box(
                                        modifier = Modifier.padding(vertical = 8.dp),
                                        contentAlignment = Alignment.Center
                                    ) {
                                        Text(
                                            text = mode.label,
                                            style = MaterialTheme.typography.labelLarge,
                                            color = if (selected) colors.accent else colors.textSecondary
                                        )
                                    }
                                }
                            }
                        }
                    }
                }
            }
        }

        // 2. PRIVACY
        item(key = "sec_privacy") {
            StaggeredSection(visible = entered, index = 1, reducedMotion = reducedMotion) {
                Column(verticalArrangement = Arrangement.spacedBy(6.dp)) {
                    MisoSectionHeader(title = "Privacy")
                    MisoGroupedSurface {
                        SettingsSwitchRow(
                            title = "Invisible mode",
                            subtitle = "Stop advertising over Bluetooth so nearby devices cannot discover you. Existing chats stay intact.",
                            checked = state.prefs.invisibleMode,
                            onCheckedChange = onSetInvisibleMode
                        )
                        MisoHairline(startIndent = 16.dp)
                        SettingsSwitchRow(
                            title = "Share profile when connected",
                            subtitle = "Turn off to relay encrypted packets anonymously without revealing your name.",
                            checked = state.discoverable && !state.prefs.invisibleMode,
                            enabled = !state.prefs.invisibleMode,
                            onCheckedChange = onSetDiscoverable
                        )
                        MisoHairline(startIndent = 16.dp)
                        SettingsSwitchRow(
                            title = "Screenshot protection",
                            subtitle = "Blocks system screenshots and recent-apps thumbnails (cannot prevent external cameras).",
                            checked = state.prefs.screenshotProtection,
                            onCheckedChange = onSetScreenshotProtection
                        )
                        MisoHairline(startIndent = 16.dp)
                        SettingsNavRow(
                            icon = Icons.Outlined.Timer,
                            title = "Default disappearing messages",
                            subtitle = "Automatically expire new messages after a set time.",
                            trailing = formatDisappearingDuration(state.prefs.defaultDisappearingSecs.toLong()),
                            onClick = { disappearingSheet = true }
                        )
                        MisoHairline(startIndent = 16.dp)
                        SettingsNavRow(
                            icon = Icons.Outlined.Block,
                            title = "Blocked contacts",
                            subtitle = "Manage identities blocked on this device.",
                            trailing = if (blockedCount > 0) blockedCount.toString() else "None",
                            onClick = onOpenBlockedContacts
                        )
                    }
                }
            }
        }

        // 3. SECURITY
        item(key = "sec_security") {
            StaggeredSection(visible = entered, index = 2, reducedMotion = reducedMotion) {
                Column(verticalArrangement = Arrangement.spacedBy(6.dp)) {
                    MisoSectionHeader(title = "Security")
                    MisoGroupedSurface {
                        // Dedicated Privacy & Security Center card row
                        Row(
                            modifier = Modifier
                                .fillMaxWidth()
                                .clickable(onClick = onOpenPrivacyCenter)
                                .padding(horizontal = 16.dp, vertical = 14.dp),
                            verticalAlignment = Alignment.CenterVertically
                        ) {
                            Box(
                                modifier = Modifier
                                    .size(36.dp)
                                    .clip(RoundedCornerShape(11.dp))
                                    .background(colors.positiveSurface),
                                contentAlignment = Alignment.Center
                            ) {
                                Icon(
                                    imageVector = Icons.Outlined.Shield,
                                    contentDescription = null,
                                    tint = colors.positive,
                                    modifier = Modifier.size(19.dp)
                                )
                            }
                            Spacer(modifier = Modifier.width(14.dp))
                            Column(modifier = Modifier.weight(1f)) {
                                Text(
                                    text = "Privacy & Security Center",
                                    style = MaterialTheme.typography.titleSmall,
                                    color = colors.textPrimary
                                )
                                Spacer(modifier = Modifier.height(2.dp))
                                Text(
                                    text = "Encryption status, permissions, mesh telemetry & guides",
                                    style = MaterialTheme.typography.bodySmall,
                                    color = colors.textSecondary
                                )
                            }
                            Icon(
                                Icons.Outlined.ChevronRight,
                                contentDescription = null,
                                tint = colors.textTertiary,
                                modifier = Modifier.size(18.dp)
                            )
                        }

                        MisoHairline(startIndent = 16.dp)

                        SettingsSwitchRow(
                            title = "Biometric & screen lock",
                            subtitle = if (deviceAuthAvailable) {
                                "Require fingerprint, face, or device PIN when opening MISO."
                            } else {
                                "Set up a screen lock in Android Settings to enable app lock."
                            },
                            checked = state.prefs.appLockEnabled,
                            enabled = deviceAuthAvailable || state.prefs.appLockEnabled,
                            onCheckedChange = { enable ->
                                if (!enable) {
                                    onSetAppLockEnabled(false)
                                } else {
                                    DeviceAuthHelper.authenticate(
                                        context = context,
                                        title = "Enable MISO app lock",
                                        subtitle = "Confirm your device lock to protect MISO",
                                        onSuccess = { onSetAppLockEnabled(true) },
                                        onFailure = { }
                                    )
                                }
                            }
                        )

                        if (state.prefs.appLockEnabled) {
                            MisoHairline(startIndent = 16.dp)
                            val timeoutLabel = LockTimeoutOptions.firstOrNull {
                                it.first == state.prefs.appLockTimeoutSecs.toLong()
                            }?.second ?: "${state.prefs.appLockTimeoutSecs}s"
                            SettingsNavRow(
                                icon = Icons.Outlined.Schedule,
                                title = "Auto-lock timer",
                                subtitle = "Time in background before MISO locks again.",
                                trailing = timeoutLabel,
                                onClick = { lockTimeoutSheet = true }
                            )
                            MisoHairline(startIndent = 16.dp)
                            SettingsNavRow(
                                icon = Icons.Outlined.Lock,
                                title = "Lock MISO now",
                                subtitle = "Immediately require biometric or device authentication.",
                                onClick = onManualLock
                            )
                        }

                        MisoHairline(startIndent = 16.dp)

                        // Local identity block
                        Column(
                            modifier = Modifier
                                .fillMaxWidth()
                                .padding(16.dp),
                            verticalArrangement = Arrangement.spacedBy(10.dp)
                        ) {
                            Row(
                                modifier = Modifier.fillMaxWidth(),
                                verticalAlignment = Alignment.CenterVertically,
                                horizontalArrangement = Arrangement.SpaceBetween
                            ) {
                                Row(
                                    verticalAlignment = Alignment.CenterVertically,
                                    modifier = Modifier.weight(1f)
                                ) {
                                    MisoAvatar(
                                        label = identity?.nickname?.ifBlank { "M" } ?: "M",
                                        size = 40.dp,
                                        isAccent = true
                                    )
                                    Spacer(modifier = Modifier.width(12.dp))
                                    Column {
                                        Text(
                                            text = identity?.nickname?.ifBlank { "No display name" } ?: "Local identity",
                                            style = MaterialTheme.typography.titleSmall,
                                            color = colors.textPrimary
                                        )
                                        Text(
                                            text = "Keys protected by Android Keystore",
                                            style = MaterialTheme.typography.bodySmall,
                                            color = colors.textSecondary
                                        )
                                    }
                                }
                                TextButton(onClick = { editNickDialog = true }) {
                                    Icon(Icons.Outlined.Edit, null, modifier = Modifier.size(16.dp), tint = colors.accent)
                                    Spacer(modifier = Modifier.width(4.dp))
                                    Text("Edit", color = colors.accent)
                                }
                            }

                            if (identity != null) {
                                Surface(
                                    color = colors.surfaceSecondary,
                                    shape = RoundedCornerShape(10.dp),
                                    modifier = Modifier.fillMaxWidth()
                                ) {
                                    Column(modifier = Modifier.padding(horizontal = 12.dp, vertical = 10.dp)) {
                                        Text(
                                            text = "IDENTITY FINGERPRINT",
                                            style = MaterialTheme.typography.labelSmall,
                                            color = colors.textSecondary
                                        )
                                        Spacer(modifier = Modifier.height(3.dp))
                                        Text(
                                            text = formatGroupedDigits(identity.fingerprint),
                                            style = MonoStyle,
                                            color = colors.textPrimary
                                        )
                                    }
                                }
                            }
                        }

                        MisoHairline(startIndent = 16.dp)
                        SettingsNavRow(
                            icon = Icons.Outlined.QrCode2,
                            title = "Show my invitation QR",
                            subtitle = "Share your signed public keys in person.",
                            onClick = onShowMyInvite
                        )
                        MisoHairline(startIndent = 16.dp)
                        SettingsNavRow(
                            icon = Icons.Outlined.VerifiedUser,
                            title = "Identity verification",
                            subtitle = "Compare 60-digit safety numbers with contacts.",
                            trailing = "$verifiedCount verified",
                            onClick = { verifyContactsSheet = true }
                        )
                    }
                }
            }
        }

        // 4. STORAGE AND BACKUP
        item(key = "sec_storage") {
            StaggeredSection(visible = entered, index = 3, reducedMotion = reducedMotion) {
                Column(verticalArrangement = Arrangement.spacedBy(6.dp)) {
                    MisoSectionHeader(title = "Storage and backup")
                    MisoGroupedSurface {
                        // Storage usage summary row
                        Row(
                            modifier = Modifier
                                .fillMaxWidth()
                                .padding(horizontal = 16.dp, vertical = 13.dp),
                            verticalAlignment = Alignment.CenterVertically
                        ) {
                            Icon(
                                Icons.Outlined.Storage,
                                contentDescription = null,
                                tint = colors.textSecondary,
                                modifier = Modifier.size(20.dp)
                            )
                            Spacer(modifier = Modifier.width(14.dp))
                            Column(modifier = Modifier.weight(1f)) {
                                Text(
                                    text = "Encrypted local storage",
                                    style = MaterialTheme.typography.titleSmall,
                                    color = colors.textPrimary
                                )
                                Text(
                                    text = "${sec?.totalMessages ?: 0} messages · DB ${formatByteSize(sec?.dbSizeBytes?.toLong() ?: 0L)} · Media ${formatByteSize(sec?.attachmentBytes?.toLong() ?: 0L)}",
                                    style = MaterialTheme.typography.bodySmall,
                                    color = colors.textSecondary
                                )
                            }
                        }

                        if ((sec?.attachmentBytes ?: 0uL) > 0uL) {
                            MisoHairline(startIndent = 16.dp)
                            SettingsNavRow(
                                icon = Icons.Outlined.CleaningServices,
                                title = "Clear attachment cache",
                                subtitle = "Remove cached voice notes and files (${formatByteSize(sec!!.attachmentBytes.toLong())}).",
                                onClick = onClearAttachmentCache
                            )
                        }

                        MisoHairline(startIndent = 16.dp)
                        val backupSub = if (state.prefs.lastBackupAt > 0uL) {
                            "Last backup ${formatTimestamp(state.prefs.lastBackupAt.toLong())} · ${formatByteSize(state.prefs.lastBackupSize.toLong())}"
                        } else {
                            "Save an Argon2id passphrase-protected .misobak file."
                        }
                        SettingsNavRow(
                            icon = Icons.Outlined.CloudUpload,
                            title = "Export encrypted backup",
                            subtitle = backupSub,
                            onClick = { if (!state.busy) backupPassDialog = true }
                        )
                        MisoHairline(startIndent = 16.dp)
                        SettingsNavRow(
                            icon = Icons.Outlined.CloudDownload,
                            title = "Restore from backup",
                            subtitle = "Replace local state from an encrypted backup file.",
                            onClick = { if (!state.busy) restorePassDialog = true }
                        )
                        MisoHairline(startIndent = 16.dp)
                        SettingsNavRow(
                            icon = Icons.Outlined.PhoneAndroid,
                            title = "Device migration",
                            subtitle = "Safely transfer your identity and history to a new phone.",
                            onClick = { migrationDialog = true }
                        )
                        MisoHairline(startIndent = 16.dp)
                        SettingsNavRow(
                            icon = Icons.Outlined.DeleteForever,
                            title = "Erase all local data",
                            subtitle = "Permanently destroy keys, contacts, and messages on this device.",
                            destructive = true,
                            onClick = { if (!state.busy) wipeDialog = true }
                        )
                    }
                }
            }
        }

        // 5. CONNECTIVITY
        item(key = "sec_bluetooth") {
            StaggeredSection(visible = entered, index = 4, reducedMotion = reducedMotion) {
                Column(verticalArrangement = Arrangement.spacedBy(6.dp)) {
                    MisoSectionHeader(title = "Connectivity")
                    MisoGroupedSurface {
                        SettingsSwitchRow(
                            title = "Nearby Bluetooth discovery",
                            subtitle = when {
                                state.prefs.invisibleMode -> "Disabled while Invisible mode is active."
                                !state.bluetoothEnabled -> "Bluetooth is currently off on this phone."
                                state.discoveryActive -> "Active · ${state.connectedPeers.size} linked · ${sec?.queuedRelayPackets ?: 0} relayed packets"
                                else -> "Paused · turn on to find nearby devices and relay encrypted packets."
                            },
                            checked = state.discoveryActive,
                            onCheckedChange = onToggleDiscovery
                        )
                        MisoHairline(startIndent = 16.dp)
                        Row(
                            modifier = Modifier
                                .fillMaxWidth()
                                .padding(horizontal = 16.dp, vertical = 12.dp),
                            verticalAlignment = Alignment.CenterVertically,
                            horizontalArrangement = Arrangement.spacedBy(12.dp)
                        ) {
                            Icon(
                                Icons.Outlined.Bluetooth,
                                contentDescription = null,
                                tint = colors.textSecondary,
                                modifier = Modifier.size(20.dp)
                            )
                            Text(
                                text = "MISO runs strictly offline with no internet permission. BLE beacons rotate every 15 minutes and never expose your name or public keys.",
                                style = MaterialTheme.typography.bodySmall,
                                color = colors.textSecondary
                            )
                        }
                    }
                }
            }
        }

        // 6. NOTIFICATIONS
        item(key = "sec_notifications") {
            StaggeredSection(visible = entered, index = 5, reducedMotion = reducedMotion) {
                Column(verticalArrangement = Arrangement.spacedBy(6.dp)) {
                    MisoSectionHeader(title = "Notifications")
                    MisoGroupedSurface {
                        SettingsSwitchRow(
                            title = "Local message notifications",
                            subtitle = if (mutedCount > 0) {
                                "$mutedCount conversation(s) muted. Delivered locally without push servers."
                            } else {
                                "Show a local alert when an encrypted message arrives over Bluetooth."
                            },
                            checked = state.prefs.notificationsEnabled,
                            onCheckedChange = onSetNotificationsEnabled
                        )
                        MisoHairline(startIndent = 16.dp)
                        val previewLabel = NotificationPreviewOptions.firstOrNull {
                            it.first == state.prefs.notificationPreviewMode.toInt()
                        }?.second?.first ?: "Hidden (private)"
                        SettingsNavRow(
                            icon = Icons.Outlined.NotificationsNone,
                            title = "Notification preview privacy",
                            subtitle = "Control what appears on the lock screen.",
                            trailing = previewLabel,
                            onClick = { if (state.prefs.notificationsEnabled) notifPreviewSheet = true }
                        )
                    }
                }
            }
        }

        // 7. ABOUT MISO
        item(key = "sec_about") {
            StaggeredSection(visible = entered, index = 6, reducedMotion = reducedMotion) {
                Column(verticalArrangement = Arrangement.spacedBy(6.dp)) {
                    MisoSectionHeader(title = "About MISO")
                    MisoGroupedSurface {
                        Column(
                            modifier = Modifier
                                .fillMaxWidth()
                                .padding(16.dp),
                            verticalArrangement = Arrangement.spacedBy(8.dp)
                        ) {
                            Row(
                                verticalAlignment = Alignment.CenterVertically,
                                horizontalArrangement = Arrangement.spacedBy(10.dp)
                            ) {
                                MisoMark(modifier = Modifier.size(30.dp))
                                Column {
                                    Text(
                                        text = "MISO 0.3.0",
                                        style = MaterialTheme.typography.titleSmall,
                                        color = colors.textPrimary
                                    )
                                    Text(
                                        text = "Privacy-first offline Bluetooth mesh messenger",
                                        style = MaterialTheme.typography.bodySmall,
                                        color = colors.textSecondary
                                    )
                                }
                            }
                            Text(
                                text = "Powered by a Rust cryptographic core (Olm Double Ratchet, RFC 9180 HPKE, Noise_NN, XChaCha20-Poly1305, Argon2id) and native Android BLE. Zero accounts, zero servers, zero telemetry.",
                                style = MaterialTheme.typography.bodySmall,
                                color = colors.textSecondary
                            )
                        }
                    }
                }
            }
        }
    }

    // Lock timeout sheet
    if (lockTimeoutSheet) {
        ModalBottomSheet(
            onDismissRequest = { lockTimeoutSheet = false },
            sheetState = rememberModalBottomSheetState(skipPartiallyExpanded = true),
            containerColor = colors.surface
        ) {
            Column(
                modifier = Modifier
                    .fillMaxWidth()
                    .navigationBarsPadding()
                    .padding(bottom = 24.dp)
            ) {
                Text(
                    text = "Auto-lock timer",
                    style = MaterialTheme.typography.titleLarge,
                    color = colors.textPrimary,
                    modifier = Modifier.padding(horizontal = 20.dp, vertical = 8.dp)
                )
                LockTimeoutOptions.forEach { (secs, label) ->
                    val current = state.prefs.appLockTimeoutSecs.toLong() == secs
                    Row(
                        modifier = Modifier
                            .fillMaxWidth()
                            .clickable {
                                onSetAppLockTimeoutSecs(secs)
                                lockTimeoutSheet = false
                            }
                            .padding(horizontal = 20.dp, vertical = 14.dp),
                        horizontalArrangement = Arrangement.SpaceBetween,
                        verticalAlignment = Alignment.CenterVertically
                    ) {
                        Text(
                            text = label,
                            style = MaterialTheme.typography.titleMedium,
                            color = if (current) colors.accent else colors.textPrimary
                        )
                        if (current) {
                            Icon(Icons.Outlined.Check, null, tint = colors.accent, modifier = Modifier.size(20.dp))
                        }
                    }
                }
            }
        }
    }

    // Relay server configuration dialog
    if (relayUrlDialog) {
        RelayServerDialog(
            currentUrl = state.transportStatus.relayUrl,
            onSave = { url ->
                relayUrlDialog = false
                onSetRelayUrl(url)
            },
            onDismiss = { relayUrlDialog = false }
        )
    }

    // Notification preview mode sheet
    if (notifPreviewSheet) {
        ModalBottomSheet(
            onDismissRequest = { notifPreviewSheet = false },
            sheetState = rememberModalBottomSheetState(skipPartiallyExpanded = true),
            containerColor = colors.surface
        ) {
            Column(
                modifier = Modifier
                    .fillMaxWidth()
                    .navigationBarsPadding()
                    .padding(bottom = 24.dp)
            ) {
                Text(
                    text = "Notification preview privacy",
                    style = MaterialTheme.typography.titleLarge,
                    color = colors.textPrimary,
                    modifier = Modifier.padding(horizontal = 20.dp, vertical = 8.dp)
                )
                NotificationPreviewOptions.forEach { (mode, pair) ->
                    val (title, desc) = pair
                    val current = state.prefs.notificationPreviewMode.toInt() == mode
                    Row(
                        modifier = Modifier
                            .fillMaxWidth()
                            .clickable {
                                onSetNotificationPreviewMode(mode)
                                notifPreviewSheet = false
                            }
                            .padding(horizontal = 20.dp, vertical = 13.dp),
                        horizontalArrangement = Arrangement.SpaceBetween,
                        verticalAlignment = Alignment.CenterVertically
                    ) {
                        Column(modifier = Modifier.weight(1f)) {
                            Text(
                                text = title,
                                style = MaterialTheme.typography.titleMedium,
                                color = if (current) colors.accent else colors.textPrimary
                            )
                            Text(
                                text = desc,
                                style = MaterialTheme.typography.bodySmall,
                                color = colors.textSecondary
                            )
                        }
                        if (current) {
                            Icon(Icons.Outlined.Check, null, tint = colors.accent, modifier = Modifier.size(20.dp))
                        }
                    }
                }
            }
        }
    }

    // Default disappearing messages sheet
    if (disappearingSheet) {
        ModalBottomSheet(
            onDismissRequest = { disappearingSheet = false },
            sheetState = rememberModalBottomSheetState(skipPartiallyExpanded = true),
            containerColor = colors.surface
        ) {
            Column(
                modifier = Modifier
                    .fillMaxWidth()
                    .navigationBarsPadding()
                    .padding(bottom = 24.dp)
            ) {
                Text(
                    text = "Default disappearing messages",
                    style = MaterialTheme.typography.titleLarge,
                    color = colors.textPrimary,
                    modifier = Modifier.padding(horizontal = 20.dp, vertical = 6.dp)
                )
                Text(
                    text = "Applied automatically to new contacts. Messages expire locally; copies made outside MISO or on offline devices cannot be guaranteed removed.",
                    style = MaterialTheme.typography.bodySmall,
                    color = colors.textSecondary,
                    modifier = Modifier.padding(horizontal = 20.dp, vertical = 4.dp)
                )
                Spacer(modifier = Modifier.height(6.dp))
                DisappearingOptions.forEach { (secs, label) ->
                    val current = state.prefs.defaultDisappearingSecs.toLong() == secs
                    Row(
                        modifier = Modifier
                            .fillMaxWidth()
                            .clickable {
                                onSetDefaultDisappearing(secs)
                                disappearingSheet = false
                            }
                            .padding(horizontal = 20.dp, vertical = 14.dp),
                        horizontalArrangement = Arrangement.SpaceBetween,
                        verticalAlignment = Alignment.CenterVertically
                    ) {
                        Text(
                            text = label,
                            style = MaterialTheme.typography.titleMedium,
                            color = if (current) colors.accent else colors.textPrimary
                        )
                        if (current) {
                            Icon(Icons.Outlined.Check, null, tint = colors.accent, modifier = Modifier.size(20.dp))
                        }
                    }
                }
            }
        }
    }

    // Key verification contacts sheet
    if (verifyContactsSheet) {
        val visible = state.contacts.filterNot { it.blocked }
        ModalBottomSheet(
            onDismissRequest = { verifyContactsSheet = false },
            sheetState = rememberModalBottomSheetState(skipPartiallyExpanded = true),
            containerColor = colors.surface
        ) {
            Column(
                modifier = Modifier
                    .fillMaxWidth()
                    .navigationBarsPadding()
                    .padding(bottom = 24.dp)
            ) {
                Text(
                    text = "Identity verification",
                    style = MaterialTheme.typography.titleLarge,
                    color = colors.textPrimary,
                    modifier = Modifier.padding(horizontal = 20.dp, vertical = 8.dp)
                )
                if (visible.isEmpty()) {
                    Text(
                        text = "No contacts yet. Connect with a nearby MISO device or scan an in-person QR invitation to verify keys.",
                        style = MaterialTheme.typography.bodyMedium,
                        color = colors.textSecondary,
                        modifier = Modifier.padding(horizontal = 20.dp, vertical = 12.dp)
                    )
                } else {
                    visible.forEach { contact ->
                        val name = contact.nickname.ifBlank { "MISO ${contact.idHex.take(8)}" }
                        MisoSheetActionRow(
                            icon = if (contact.verified) Icons.Outlined.VerifiedUser else Icons.Outlined.Fingerprint,
                            label = name,
                            subtitle = if (contact.verified) "Verified in person" else "Tap to compare 60-digit safety number",
                            trailingText = if (contact.verified) "Verified" else "Check",
                            onClick = {
                                verifyContactsSheet = false
                                scope.launch {
                                    val digits = onVerifyContact(contact.idHex)
                                    if (digits != null) {
                                        verifyTarget = contact to digits
                                    }
                                }
                            }
                        )
                    }
                }
                MisoHairline(modifier = Modifier.padding(vertical = 4.dp))
                MisoSheetActionRow(
                    icon = Icons.Outlined.QrCodeScanner,
                    label = "Add contact via QR / invite",
                    onClick = {
                        verifyContactsSheet = false
                        onAddInvite()
                    }
                )
            }
        }
    }

    if (editNickDialog) {
        var nick by remember { mutableStateOf(identity?.nickname.orEmpty()) }
        AlertDialog(
            onDismissRequest = { editNickDialog = false },
            containerColor = colors.surface,
            title = { Text("Display name") },
            text = {
                OutlinedTextField(
                    value = nick,
                    onValueChange = { if (it.length <= 32) nick = it },
                    label = { Text("Optional local name") },
                    singleLine = true,
                    shape = RoundedCornerShape(12.dp),
                    colors = OutlinedTextFieldDefaults.colors(
                        focusedBorderColor = colors.accent,
                        focusedLabelColor = colors.accent,
                        cursorColor = colors.accent
                    )
                )
            },
            confirmButton = {
                Button(
                    onClick = {
                        onUpdateNickname(nick)
                        editNickDialog = false
                    },
                    colors = ButtonDefaults.buttonColors(containerColor = colors.accent)
                ) { Text("Save") }
            },
            dismissButton = {
                TextButton(onClick = { editNickDialog = false }) { Text("Cancel") }
            }
        )
    }

    if (migrationDialog) {
        AlertDialog(
            onDismissRequest = { migrationDialog = false },
            containerColor = colors.surface,
            title = { Text("Move MISO to a new phone") },
            text = {
                Column(verticalArrangement = Arrangement.spacedBy(8.dp)) {
                    Text(
                        "1. Export an encrypted backup with a strong passphrase (10+ characters). Backups are independent of device Keystore keys.",
                        style = MaterialTheme.typography.bodySmall,
                        color = colors.textSecondary
                    )
                    Text(
                        "2. Transfer the .misobak file to your new phone via cable, SD card, or local transfer.",
                        style = MaterialTheme.typography.bodySmall,
                        color = colors.textSecondary
                    )
                    Text(
                        "3. On your new phone, choose Restore from encrypted backup and enter the passphrase.",
                        style = MaterialTheme.typography.bodySmall,
                        color = colors.textSecondary
                    )
                    Text(
                        "4. Erase MISO on this old phone afterward — never run the same identity on two devices simultaneously.",
                        style = MaterialTheme.typography.bodySmall,
                        color = colors.warning
                    )
                }
            },
            confirmButton = {
                Button(
                    onClick = {
                        migrationDialog = false
                        backupPassDialog = true
                    },
                    colors = ButtonDefaults.buttonColors(containerColor = colors.accent)
                ) { Text("Export backup now") }
            },
            dismissButton = {
                TextButton(onClick = { migrationDialog = false }) { Text("Close") }
            }
        )
    }

    if (backupPassDialog) {
        PassphraseDialog(
            title = "Encrypt backup",
            description = "Choose a strong passphrase (at least 10 characters). MISO has no servers, so you need both this file and passphrase to restore.",
            confirmLabel = "Choose location",
            requireConfirmation = true,
            onConfirm = { pass ->
                backupPassDialog = false
                onRequestExportBackup(pass)
            },
            onDismiss = { backupPassDialog = false }
        )
    }

    if (restorePassDialog) {
        PassphraseDialog(
            title = "Restore encrypted backup",
            description = "Restoring replaces the current identity, contacts, theme, and messages on this device.",
            confirmLabel = "Select backup file",
            requireConfirmation = false,
            onConfirm = { pass ->
                restorePassDialog = false
                onRequestRestoreBackup(pass)
            },
            onDismiss = { restorePassDialog = false }
        )
    }

    if (wipeDialog) {
        AlertDialog(
            onDismissRequest = { wipeDialog = false },
            containerColor = colors.surface,
            title = { Text("Erase everything on this device?") },
            text = {
                Text(
                    "This immediately destroys your Android Keystore wrapping key, encryption keys, contacts, and message database. Without an encrypted backup, this cannot be undone. Note: flash storage wear-levelling may retain encrypted ciphertext blocks until overwritten by the OS, though the Keystore key is destroyed.",
                    color = colors.textSecondary
                )
            },
            confirmButton = {
                Button(
                    onClick = {
                        wipeDialog = false
                        onWipeAllData()
                    },
                    colors = ButtonDefaults.buttonColors(containerColor = colors.destructive)
                ) { Text("Erase permanently") }
            },
            dismissButton = {
                TextButton(onClick = { wipeDialog = false }) { Text("Cancel") }
            }
        )
    }

    val currentVerify = verifyTarget
    if (currentVerify != null) {
        val (contact, digits) = currentVerify
        SafetyNumberDialog(
            contactName = contact.nickname.ifBlank { "MISO ${contact.idHex.take(8)}" },
            digits = digits,
            verified = contact.verified,
            onToggleVerified = { newVerified ->
                onSetContactVerified(contact.idHex, newVerified)
                verifyTarget = null
            },
            onDismiss = { verifyTarget = null }
        )
    }
}

@Composable
private fun StaggeredSection(
    visible: Boolean,
    index: Int,
    reducedMotion: Boolean,
    content: @Composable () -> Unit
) {
    if (reducedMotion) {
        content()
        return
    }
    AnimatedVisibility(
        visible = visible,
        enter = fadeIn(tween(durationMillis = 220, delayMillis = (index * 28).coerceAtMost(160))) +
            slideInVertically(
                animationSpec = tween(durationMillis = 240, delayMillis = (index * 28).coerceAtMost(160)),
                initialOffsetY = { 18 }
            )
    ) {
        content()
    }
}

@Composable
private fun SettingsSwitchRow(
    title: String,
    subtitle: String,
    checked: Boolean,
    enabled: Boolean = true,
    onCheckedChange: (Boolean) -> Unit
) {
    val colors = MaterialTheme.miso
    Row(
        modifier = Modifier
            .fillMaxWidth()
            .padding(horizontal = 16.dp, vertical = 12.dp),
        verticalAlignment = Alignment.CenterVertically,
        horizontalArrangement = Arrangement.SpaceBetween
    ) {
        Column(modifier = Modifier.weight(1f)) {
            Text(
                text = title,
                style = MaterialTheme.typography.titleSmall,
                color = if (enabled) colors.textPrimary else colors.textTertiary
            )
            Spacer(modifier = Modifier.height(2.dp))
            Text(
                text = subtitle,
                style = MaterialTheme.typography.bodySmall,
                color = colors.textSecondary
            )
        }
        Spacer(modifier = Modifier.width(12.dp))
        Switch(
            checked = checked,
            enabled = enabled,
            onCheckedChange = onCheckedChange,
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

@Composable
private fun SettingsNavRow(
    icon: ImageVector,
    title: String,
    subtitle: String,
    onClick: () -> Unit,
    trailing: String? = null,
    destructive: Boolean = false
) {
    val colors = MaterialTheme.miso
    Row(
        modifier = Modifier
            .fillMaxWidth()
            .clickable(onClick = onClick)
            .padding(horizontal = 16.dp, vertical = 13.dp),
        verticalAlignment = Alignment.CenterVertically
    ) {
        Icon(
            imageVector = icon,
            contentDescription = null,
            tint = if (destructive) colors.destructive else colors.textSecondary,
            modifier = Modifier.size(20.dp)
        )
        Spacer(modifier = Modifier.width(14.dp))
        Column(modifier = Modifier.weight(1f)) {
            Text(
                text = title,
                style = MaterialTheme.typography.titleSmall,
                color = if (destructive) colors.destructive else colors.textPrimary,
                maxLines = 1,
                overflow = TextOverflow.Ellipsis
            )
            Spacer(modifier = Modifier.height(2.dp))
            Text(
                text = subtitle,
                style = MaterialTheme.typography.bodySmall,
                color = colors.textSecondary
            )
        }
        if (trailing != null) {
            Spacer(modifier = Modifier.width(8.dp))
            Text(
                text = trailing,
                style = MaterialTheme.typography.bodySmall,
                color = colors.textSecondary
            )
        }
        Spacer(modifier = Modifier.width(4.dp))
        Icon(
            imageVector = Icons.Outlined.ChevronRight,
            contentDescription = null,
            tint = colors.textTertiary,
            modifier = Modifier.size(18.dp)
        )
    }
}

@Composable
fun PassphraseDialog(
    title: String,
    description: String,
    confirmLabel: String,
    requireConfirmation: Boolean,
    onConfirm: (String) -> Unit,
    onDismiss: () -> Unit
) {
    val colors = MaterialTheme.miso
    var pass by remember { mutableStateOf("") }
    var confirm by remember { mutableStateOf("") }
    var localError by remember { mutableStateOf<String?>(null) }

    AlertDialog(
        onDismissRequest = onDismiss,
        containerColor = colors.surface,
        title = { Text(title) },
        text = {
            Column(verticalArrangement = Arrangement.spacedBy(10.dp)) {
                Text(description, style = MaterialTheme.typography.bodySmall, color = colors.textSecondary)
                OutlinedTextField(
                    value = pass,
                    onValueChange = {
                        pass = it
                        localError = null
                    },
                    label = { Text("Passphrase (10+ characters)") },
                    visualTransformation = PasswordVisualTransformation(),
                    singleLine = true,
                    shape = RoundedCornerShape(12.dp),
                    colors = OutlinedTextFieldDefaults.colors(
                        focusedBorderColor = colors.accent,
                        focusedLabelColor = colors.accent,
                        cursorColor = colors.accent
                    ),
                    modifier = Modifier.fillMaxWidth()
                )
                if (requireConfirmation) {
                    OutlinedTextField(
                        value = confirm,
                        onValueChange = {
                            confirm = it
                            localError = null
                        },
                        label = { Text("Confirm passphrase") },
                        visualTransformation = PasswordVisualTransformation(),
                        singleLine = true,
                        shape = RoundedCornerShape(12.dp),
                        colors = OutlinedTextFieldDefaults.colors(
                            focusedBorderColor = colors.accent,
                            focusedLabelColor = colors.accent,
                            cursorColor = colors.accent
                        ),
                        modifier = Modifier.fillMaxWidth()
                    )
                }
                if (localError != null) {
                    Text(
                        text = localError.orEmpty(),
                        style = MaterialTheme.typography.bodySmall,
                        color = colors.destructive
                    )
                }
            }
        },
        confirmButton = {
            Button(
                onClick = {
                    when {
                        pass.length < 10 -> localError = "Use at least 10 characters."
                        requireConfirmation && pass != confirm -> localError = "Passphrases do not match."
                        else -> onConfirm(pass)
                    }
                },
                colors = ButtonDefaults.buttonColors(containerColor = colors.accent)
            ) { Text(confirmLabel) }
        },
        dismissButton = {
            TextButton(onClick = onDismiss) { Text("Cancel") }
        }
    )
}
