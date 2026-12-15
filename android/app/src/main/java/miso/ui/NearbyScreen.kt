package miso.ui

import androidx.compose.foundation.BorderStroke
import androidx.compose.foundation.ExperimentalFoundationApi
import androidx.compose.foundation.combinedClickable
import androidx.compose.foundation.layout.Arrangement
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
import androidx.compose.foundation.lazy.items
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.material.icons.Icons
import androidx.compose.material.icons.outlined.Block
import androidx.compose.material.icons.outlined.Bluetooth
import androidx.compose.material.icons.outlined.BluetoothDisabled
import androidx.compose.material.icons.outlined.ChatBubbleOutline
import androidx.compose.material.icons.outlined.Fingerprint
import androidx.compose.material.icons.outlined.Link
import androidx.compose.material.icons.outlined.LinkOff
import androidx.compose.material.icons.outlined.MoreVert
import androidx.compose.material.icons.outlined.Pause
import androidx.compose.material.icons.outlined.PlayArrow
import androidx.compose.material.icons.outlined.QrCode2
import androidx.compose.material.icons.outlined.QrCodeScanner
import androidx.compose.material.icons.outlined.VerifiedUser
import androidx.compose.material3.AlertDialog
import androidx.compose.material3.Button
import androidx.compose.material3.ButtonDefaults
import androidx.compose.material3.ExperimentalMaterial3Api
import androidx.compose.material3.Icon
import androidx.compose.material3.IconButton
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.ModalBottomSheet
import androidx.compose.material3.OutlinedButton
import androidx.compose.material3.Surface
import androidx.compose.material3.Switch
import androidx.compose.material3.SwitchDefaults
import androidx.compose.material3.Text
import androidx.compose.material3.TextButton
import androidx.compose.material3.rememberModalBottomSheetState
import androidx.compose.runtime.Composable
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.rememberCoroutineScope
import androidx.compose.runtime.setValue
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.hapticfeedback.HapticFeedbackType
import androidx.compose.ui.platform.LocalHapticFeedback
import androidx.compose.ui.text.style.TextOverflow
import androidx.compose.ui.unit.dp
import kotlinx.coroutines.launch
import miso.MisoUiState
import miso.bluetooth.DiscoveredDevice
import miso.core.PeerInfo
import miso.permissions.PermissionHelper

