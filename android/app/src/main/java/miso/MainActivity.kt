package miso

import android.Manifest
import android.content.Intent
import android.content.pm.PackageManager
import android.os.Bundle
import android.view.WindowManager
import androidx.activity.ComponentActivity
import androidx.activity.compose.rememberLauncherForActivityResult
import androidx.activity.compose.setContent
import androidx.activity.enableEdgeToEdge
import androidx.activity.result.contract.ActivityResultContracts
import androidx.compose.animation.AnimatedContent
import androidx.compose.animation.fadeIn
import androidx.compose.animation.fadeOut
import androidx.compose.animation.slideInHorizontally
import androidx.compose.animation.slideOutHorizontally
import androidx.compose.animation.togetherWith
import androidx.compose.material3.AlertDialog
import androidx.compose.material3.Button
import androidx.compose.material3.ButtonDefaults
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.Text
import androidx.compose.material3.TextButton
import androidx.compose.runtime.LaunchedEffect
import androidx.compose.runtime.collectAsState
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.setValue
import androidx.core.content.ContextCompat
import miso.core.InternetConnectionState
import miso.permissions.PermissionHelper
import miso.ui.AddInviteSheet
import miso.ui.AppLockOverlay
import miso.ui.ChatScreen
import miso.ui.ChatsHomeSkeleton
import miso.ui.MainShell
import miso.ui.MainTab
import miso.ui.MessageTextScale
import miso.ui.MisoTheme
import miso.ui.PassphraseDialog
import miso.ui.ShowInviteSheet
import miso.ui.ThemeMode
import miso.ui.WelcomeScreen
import miso.ui.miso

class MainActivity : ComponentActivity() {

    private val controller: MisoController
        get() = (application as MisoApp).controller

    private var lockedState = mutableStateOf(false)
    private var backgroundedAtMs = 0L

    override fun onStop() {
        super.onStop()
        backgroundedAtMs = System.currentTimeMillis()
    }

    override fun onResume() {
        super.onResume()
        controller.refreshBluetoothStatus()
        val st = controller.state.value
        if (backgroundedAtMs > 0L && st.hasIdentity && st.prefs.appLockEnabled) {
            val elapsedSecs = (System.currentTimeMillis() - backgroundedAtMs) / 1000L
            val timeoutSecs = st.prefs.appLockTimeoutSecs.toLong()
            if (timeoutSecs == 0L || elapsedSecs >= timeoutSecs) {
                lockedState.value = true
            }
        }
        backgroundedAtMs = 0L
    }

    override fun onNewIntent(intent: Intent) {
        super.onNewIntent(intent)
        handleNotificationIntent(intent)
    }

    private fun handleNotificationIntent(intent: Intent?) {
        val contactId = intent?.getStringExtra(MisoController.EXTRA_OPEN_CONTACT_ID)
        if (!contactId.isNullOrBlank()) {
            controller.openConversation(contactId)
        }
    }