@OptIn(ExperimentalMaterial3Api::class)
@Composable
fun NearbyScreen(
    state: MisoUiState,
    onToggleDiscovery: (Boolean) -> Unit,
    onSetDiscoverable: (Boolean) -> Unit,
    onConnectDiscovered: (String) -> Unit,
    onDisconnectPeer: (Long) -> Unit,
    onStartChatWithPeer: (Long) -> Unit,
    onBlockPeer: (Long) -> Unit,
    onVerifyContact: suspend (String) -> String?,
    onSetContactVerified: (String, Boolean) -> Unit,
    onAddInvite: () -> Unit,
    onShowMyInvite: () -> Unit
) {
    val colors = MaterialTheme.miso
    val scope = rememberCoroutineScope()
    val haptic = LocalHapticFeedback.current

    val connectedLinkIds = remember(state.connectedPeers) {
        state.connectedPeers.map { it.linkId.toLong() }.toSet()
    }
    val unconnectedDiscovered = remember(state.discoveredDevices, connectedLinkIds) {
        state.discoveredDevices.filter {
            it.connectedLinkId == null || it.connectedLinkId !in connectedLinkIds
        }
    }

    var selectedPeerForMenu by remember { mutableStateOf<PeerInfo?>(null) }
    var selectedDiscoveredForMenu by remember { mutableStateOf<DiscoveredDevice?>(null) }
    var confirmBlockPeer by remember { mutableStateOf<PeerInfo?>(null) }
    var peerIdentityModal by remember { mutableStateOf<Pair<PeerInfo, String?>?>(null) }

    LazyColumn(
        modifier = Modifier.fillMaxSize(),
        contentPadding = PaddingValues(start = 16.dp, end = 16.dp, top = 4.dp, bottom = 112.dp),
        verticalArrangement = Arrangement.spacedBy(16.dp)
    ) {
        // Primary Bluetooth discovery control group
        item(key = "discovery_control") {
            MisoGroupedSurface {
                Column(
                    modifier = Modifier.padding(16.dp),
                    verticalArrangement = Arrangement.spacedBy(14.dp)
                ) {
                    Row(
                        modifier = Modifier.fillMaxWidth(),
                        verticalAlignment = Alignment.CenterVertically,
                        horizontalArrangement = Arrangement.SpaceBetween
                    ) {
                        Row(
                            verticalAlignment = Alignment.CenterVertically,
                            horizontalArrangement = Arrangement.spacedBy(12.dp),
                            modifier = Modifier.weight(1f)
                        ) {
                            NearbyRadarGlyph(
                                active = state.discoveryActive && state.bluetoothEnabled && !state.prefs.invisibleMode,
                                modifier = Modifier.size(40.dp)
                            )
                            Column {
                                val title = when {
                                    state.prefs.invisibleMode -> "Invisible mode"
                                    !state.bluetoothEnabled -> "Bluetooth is off"
                                    state.discoveryActive -> if (state.connectedPeers.isNotEmpty()) {
                                        "Connected to ${state.connectedPeers.size} nearby"
                                    } else {
                                        "Scanning nearby"
                                    }
                                    else -> "Discovery paused"
                                }
                                Text(
                                    text = title,
                                    style = MaterialTheme.typography.titleMedium,
                                    color = colors.textPrimary
                                )
                                val subtitle = when {
                                    state.prefs.invisibleMode -> "Bluetooth advertising is off. Start discovery to appear nearby again."
                                    state.transportNotice != null -> state.transportNotice
                                    !state.bluetoothEnabled -> "Turn on Bluetooth on your phone to find nearby devices."
                                    state.discoveryActive -> "Listening over Bluetooth. Only a random rotating ID is broadcast."
                                    else -> "Start discovery to find nearby MISO devices without internet."
                                }
                                Text(
                                    text = subtitle,
                                    style = MaterialTheme.typography.bodySmall,
                                    color = colors.textSecondary
                                )
                            }
                        }
                    }

                    if (PermissionHelper.needsLegacyLocationExplanation() && !state.discoveryActive) {
                        Text(
                            text = "Android 11 and older require Location permission to scan Bluetooth devices. MISO never checks GPS or location.",
                            style = MaterialTheme.typography.bodySmall,
                            color = colors.textTertiary
                        )
                    }

                    Row(
                        modifier = Modifier.fillMaxWidth(),
                        horizontalArrangement = Arrangement.spacedBy(10.dp)
                    ) {
                        Button(
                            onClick = {
                                haptic.performHapticFeedback(HapticFeedbackType.TextHandleMove)
                                onToggleDiscovery(!state.discoveryActive)
                            },
                            shape = RoundedCornerShape(12.dp),
                            colors = ButtonDefaults.buttonColors(
                                containerColor = if (state.discoveryActive) colors.surfaceSecondary else colors.accent,
                                contentColor = if (state.discoveryActive) colors.textPrimary else colors.onAccent
                            ),
                            modifier = Modifier
                                .weight(1f)
                                .height(44.dp)
                        ) {
                            Icon(
                                imageVector = if (state.discoveryActive) Icons.Outlined.Pause else Icons.Outlined.PlayArrow,
                                contentDescription = null,
                                modifier = Modifier.size(18.dp)
                            )
                            Spacer(modifier = Modifier.width(6.dp))
                            Text(if (state.discoveryActive) "Pause discovery" else "Start discovery")
                        }
                    }
                }

                MisoHairline()

                Row(
                    modifier = Modifier
                        .fillMaxWidth()
                        .padding(horizontal = 16.dp, vertical = 12.dp),
                    verticalAlignment = Alignment.CenterVertically,
                    horizontalArrangement = Arrangement.SpaceBetween
                ) {
                    Column(modifier = Modifier.weight(1f)) {
                        Text(
                            text = "Share my profile nearby",
                            style = MaterialTheme.typography.titleSmall,
                            color = colors.textPrimary
                        )
                        Text(
                            text = "Let nearby devices see your display name inside encrypted links.",
                            style = MaterialTheme.typography.bodySmall,
                            color = colors.textSecondary
                        )
                    }
                    Spacer(modifier = Modifier.width(12.dp))
                    Switch(
                        checked = state.discoverable,
                        onCheckedChange = onSetDiscoverable,
                        colors = SwitchDefaults.colors(
                            checkedThumbColor = colors.onAccent,
                            checkedTrackColor = colors.accent,
                            uncheckedThumbColor = colors.textSecondary,
                            uncheckedTrackColor = colors.surfaceSecondary,
                            uncheckedBorderColor = colors.border
                        )
                    )
                }

                MisoHairline()

                Row(
                    modifier = Modifier
                        .fillMaxWidth()
                        .padding(12.dp),
                    horizontalArrangement = Arrangement.spacedBy(10.dp)
                ) {
                    OutlinedButton(
                        onClick = onShowMyInvite,
                        shape = RoundedCornerShape(12.dp),
                        border = BorderStroke(0.75.dp, colors.border),
                        modifier = Modifier
                            .weight(1f)
                            .height(42.dp)
                    ) {
                        Icon(
                            Icons.Outlined.QrCode2,
                            contentDescription = null,
                            tint = colors.textPrimary,
                            modifier = Modifier.size(17.dp)
                        )
                        Spacer(modifier = Modifier.width(6.dp))
                        Text("My QR", color = colors.textPrimary)
                    }
                    OutlinedButton(
                        onClick = onAddInvite,
                        shape = RoundedCornerShape(12.dp),
                        border = BorderStroke(0.75.dp, colors.border),
                        modifier = Modifier
                            .weight(1f)
                            .height(42.dp)
                    ) {
                        Icon(
                            Icons.Outlined.QrCodeScanner,
                            contentDescription = null,
                            tint = colors.textPrimary,
                            modifier = Modifier.size(17.dp)
                        )
                        Spacer(modifier = Modifier.width(6.dp))
                        Text("Scan QR", color = colors.textPrimary)
                    }
                }
            }
        }

        // Connected peers section
        if (state.connectedPeers.isNotEmpty()) {
            item(key = "connected_header") {
                MisoSectionHeader(title = "Connected (${state.connectedPeers.size})")
            }
            item(key = "connected_group") {
                MisoGroupedSurface {
                    state.connectedPeers.forEachIndexed { idx, peer ->
                        if (idx > 0) MisoHairline(startIndent = 68.dp)
                        ConnectedPeerRow(
                            peer = peer,
                            onStartChat = { onStartChatWithPeer(peer.linkId.toLong()) },
                            onOpenMenu = {
                                haptic.performHapticFeedback(HapticFeedbackType.LongPress)
                                selectedPeerForMenu = peer
                            }
                        )
                    }
                }
            }
        }

        // Detected nearby devices section
        item(key = "detected_header") {
            MisoSectionHeader(
                title = if (unconnectedDiscovered.isNotEmpty()) {
                    "Detected nearby (${unconnectedDiscovered.size})"
                } else {
                    "Detected nearby"
                }
            )
        }

        if (unconnectedDiscovered.isEmpty()) {
            item(key = "detected_empty") {
                MisoGroupedSurface {
                    Column(
                        modifier = Modifier
                            .fillMaxWidth()
                            .padding(horizontal = 20.dp, vertical = 24.dp),
                        verticalArrangement = Arrangement.spacedBy(6.dp)
                    ) {
                        Text(
                            text = if (state.discoveryActive) {
                                "Listening for nearby devices"
                            } else {
                                "Discovery is paused"
                            },
                            style = MaterialTheme.typography.titleSmall,
                            color = colors.textPrimary
                        )
                        Text(
                            text = if (state.discoveryActive) {
                                "Other phones running MISO with Bluetooth on will appear here automatically when in range."
                            } else {
                                "Start discovery above to scan for nearby MISO devices or relay offline messages."
                            },
                            style = MaterialTheme.typography.bodySmall,
                            color = colors.textSecondary
                        )
                    }
                }
            }
        } else {
            item(key = "detected_group") {
                MisoGroupedSurface {
                    unconnectedDiscovered.forEachIndexed { idx, device ->
                        if (idx > 0) MisoHairline(startIndent = 68.dp)
                        DiscoveredDeviceRow(
                            device = device,
                            onConnect = { onConnectDiscovered(device.address) },
                            onOpenMenu = {
                                haptic.performHapticFeedback(HapticFeedbackType.LongPress)
                                selectedDiscoveredForMenu = device
                            }
                        )
                    }
                }
            }
        }
    }

    // Connected peer contextual bottom sheet (long-press or overflow button)
    val peerMenu = selectedPeerForMenu
    if (peerMenu != null) {
        val contactIdHex = peerMenu.contactIdHex
        val label = peerMenu.nickname.ifBlank {
            if (contactIdHex != null) "MISO ${contactIdHex.take(8)}" else "Anonymous relay device"
        }
        ModalBottomSheet(
            onDismissRequest = { selectedPeerForMenu = null },
            sheetState = rememberModalBottomSheetState(skipPartiallyExpanded = true),
            containerColor = colors.surface
        ) {
            Column(
                modifier = Modifier
                    .fillMaxWidth()
                    .navigationBarsPadding()
                    .padding(bottom = 20.dp)
            ) {
                Row(
                    modifier = Modifier
                        .fillMaxWidth()
                        .padding(horizontal = 20.dp, vertical = 10.dp),
                    verticalAlignment = Alignment.CenterVertically
                ) {
                    MisoAvatar(label = label, size = 38.dp, showConnectedDot = true)
                    Spacer(modifier = Modifier.width(12.dp))
                    Column {
                        Text(label, style = MaterialTheme.typography.titleMedium, color = colors.textPrimary)
                        Text(
                            text = when {
                                peerMenu.verified -> "Verified identity · connected"
                                contactIdHex != null -> "Encrypted Bluetooth link"
                                else -> "Relay-only encrypted link"
                            },
                            style = MaterialTheme.typography.bodySmall,
                            color = if (peerMenu.verified) colors.positive else colors.textSecondary
                        )
                    }
                }
                MisoHairline(modifier = Modifier.padding(vertical = 4.dp))

                if (peerMenu.handshakeComplete && contactIdHex != null) {
                    MisoSheetActionRow(
                        icon = Icons.Outlined.ChatBubbleOutline,
                        label = if (peerMenu.isKnownContact) "Open conversation" else "Start encrypted chat",
                        onClick = {
                            selectedPeerForMenu = null
                            onStartChatWithPeer(peerMenu.linkId.toLong())
                        }
                    )
                    MisoSheetActionRow(
                        icon = Icons.Outlined.VerifiedUser,
                        label = if (peerMenu.isKnownContact) "Verify identity" else "View identity fingerprint",
                        onClick = {
                            selectedPeerForMenu = null
                            scope.launch {
                                val digits = if (peerMenu.isKnownContact) {
                                    onVerifyContact(contactIdHex)
                                } else {
                                    null
                                }
                                peerIdentityModal = peerMenu to digits
                            }
                        }
                    )
                }
                MisoSheetActionRow(
                    icon = Icons.Outlined.QrCode2,
                    label = "Share my invitation QR",
                    onClick = {
                        selectedPeerForMenu = null
                        onShowMyInvite()
                    }
                )
                MisoHairline(modifier = Modifier.padding(vertical = 4.dp))
                MisoSheetActionRow(
                    icon = Icons.Outlined.LinkOff,
                    label = "Disconnect",
                    onClick = {
                        selectedPeerForMenu = null
                        onDisconnectPeer(peerMenu.linkId.toLong())
                    }
                )
                MisoSheetActionRow(
                    icon = Icons.Outlined.Block,
                    label = "Block peer",
                    destructive = true,
                    onClick = {
                        selectedPeerForMenu = null
                        confirmBlockPeer = peerMenu
                    }
                )
            }
        }
    }

    // Discovered device contextual bottom sheet
    val discMenu = selectedDiscoveredForMenu
    if (discMenu != null) {
        ModalBottomSheet(
            onDismissRequest = { selectedDiscoveredForMenu = null },
            sheetState = rememberModalBottomSheetState(skipPartiallyExpanded = true),
            containerColor = colors.surface
        ) {
            Column(
                modifier = Modifier
                    .fillMaxWidth()
                    .navigationBarsPadding()
                    .padding(bottom = 20.dp)
            ) {
                Text(
                    text = "Nearby MISO (${discMenu.discoveryIdHex.take(8)})",
                    style = MaterialTheme.typography.titleMedium,
                    color = colors.textPrimary,
                    modifier = Modifier.padding(horizontal = 20.dp, vertical = 10.dp)
                )
                MisoHairline()
                MisoSheetActionRow(
                    icon = Icons.Outlined.Link,
                    label = if (discMenu.connecting) "Connecting..." else "Connect over Bluetooth",
                    enabled = !discMenu.connecting,
                    onClick = {
                        selectedDiscoveredForMenu = null
                        onConnectDiscovered(discMenu.address)
                    }
                )
                MisoSheetActionRow(
                    icon = Icons.Outlined.QrCode2,
                    label = "Share my invitation QR",
                    onClick = {
                        selectedDiscoveredForMenu = null
                        onShowMyInvite()
                    }
                )
            }
        }
    }

    // Peer identity / verification dialog
    val peerIdInfo = peerIdentityModal
    if (peerIdInfo != null) {
        val (peer, safetyDigits) = peerIdInfo
        val contactId = peer.contactIdHex
        val name = peer.nickname.ifBlank { "MISO ${contactId.orEmpty().take(8)}" }
        if (safetyDigits != null && contactId != null) {
            SafetyNumberDialog(
                contactName = name,
                digits = safetyDigits,
                verified = peer.verified,
                onToggleVerified = { newState ->
                    onSetContactVerified(contactId, newState)
                    peerIdentityModal = null
                },
                onDismiss = { peerIdentityModal = null }
            )
        } else {
            AlertDialog(
                onDismissRequest = { peerIdentityModal = null },
                containerColor = colors.surface,
                title = { Text("$name identity") },
                text = {
                    Column(verticalArrangement = Arrangement.spacedBy(10.dp)) {
                        Text(
                            text = "This device shared its signed public key over an encrypted link. Start a chat or scan their QR code in person to verify their 60-digit safety number.",
                            style = MaterialTheme.typography.bodySmall,
                            color = colors.textSecondary
                        )
                        if (peer.fingerprint.isNotBlank()) {
                            Surface(
                                color = colors.surfaceSecondary,
                                shape = RoundedCornerShape(12.dp),
                                modifier = Modifier.fillMaxWidth()
                            ) {
                                Column(modifier = Modifier.padding(12.dp)) {
                                    Text("FINGERPRINT", style = MaterialTheme.typography.labelSmall, color = colors.textSecondary)
                                    Spacer(modifier = Modifier.height(4.dp))
                                    Text(formatGroupedDigits(peer.fingerprint), style = MonoStyle, color = colors.textPrimary)
                                }
                            }
                        }
                    }
                },
                confirmButton = {
                    Button(
                        onClick = {
                            peerIdentityModal = null
                            onStartChatWithPeer(peer.linkId.toLong())
                        },
                        colors = ButtonDefaults.buttonColors(containerColor = colors.accent)
                    ) { Text("Start chat") }
                },
                dismissButton = {
                    TextButton(onClick = { peerIdentityModal = null }) { Text("Close") }
                }
            )
        }
    }

    // Block peer confirmation
    val blockTarget = confirmBlockPeer
    if (blockTarget != null) {
        val name = blockTarget.nickname.ifBlank { "this device" }
        AlertDialog(
            onDismissRequest = { confirmBlockPeer = null },
            containerColor = colors.surface,
            title = { Text("Block $name?") },
            text = {
                Text(
                    "MISO will disconnect from this device and reject future messages from their identity.",
                    color = colors.textSecondary
                )
            },
            confirmButton = {
                Button(
                    onClick = {
                        confirmBlockPeer = null
                        onBlockPeer(blockTarget.linkId.toLong())
                    },
                    colors = ButtonDefaults.buttonColors(containerColor = colors.destructive)
                ) { Text("Block") }
            },
            dismissButton = {
                TextButton(onClick = { confirmBlockPeer = null }) { Text("Cancel") }
            }
        )
    }
}

@OptIn(ExperimentalFoundationApi::class)
@Composable
private fun ConnectedPeerRow(
    peer: PeerInfo,
    onStartChat: () -> Unit,
    onOpenMenu: () -> Unit
) {
    val colors = MaterialTheme.miso
    val contactIdHex = peer.contactIdHex
    val label = peer.nickname.ifBlank {
        if (contactIdHex != null) "MISO ${contactIdHex.take(8)}" else "Anonymous relay device"
    }

    Row(
        modifier = Modifier
            .fillMaxWidth()
            .combinedClickable(
                onClick = {
                    if (peer.handshakeComplete && contactIdHex != null) {
                        onStartChat()
                    } else {
                        onOpenMenu()
                    }
                },
                onLongClick = onOpenMenu
            )
            .padding(start = 14.dp, end = 6.dp, top = 12.dp, bottom = 12.dp),
        verticalAlignment = Alignment.CenterVertically
    ) {
        MisoAvatar(
            label = label,
            size = 42.dp,
            showConnectedDot = peer.handshakeComplete
        )
        Spacer(modifier = Modifier.width(12.dp))
        Column(modifier = Modifier.weight(1f)) {
            Row(verticalAlignment = Alignment.CenterVertically) {
                Text(
                    text = label,
                    style = MaterialTheme.typography.titleSmall,
                    color = colors.textPrimary,
                    maxLines = 1,
                    overflow = TextOverflow.Ellipsis,
                    modifier = Modifier.weight(1f, fill = false)
                )
                if (peer.verified) {
                    Spacer(modifier = Modifier.width(5.dp))
                    Icon(
                        Icons.Outlined.VerifiedUser,
                        contentDescription = "Verified",
                        tint = colors.positive,
                        modifier = Modifier.size(14.dp)
                    )
                }
            }
            val stateText = when {
                !peer.handshakeComplete -> "Securing connection..."
                contactIdHex != null -> "Encrypted link · ready to message"
                else -> "Relay link · profile hidden"
            }
            Text(
                text = stateText,
                style = MaterialTheme.typography.bodySmall,
                color = if (peer.handshakeComplete) colors.positive else colors.textSecondary,
                maxLines = 1,
                overflow = TextOverflow.Ellipsis
            )
        }
        if (peer.handshakeComplete && contactIdHex != null) {
            TextButton(onClick = onStartChat) {
                Text(
                    text = if (peer.isKnownContact) "Chat" else "Message",
                    color = colors.accent
                )
            }
        }
        IconButton(onClick = onOpenMenu) {
            Icon(
                Icons.Outlined.MoreVert,
                contentDescription = "Peer actions",
                tint = colors.textSecondary,
                modifier = Modifier.size(20.dp)
            )
        }
    }
}