    override fun onCreate(savedInstanceState: Bundle?) {
        super.onCreate(savedInstanceState)
        enableEdgeToEdge()
        handleNotificationIntent(intent)

        setContent {
            val state by controller.state.collectAsState()
            val themeMode = ThemeMode.fromCode(state.prefs.themeMode.toInt())
            val accentColorArgb = state.prefs.accentColorArgb.toInt()
            val textScale = MessageTextScale.fromCode(state.prefs.messageTextScale.toInt())

            // Apply or clear FLAG_SECURE live when Screenshot Protection changes
            LaunchedEffect(state.prefs.screenshotProtection) {
                if (state.prefs.screenshotProtection) {
                    window.addFlags(WindowManager.LayoutParams.FLAG_SECURE)
                } else {
                    window.clearFlags(WindowManager.LayoutParams.FLAG_SECURE)
                }
            }

            // Lock on initial cold launch if app lock is enabled
            var initialLockChecked by remember { mutableStateOf(false) }
            LaunchedEffect(state.initialized) {
                if (state.initialized && !initialLockChecked) {
                    initialLockChecked = true
                    if (state.hasIdentity && state.prefs.appLockEnabled) {
                        lockedState.value = true
                    }
                }
            }

            MisoTheme(
                themeMode = themeMode,
                accentColorArgb = accentColorArgb,
                messageTextScale = textScale,
                hapticsEnabled = state.prefs.hapticsEnabled,
                userReducedMotion = state.prefs.reducedMotion
            ) {
                val colors = MaterialTheme.miso
                var selectedTab by remember { mutableStateOf(MainTab.CHATS) }
                var showMyInvite by remember { mutableStateOf(false) }
                var showAddInvite by remember { mutableStateOf(false) }
                var showWelcomeRestorePass by remember { mutableStateOf(false) }
                var showLegacyLocationNotice by remember { mutableStateOf(false) }
                var pendingExportPassphrase by remember { mutableStateOf<String?>(null) }
                var pendingRestorePassphrase by remember { mutableStateOf<String?>(null) }
                var pendingSaveTransferId by remember { mutableStateOf<String?>(null) }
                var hasCameraPerm by remember { mutableStateOf(PermissionHelper.hasCameraPermission(this)) }
                var hasMicPerm by remember {
                    mutableStateOf(
                        ContextCompat.checkSelfPermission(this, Manifest.permission.RECORD_AUDIO) ==
                            PackageManager.PERMISSION_GRANTED
                    )
                }

                val btPermissionLauncher = rememberLauncherForActivityResult(
                    contract = ActivityResultContracts.RequestMultiplePermissions()
                ) {
                    if (PermissionHelper.hasBluetoothPermissions(this)) {
                        controller.startNearbyDiscovery()
                    } else {
                        controller.refreshBluetoothStatus()
                    }
                }

                val cameraPermissionLauncher = rememberLauncherForActivityResult(
                    contract = ActivityResultContracts.RequestPermission()
                ) { granted ->
                    hasCameraPerm = granted
                }

                val micPermissionLauncher = rememberLauncherForActivityResult(
                    contract = ActivityResultContracts.RequestPermission()
                ) { granted ->
                    hasMicPerm = granted
                }

                val createBackupLauncher = rememberLauncherForActivityResult(
                    contract = ActivityResultContracts.CreateDocument("application/octet-stream")
                ) { uri ->
                    val pass = pendingExportPassphrase
                    pendingExportPassphrase = null
                    if (uri != null && pass != null) {
                        controller.exportBackupToUri(uri, pass)
                    }
                }

                val openBackupLauncher = rememberLauncherForActivityResult(
                    contract = ActivityResultContracts.OpenDocument()
                ) { uri ->
                    val pass = pendingRestorePassphrase
                    pendingRestorePassphrase = null
                    if (uri != null && pass != null) {
                        controller.restoreBackupFromUri(uri, pass)
                    }
                }

                val pickAttachmentLauncher = rememberLauncherForActivityResult(
                    contract = ActivityResultContracts.OpenDocument()
                ) { uri ->
                    val target = state.activeChatContactId
                    if (uri != null && target != null) {
                        controller.sendFileFromUri(target, uri)
                    }
                }

                val saveAttachmentLauncher = rememberLauncherForActivityResult(
                    contract = ActivityResultContracts.CreateDocument("*/*")
                ) { uri ->
                    val tid = pendingSaveTransferId
                    pendingSaveTransferId = null
                    if (uri != null && tid != null) {
                        controller.saveAttachmentToUri(tid, uri)
                    }
                }

                fun toggleDiscovery(enable: Boolean) {
                    controller.clearNotices()
                    if (!enable) {
                        controller.stopNearbyDiscovery()
                        return
                    }
                    if (PermissionHelper.hasBluetoothPermissions(this)) {
                        controller.startNearbyDiscovery()
                    } else if (PermissionHelper.needsLegacyLocationExplanation()) {
                        showLegacyLocationNotice = true
                    } else {
                        btPermissionLauncher.launch(
                            PermissionHelper.requiredBluetoothPermissions().toTypedArray()
                        )
                    }
                }

                when {
                    !state.initialized -> {
                        // Genuine cold-start skeleton matching home layout proportions
                        ChatsHomeSkeleton()
                    }

                    state.hasIdentity && lockedState.value -> {
                        AppLockOverlay(onUnlocked = { lockedState.value = false })
                    }

                    !state.hasIdentity -> {
                        WelcomeScreen(
                            busy = state.busy,
                            errorMessage = state.errorMessage,
                            onCreateIdentity = { nick -> controller.createIdentity(nick) },
                            onRequestRestoreBackup = { showWelcomeRestorePass = true }
                        )
                    }

                    else -> {
                        AnimatedContent(
                            targetState = state.activeChatContactId,
                            transitionSpec = {
                                if (targetState != null && initialState == null) {
                                    (slideInHorizontally { it / 4 } + fadeIn()) togetherWith
                                        (slideOutHorizontally { -it / 6 } + fadeOut())
                                } else if (targetState == null && initialState != null) {
                                    (slideInHorizontally { -it / 6 } + fadeIn()) togetherWith
                                        (slideOutHorizontally { it / 4 } + fadeOut())
                                } else {
                                    fadeIn() togetherWith fadeOut()
                                }
                            },
                            label = "mainChatTransition"
                        ) { activeContactId ->
                            if (activeContactId != null) {
                                val contact = state.contacts.find { it.idHex == activeContactId }
                                if (contact == null) {
                                    LaunchedEffect(activeContactId) { controller.closeConversation() }
                                } else {
                                    val activeLink = state.connectedPeers
                                        .firstOrNull { it.contactIdHex == contact.idHex }
                                        ?.linkId?.toLong()

                                    ChatScreen(
                                        contact = contact,
                                        allContacts = state.contacts,
                                        myInviteCode = state.identity?.inviteCode.orEmpty(),
                                        messages = state.activeChatMessages,
                                        loadingMessages = state.loadingMessages,
                                        highlightMessageId = state.highlightMessageId,
                                        activeLinkId = activeLink,
                                        transportMode = state.transportStatus.transportMode.toInt(),
                                        internetRelayConnected = state.transportStatus.internetState == InternetConnectionState.CONNECTED,
                                        internetAvailable = state.internetAvailable,
                                        hasRecordAudioPermission = hasMicPerm,
                                        onRequestRecordAudioPermission = {
                                            micPermissionLauncher.launch(Manifest.permission.RECORD_AUDIO)
                                        },
                                        onRequestPickFile = {
                                            pickAttachmentLauncher.launch(arrayOf("*/*"))
                                        },
                                        onRequestSaveAttachment = { tid, fileName, _ ->
                                            pendingSaveTransferId = tid
                                            saveAttachmentLauncher.launch(fileName)
                                        },
                                        onReadAttachment = { tid -> controller.readAttachment(tid) },
                                        onClearHighlight = { controller.clearHighlightMessage() },
                                        onBack = { controller.closeConversation() },
                                        onSendMessage = { text -> controller.sendMessage(contact.idHex, text) },
                                        onSendReply = { text, replyId, quote ->
                                            controller.sendReply(contact.idHex, text, replyId, quote)
                                        },
                                        onEditMessage = { msgId, newText ->
                                            controller.editMessage(contact.idHex, msgId, newText)
                                        },
                                        onDeleteMessageLocal = { msgId ->
                                            controller.deleteMessageLocal(msgId)
                                        },
                                        onDeleteMessageForEveryone = { msgId ->
                                            controller.deleteMessageForEveryone(contact.idHex, msgId)
                                        },
                                        onToggleReaction = { msgId, emoji ->
                                            controller.toggleReaction(contact.idHex, msgId, emoji)
                                        },
                                        onSetMessagePinned = { msgId, pinned ->
                                            controller.setMessagePinned(msgId, pinned)
                                        },
                                        onSendVoiceNote = { durMs, wave, bytes ->
                                            controller.sendVoiceNote(contact.idHex, durMs, wave, bytes)
                                        },
                                        onForwardMessage = { targetId, text ->
                                            controller.sendMessage(targetId, text)
                                        },
                                        onLoadSafetyNumber = { controller.safetyNumber(contact.idHex) },
                                        onSetContactNickname = { nick ->
                                            controller.setContactNickname(contact.idHex, nick)
                                        },
                                        onSetVerified = { v -> controller.setContactVerified(contact.idHex, v) },
                                        onSetMuted = { m -> controller.setContactMuted(contact.idHex, m) },
                                        onSetDisappearing = { secs -> controller.setContactDisappearing(contact.idHex, secs) },
                                        onSetBlocked = { b -> controller.setContactBlocked(contact.idHex, b) },
                                        onClearHistory = { controller.clearConversation(contact.idHex) },
                                        onDisconnectLink = { lid -> controller.disconnectPeer(lid) },
                                        onDeleteContact = { controller.deleteContact(contact.idHex) }
                                    )
                                }
                            } else {
                                MainShell(
                                    state = state,
                                    selectedTab = selectedTab,
                                    onSelectTab = {
                                        controller.clearNotices()
                                        selectedTab = it
                                    },
                                    onToggleDiscovery = ::toggleDiscovery,
                                    onSetTransportMode = { mode -> controller.setTransportMode(mode) },
                                    onSetAutoFallbackNearby = { en -> controller.setAutoFallbackNearby(en) },
                                    onSetRelayUrl = { url -> controller.setRelayUrl(url) },
                                    onReconnectRelay = { controller.reconnectInternetRelay() },
                                    onOpenChat = { id, highlightId ->
                                        controller.openConversation(id, highlightId)
                                    },
                                    onShowMyInvite = { showMyInvite = true },
                                    onAddInvite = { showAddInvite = true },
                                    onConnectDiscovered = { addr -> controller.connectToDiscoveredDevice(addr) },
                                    onDisconnectPeer = { lid -> controller.disconnectPeer(lid) },
                                    onStartChatWithPeer = { lid ->
                                        controller.startChatWithPeer(lid) { }
                                    },
                                    onBlockPeer = { lid -> controller.blockPeer(lid) },
                                    onSetDiscoverable = { enabled -> controller.setDiscoverable(enabled) },
                                    onUpdateNickname = { nick -> controller.updateNickname(nick) },
                                    onRequestExportBackup = { pass ->
                                        pendingExportPassphrase = pass
                                        createBackupLauncher.launch("miso-backup.misobak")
                                    },
                                    onRequestRestoreBackup = { pass ->
                                        pendingRestorePassphrase = pass
                                        openBackupLauncher.launch(arrayOf("*/*"))
                                    },
                                    onVerifyContact = { id -> controller.safetyNumber(id) },
                                    onSetContactVerified = { id, v -> controller.setContactVerified(id, v) },
                                    onSetContactPinned = { id, p -> controller.setContactPinned(id, p) },
                                    onSetContactArchived = { id, a -> controller.setContactArchived(id, a) },
                                    onSetContactMuted = { id, m -> controller.setContactMuted(id, m) },
                                    onSetContactBlocked = { id, b -> controller.setContactBlocked(id, b) },
                                    onClearConversation = { id -> controller.clearConversation(id) },
                                    onDeleteContact = { id -> controller.deleteContact(id) },
                                    onUpdateThemeMode = { mode -> controller.updateThemeMode(mode) },
                                    onUpdateAccentColor = { argb -> controller.updateAccentColor(argb) },
                                    onUpdateMessageTextScale = { s -> controller.updateMessageTextScale(s) },
                                    onSetHapticsEnabled = { en -> controller.setHapticsEnabled(en) },
                                    onSetReducedMotion = { en -> controller.setReducedMotion(en) },
                                    onSetAppLockEnabled = { enabled -> controller.setAppLockEnabled(enabled) },
                                    onSetAppLockTimeoutSecs = { secs -> controller.setAppLockTimeoutSecs(secs) },
                                    onManualLock = { lockedState.value = true },
                                    onSetScreenshotProtection = { en -> controller.setScreenshotProtection(en) },
                                    onSetInvisibleMode = { en -> controller.setInvisibleMode(en) },
                                    onSetNotificationPreviewMode = { mode -> controller.setNotificationPreviewMode(mode) },
                                    onSetNotificationsEnabled = { enabled -> controller.setNotificationsEnabled(enabled) },
                                    onSetDefaultDisappearing = { secs -> controller.setDefaultDisappearingSecs(secs) },
                                    onClearAttachmentCache = { controller.clearAttachmentCache() },
                                    onWipeAllData = { controller.secureWipeAllData() },
                                    onSearchMessages = { q -> controller.searchMessages(q) },
                                    onRecordRecentSearch = { q -> controller.addRecentSearch(q) },
                                    onClearRecentSearches = { controller.clearRecentSearches() }
                                )
                            }
                        }
                    }
                }

                if (showMyInvite && state.identity != null) {
                    ShowInviteSheet(
                        nickname = state.identity!!.nickname,
                        inviteCode = state.identity!!.inviteCode,
                        fingerprint = state.identity!!.fingerprint,
                        onDismiss = { showMyInvite = false }
                    )
                }

                if (showAddInvite) {
                    AddInviteSheet(
                        hasCameraPermission = hasCameraPerm,
                        onRequestCameraPermission = {
                            cameraPermissionLauncher.launch(Manifest.permission.CAMERA)
                        },
                        onAcceptInvite = { code -> controller.acceptInvite(code) },
                        onDismiss = { showAddInvite = false }
                    )
                }

                if (showWelcomeRestorePass) {
                    PassphraseDialog(
                        title = "Restore encrypted backup",
                        description = "Enter the passphrase used when creating your MISO backup file.",
                        confirmLabel = "Select backup file",
                        requireConfirmation = false,
                        onConfirm = { pass ->
                            showWelcomeRestorePass = false
                            pendingRestorePassphrase = pass
                            openBackupLauncher.launch(arrayOf("*/*"))
                        },
                        onDismiss = { showWelcomeRestorePass = false }
                    )
                }

                if (showLegacyLocationNotice) {
                    AlertDialog(
                        onDismissRequest = { showLegacyLocationNotice = false },
                        containerColor = colors.surface,
                        title = { Text("Bluetooth scanning permission") },
                        text = {
                            Text(
                                "On Android 11 and older, the operating system requires Location permission to return Bluetooth Low Energy scan results. MISO never accesses GPS, maps, or location history.",
                                color = colors.textSecondary
                            )
                        },
                        confirmButton = {
                            Button(
                                onClick = {
                                    showLegacyLocationNotice = false
                                    btPermissionLauncher.launch(
                                        PermissionHelper.requiredBluetoothPermissions().toTypedArray()
                                    )
                                },
                                colors = ButtonDefaults.buttonColors(containerColor = colors.accent)
                            ) { Text("Continue") }
                        },
                        dismissButton = {
                            TextButton(onClick = { showLegacyLocationNotice = false }) { Text("Cancel") }
                        }
                    )
                }
            }
        }
    }
}