@OptIn(ExperimentalFoundationApi::class)
@Composable
private fun DiscoveredDeviceRow(
    device: DiscoveredDevice,
    onConnect: () -> Unit,
    onOpenMenu: () -> Unit
) {
    val colors = MaterialTheme.miso
    val signalLabel = when {
        device.rssi >= -62 -> "Strong signal"
        device.rssi >= -78 -> "Good signal"
        else -> "Weak signal"
    }

    Row(
        modifier = Modifier
            .fillMaxWidth()
            .combinedClickable(
                onClick = { if (!device.connecting) onConnect() },
                onLongClick = onOpenMenu
            )
            .padding(start = 14.dp, end = 6.dp, top = 12.dp, bottom = 12.dp),
        verticalAlignment = Alignment.CenterVertically
    ) {
        MisoAvatar(
            label = device.discoveryIdHex.take(1),
            size = 42.dp
        )
        Spacer(modifier = Modifier.width(12.dp))
        Column(modifier = Modifier.weight(1f)) {
            Text(
                text = "Nearby MISO (${device.discoveryIdHex.take(8)})",
                style = MaterialTheme.typography.titleSmall,
                color = colors.textPrimary,
                maxLines = 1,
                overflow = TextOverflow.Ellipsis
            )
            Text(
                text = if (device.connecting) "Connecting..." else "$signalLabel · rotating ID",
                style = MaterialTheme.typography.bodySmall,
                color = colors.textSecondary
            )
        }
        TextButton(
            onClick = onConnect,
            enabled = !device.connecting
        ) {
            Text(
                text = if (device.connecting) "Linking" else "Connect",
                color = if (device.connecting) colors.textTertiary else colors.accent
            )
        }
        IconButton(onClick = onOpenMenu) {
            Icon(
                Icons.Outlined.MoreVert,
                contentDescription = "Device actions",
                tint = colors.textSecondary,
                modifier = Modifier.size(20.dp)
            )
        }
    }
}
