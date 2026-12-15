package miso

import android.Manifest
import android.app.NotificationChannel
import android.app.NotificationManager
import android.app.PendingIntent
import android.content.Context
import android.content.Intent
import android.content.pm.PackageManager
import android.net.Uri
import android.os.Build
import android.provider.OpenableColumns
import androidx.core.app.NotificationCompat
import androidx.core.content.ContextCompat
import kotlinx.coroutines.CoroutineScope
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.SupervisorJob
import kotlinx.coroutines.delay
import kotlinx.coroutines.flow.MutableStateFlow
import kotlinx.coroutines.flow.StateFlow
import kotlinx.coroutines.flow.asStateFlow
import kotlinx.coroutines.flow.update
import kotlinx.coroutines.isActive
import kotlinx.coroutines.launch
import kotlinx.coroutines.withContext
import miso.bluetooth.BleTransport
import miso.bluetooth.DiscoveredDevice
import miso.bluetooth.MeshForegroundService
import miso.core.AppPreferences
import miso.core.ContactInfo
import miso.core.EngineAction
import miso.core.InternetConnectionState
import miso.core.LocalIdentityInfo
import miso.core.MediaType
import miso.core.MessageInfo
import miso.core.MisoEngine
import miso.core.PeerInfo
import miso.core.SearchHit
import miso.core.SecurityStatus
import miso.core.TransportStatusInfo
import miso.platform.InternetRelayClient
import miso.platform.NetworkMonitor
import miso.ui.DEFAULT_ACCENT_ARGB
import miso.ui.MessageTextScale
import miso.ui.ThemeMode
import miso.ui.formatByteSize

data class MisoUiState(
    val initialized: Boolean = false,
    val hasIdentity: Boolean = false,
    val identity: LocalIdentityInfo? = null,
    val contacts: List<ContactInfo> = emptyList(),
    val activeChatContactId: String? = null,
    val highlightMessageId: String? = null,
    val loadingMessages: Boolean = false,
    val activeChatMessages: List<MessageInfo> = emptyList(),
    val connectedPeers: List<PeerInfo> = emptyList(),
    val discoveredDevices: List<DiscoveredDevice> = emptyList(),
    val discoveryActive: Boolean = false,
    val discoverable: Boolean = true,
    val bluetoothEnabled: Boolean = false,
    val isAdvertising: Boolean = false,
    val isScanning: Boolean = false,
    val transportNotice: String? = null,
    val internetAvailable: Boolean = false,
    val transportStatus: TransportStatusInfo = TransportStatusInfo(
        transportMode = 0u,
        autoFallbackNearby = false,
        relayUrl = "",
        internetState = InternetConnectionState.DISCONNECTED,
        internetError = null,
        internetOnlineContacts = 0u,
        bleConnectedLinks = 0u
    ),
    val recentSearches: List<String> = emptyList(),
    val securityStatus: SecurityStatus? = null,
    val prefs: AppPreferences = AppPreferences(
        themeMode = 0u,
        accentColorArgb = DEFAULT_ACCENT_ARGB.toUInt(),
        appLockEnabled = false,
        appLockTimeoutSecs = 0uL,
        hideNotificationPreviews = true,
        notificationPreviewMode = 0u,
        notificationsEnabled = true,
        defaultDisappearingSecs = 0uL,
        screenshotProtection = false,
        invisibleMode = false,
        messageTextScale = 1u,
        hapticsEnabled = true,
        reducedMotion = false,
        lastBackupAt = 0uL,
        lastBackupSize = 0uL,
        transportMode = 0u,
        autoFallbackNearby = false,
        relayUrl = ""
    ),
    val busy: Boolean = false,
    val errorMessage: String? = null,
    val statusMessage: String? = null
)

/**
 * Thin coordinator bridging Android platform APIs (Keystore, TLS WebSocket relay,
 * ConnectivityManager, BLE, SAF files, Notifications) and the Rust MisoEngine.
 * Contains no cryptography, protocol, or routing logic.
 */
class MisoController(private val appContext: Context) :
    BleTransport.Listener,
    InternetRelayClient.Listener {
    companion object {
        private const val MSG_CHANNEL_ID = "miso_messages"
        const val EXTRA_OPEN_CONTACT_ID = "miso.extra.CONTACT_ID"
        private const val MAX_BLE_FILE_BYTES = 288 * 1024
        const val MODE_INTERNET = 0
        const val MODE_NEARBY = 1
    }

    private val scope = CoroutineScope(SupervisorJob() + Dispatchers.IO)
    private val engineLock = Any()

    @Volatile
    private var engine: MisoEngine = openEngine()

    private val ble = BleTransport(appContext, this)
    private val networkMonitor = NetworkMonitor(appContext)
    private val relayClient = InternetRelayClient(this)

    private val _state = MutableStateFlow(MisoUiState())
    val state: StateFlow<MisoUiState> = _state.asStateFlow()

    init {
        networkMonitor.start()
        scope.launch {
            refreshAll()
            syncInternetRelayConnection()
        }
        scope.launch {
            networkMonitor.isInternetAvailable.collect { available ->
                _state.update { it.copy(internetAvailable = available) }
                syncInternetRelayConnection()
            }
        }
        scope.launch {
            while (isActive) {
                delay(15_000L)
                if (_state.value.hasIdentity) {
                    tick()
                }
            }
        }
    }

    private fun openEngine(): MisoEngine {
        val masterKey = KeyStoreVault.loadOrCreateMasterKey(appContext)
        return try {
            MisoEngine.open(
                dbPath = KeyStoreVault.databaseFile(appContext).absolutePath,
                masterKey = masterKey,
                nowSecs = nowSecs()
            )
        } finally {
            masterKey.fill(0)
        }
    }

    private fun nowSecs(): ULong = (System.currentTimeMillis() / 1000L).toULong()

    fun clearNotices() {
        _state.update { it.copy(errorMessage = null, statusMessage = null) }
    }

    fun clearHighlightMessage() {
        _state.update { it.copy(highlightMessageId = null) }
    }

    fun refreshBluetoothStatus() {
        _state.update {
            it.copy(
                bluetoothEnabled = ble.isBluetoothEnabled(),
                discoveryActive = ble.isRunning,
                isAdvertising = ble.isAdvertising,
                isScanning = ble.isScanning,
                transportNotice = ble.lastError,
                discoveredDevices = ble.snapshotDiscovered()
            )
        }
    }

    // ---- Identity ----

    fun createIdentity(nickname: String) {
        scope.launch {
            _state.update { it.copy(busy = true, errorMessage = null) }
            runCatching {
                synchronized(engineLock) {
                    engine.createIdentity(nickname, nowSecs())
                }
            }.onFailure { err ->
                _state.update { it.copy(busy = false, errorMessage = friendlyError(err, "Failed to create identity.")) }
            }.onSuccess {
                refreshAll()
                syncInternetRelayConnection()
                _state.update { it.copy(busy = false) }
            }
        }
    }

    fun updateNickname(nickname: String) {
        scope.launch {
            runCatching {
                synchronized(engineLock) {
                    engine.setNickname(nickname)
                }
            }.onFailure { err ->
                _state.update { it.copy(errorMessage = friendlyError(err, "Could not update display name.")) }
            }.onSuccess {
                refreshAll()
                _state.update { it.copy(statusMessage = "Display name updated.") }
            }
        }
    }

    // ---- App Preferences ----

    private fun updatePrefs(transform: (AppPreferences) -> AppPreferences) {
        // Optimistic immediate UI update for silky live theme & toggle feedback
        _state.update { it.copy(prefs = transform(it.prefs)) }
        scope.launch {
            runCatching {
                val updated = synchronized(engineLock) {
                    val current = engine.appPreferences()
                    val next = transform(current)
                    engine.setAppPreferences(next)
                    next
                }
                val sec = synchronized(engineLock) {
                    runCatching { engine.securityStatus(nowSecs()) }.getOrNull()
                }
                _state.update { it.copy(prefs = updated, securityStatus = sec) }
            }.onFailure { err ->
                _state.update { it.copy(errorMessage = friendlyError(err, "Could not save setting.")) }
            }
        }
    }

    fun updateThemeMode(mode: ThemeMode) {
        updatePrefs { it.copy(themeMode = mode.code.toUByte()) }
    }

    fun updateAccentColor(argb: Int) {
        updatePrefs { it.copy(accentColorArgb = argb.toUInt()) }
    }

    fun updateMessageTextScale(scale: MessageTextScale) {
        updatePrefs { it.copy(messageTextScale = scale.code.toUByte()) }
    }

    fun setHapticsEnabled(enabled: Boolean) {
        updatePrefs { it.copy(hapticsEnabled = enabled) }
    }

    fun setReducedMotion(enabled: Boolean) {
        updatePrefs { it.copy(reducedMotion = enabled) }
    }

    fun setAppLockEnabled(enabled: Boolean) {
        updatePrefs { it.copy(appLockEnabled = enabled) }
    }

    fun setAppLockTimeoutSecs(secs: Long) {
        updatePrefs { it.copy(appLockTimeoutSecs = secs.coerceAtLeast(0L).toULong()) }
    }

    fun setScreenshotProtection(enabled: Boolean) {
        updatePrefs { it.copy(screenshotProtection = enabled) }
    }

    fun setInvisibleMode(enabled: Boolean) {
        updatePrefs { it.copy(invisibleMode = enabled) }
        scope.launch {
            synchronized(engineLock) {
                engine.setDiscoverable(!enabled)
            }
            if (enabled && ble.isRunning) {
                stopNearbyDiscovery()
            }
            _state.update {
                it.copy(
                    discoverable = !enabled,
                    statusMessage = if (enabled) {
                        "Invisible mode enabled. Bluetooth advertising stopped."
                    } else {
                        "Invisible mode disabled."
                    }
                )
            }
        }
    }

    fun setNotificationPreviewMode(mode: Int) {
        val clamped = mode.coerceIn(0, 2)
        updatePrefs {
            it.copy(
                notificationPreviewMode = clamped.toUByte(),
                hideNotificationPreviews = clamped == 0
            )
        }
    }

    fun setHideNotificationPreviews(hidden: Boolean) {
        setNotificationPreviewMode(if (hidden) 0 else 2)
    }

    fun setNotificationsEnabled(enabled: Boolean) {
        updatePrefs { it.copy(notificationsEnabled = enabled) }
    }

    fun setDefaultDisappearingSecs(secs: Long) {
        updatePrefs { it.copy(defaultDisappearingSecs = secs.coerceAtLeast(0L).toULong()) }
    }

    // ---- Dual Transport Management (Internet + Nearby Bluetooth) ----

    fun setTransportMode(mode: Int) {
        val clamped = if (mode == MODE_NEARBY) MODE_NEARBY else MODE_INTERNET
        scope.launch {
            runCatching {
                val actions = synchronized(engineLock) {
                    engine.setTransportMode(clamped.toUByte(), nowSecs())
                }
                dispatchActions(actions)
            }.onFailure { err ->
                _state.update { it.copy(errorMessage = friendlyError(err, "Could not switch communication mode.")) }
            }.onSuccess {
                refreshAll()
                syncInternetRelayConnection()
                _state.update {
                    it.copy(
                        statusMessage = if (clamped == MODE_INTERNET) {
                            "Switched to Internet mode. Identity and chat history preserved."
                        } else {
                            "Switched to Nearby Bluetooth mode. Start discovery when ready."
                        }
                    )
                }
            }
        }
    }

    fun setAutoFallbackNearby(enabled: Boolean) {
        scope.launch {
            runCatching {
                synchronized(engineLock) {
                    engine.setAutoFallbackNearby(enabled)
                }
            }.onSuccess {
                refreshAll()
                _state.update {
                    it.copy(
                        statusMessage = if (enabled) {
                            "Automatic Nearby fallback enabled (uses Bluetooth only when discovery is active)."
                        } else {
                            "Automatic Nearby fallback disabled."
                        }
                    )
                }
            }.onFailure { err ->
                _state.update { it.copy(errorMessage = friendlyError(err, "Could not update fallback setting.")) }
            }
        }
    }

    fun setRelayUrl(url: String) {
        scope.launch {
            runCatching {
                synchronized(engineLock) {
                    engine.setRelayUrl(url)
                }
            }.onFailure {
                _state.update {
                    it.copy(errorMessage = "Enter a valid WebSocket relay URL starting with wss:// or ws:// (or leave blank to disable).")
                }
            }.onSuccess { clean ->
                refreshAll()
                syncInternetRelayConnection(forceReconnect = true)
                _state.update {
                    it.copy(
                        statusMessage = if (clean.isBlank()) {
                            "Relay server cleared."
                        } else {
                            "Relay server saved. Connecting..."
                        }
                    )
                }
            }
        }
    }

    fun reconnectInternetRelay() {
        scope.launch {
            syncInternetRelayConnection(forceReconnect = true)
        }
    }

    private fun syncInternetRelayConnection(forceReconnect: Boolean = false) {
        val status = synchronized(engineLock) {
            if (!engine.hasIdentity()) null else engine.transportStatus()
        }
        if (status == null) {
            relayClient.configureAndConnect("", enabled = false)
            return
        }
        val url = status.relayUrl.trim()
        val hasNet = networkMonitor.checkCurrentlyAvailable()
        val wantOnline = status.transportMode.toInt() == MODE_INTERNET && url.isNotEmpty() && hasNet
        if (wantOnline && forceReconnect) {
            relayClient.configureAndConnect(url, enabled = true)
            relayClient.reconnectNow()
        } else {
            relayClient.configureAndConnect(url, enabled = wantOnline)
        }
    }

    // ---- Nearby BLE Discovery & Links ----

    fun startNearbyDiscovery() {
        if (_state.value.prefs.invisibleMode) {
            setInvisibleMode(false)
        }
        MeshForegroundService.start(appContext)
    }

    fun stopNearbyDiscovery() {
        MeshForegroundService.stop(appContext)
        stopNearbyDiscoveryInternal()
    }

    internal fun startNearbyDiscoveryInternal() {
        ble.start()
        refreshBluetoothStatus()
    }

    internal fun stopNearbyDiscoveryInternal() {
        ble.stop()
        refreshBluetoothStatus()
    }

    fun setDiscoverable(enabled: Boolean) {
        scope.launch {
            synchronized(engineLock) {
                engine.setDiscoverable(enabled)
            }
            _state.update { it.copy(discoverable = enabled) }
        }
    }

    fun connectToDiscoveredDevice(address: String) {
        ble.connectToDevice(address)
    }

    fun disconnectPeer(linkId: Long) {
        ble.disconnectLink(linkId)
    }

    fun blockPeer(linkId: Long) {
        scope.launch {
            runCatching {
                val actions = synchronized(engineLock) {
                    engine.blockPeer(linkId.toULong(), nowSecs())
                }
                dispatchActions(actions)
            }.onSuccess {
                refreshAll()
                _state.update { it.copy(statusMessage = "Peer blocked and disconnected.") }
            }.onFailure { err ->
                _state.update { it.copy(errorMessage = friendlyError(err, "Could not block peer.")) }
            }
        }
    }

    fun startChatWithPeer(linkId: Long, onOpened: (String) -> Unit) {
        scope.launch {
            runCatching {
                synchronized(engineLock) {
                    engine.connectPeerAsContact(linkId.toULong(), nowSecs())
                }
            }.onFailure { err ->
                _state.update {
                    it.copy(errorMessage = friendlyError(err, "Peer has not shared a public profile."))
                }
            }.onSuccess { contact ->
                openConversation(contact.idHex)
                withContext(Dispatchers.Main) { onOpened(contact.idHex) }
            }
        }
    }

    // ---- Invites & Contacts ----

    fun acceptInvite(code: String, onAdded: (ContactInfo) -> Unit = {}) {
        scope.launch {
            runCatching {
                synchronized(engineLock) {
                    engine.acceptInvite(code, nowSecs())
                }
            }.onFailure { err ->
                _state.update { it.copy(errorMessage = friendlyError(err, "Invalid invitation code.")) }
            }.onSuccess { contact ->
                refreshAll()
                _state.update { it.copy(statusMessage = "Contact added and verified.") }
                withContext(Dispatchers.Main) { onAdded(contact) }
            }
        }
    }

    suspend fun safetyNumber(contactIdHex: String): String? = withContext(Dispatchers.IO) {
        runCatching {
            synchronized(engineLock) { engine.safetyNumber(contactIdHex) }
        }.getOrNull()
    }

    fun setContactNickname(contactIdHex: String, nickname: String) {
        scope.launch {
            runCatching {
                synchronized(engineLock) { engine.setContactNickname(contactIdHex, nickname) }
            }.onSuccess {
                refreshAll()
                _state.update { it.copy(statusMessage = "Contact nickname updated.") }
            }.onFailure { err ->
                _state.update { it.copy(errorMessage = friendlyError(err, "Could not rename contact.")) }
            }
        }
    }

    fun setContactVerified(contactIdHex: String, verified: Boolean) {
        scope.launch {
            runCatching {
                synchronized(engineLock) { engine.setContactVerified(contactIdHex, verified) }
            }.onSuccess {
                refreshAll()
                _state.update {
                    it.copy(statusMessage = if (verified) "Contact marked verified." else "Verification cleared.")
                }
            }
        }
    }

    fun setContactBlocked(contactIdHex: String, blocked: Boolean) {
        scope.launch {
            runCatching {
                synchronized(engineLock) { engine.setContactBlocked(contactIdHex, blocked) }
            }.onSuccess {
                refreshAll()
                _state.update {
                    it.copy(statusMessage = if (blocked) "Contact blocked." else "Contact unblocked.")
                }
            }
        }
    }

    fun setContactPinned(contactIdHex: String, pinned: Boolean) {
        scope.launch {
            runCatching {
                synchronized(engineLock) { engine.setContactPinned(contactIdHex, pinned) }
            }.onSuccess {
                refreshAll()
            }
        }
    }

    fun setContactArchived(contactIdHex: String, archived: Boolean) {
        scope.launch {
            runCatching {
                synchronized(engineLock) { engine.setContactArchived(contactIdHex, archived) }
            }.onSuccess {
                refreshAll()
                _state.update {
                    it.copy(statusMessage = if (archived) "Conversation archived." else "Conversation moved to Chats.")
                }
            }
        }
    }

    fun setContactMuted(contactIdHex: String, muted: Boolean) {
        scope.launch {
            runCatching {
                synchronized(engineLock) { engine.setContactMuted(contactIdHex, muted) }
            }.onSuccess {
                refreshAll()
                _state.update {
                    it.copy(statusMessage = if (muted) "Notifications muted." else "Notifications unmuted.")
                }
            }
        }
    }

    fun setContactDisappearing(contactIdHex: String, secs: Long) {
        scope.launch {
            runCatching {
                synchronized(engineLock) {
                    engine.setContactDisappearing(contactIdHex, secs.coerceAtLeast(0L).toULong())
                    engine.pruneDisappearing(nowSecs())
                }
            }.onSuccess {
                refreshAll()
            }
        }
    }

    fun clearConversation(contactIdHex: String) {
        scope.launch {
            runCatching {
                synchronized(engineLock) { engine.clearConversation(contactIdHex) }
            }.onSuccess {
                refreshAll()
                _state.update { it.copy(statusMessage = "Conversation history cleared.") }
            }
        }
    }

    fun deleteContact(contactIdHex: String) {
        scope.launch {
            runCatching {
                synchronized(engineLock) { engine.deleteContact(contactIdHex) }
            }.onSuccess {
                if (_state.value.activeChatContactId == contactIdHex) {
                    _state.update {
                        it.copy(
                            activeChatContactId = null,
                            highlightMessageId = null,
                            activeChatMessages = emptyList()
                        )
                    }
                }
                refreshAll()
            }
        }
    }

    // ---- Messaging, Edits, Deletes, Reactions, Pins, Voice & Files ----

    fun openConversation(contactIdHex: String, highlightMessageId: String? = null) {
        _state.update {
            it.copy(
                activeChatContactId = contactIdHex,
                highlightMessageId = highlightMessageId,
                loadingMessages = true,
                activeChatMessages = emptyList()
            )
        }
        scope.launch {
            runCatching {
                synchronized(engineLock) {
                    engine.pruneDisappearing(nowSecs())
                    engine.markConversationRead(contactIdHex)
                }
            }
            refreshAll()
            _state.update { it.copy(loadingMessages = false) }
        }
    }

    fun closeConversation() {
        _state.update {
            it.copy(
                activeChatContactId = null,
                highlightMessageId = null,
                loadingMessages = false,
                activeChatMessages = emptyList()
            )
        }
    }

    fun sendMessage(contactIdHex: String, text: String) {
        scope.launch {
            val result = runCatching {
                synchronized(engineLock) {
                    engine.sendMessage(contactIdHex, text, nowSecs())
                }
            }
            result.onFailure { err ->
                _state.update { it.copy(errorMessage = friendlyError(err, "Unable to send message.")) }
            }.onSuccess { sendRes ->
                dispatchActions(sendRes.actions)
                refreshAll()
            }
        }
    }

    fun sendReply(contactIdHex: String, text: String, replyToIdHex: String, replyQuote: String) {
        scope.launch {
            val result = runCatching {
                synchronized(engineLock) {
                    engine.sendReply(contactIdHex, text, replyToIdHex, replyQuote, nowSecs())
                }
            }
            result.onFailure { err ->
                _state.update { it.copy(errorMessage = friendlyError(err, "Unable to send reply.")) }
            }.onSuccess { sendRes ->
                dispatchActions(sendRes.actions)
                refreshAll()
            }
        }
    }

    fun editMessage(contactIdHex: String, messageIdHex: String, newText: String) {
        scope.launch {
            val result = runCatching {
                synchronized(engineLock) {
                    engine.editMessage(contactIdHex, messageIdHex, newText, nowSecs())
                }
            }
            result.onFailure { err ->
                _state.update { it.copy(errorMessage = friendlyError(err, "Unable to edit message.")) }
            }.onSuccess { res ->
                dispatchActions(res.actions)
                refreshAll()
            }
        }
    }

    fun deleteMessageLocal(messageIdHex: String) {
        scope.launch {
            runCatching {
                synchronized(engineLock) { engine.deleteMessageLocal(messageIdHex) }
            }.onSuccess {
                refreshAll()
            }.onFailure { err ->
                _state.update { it.copy(errorMessage = friendlyError(err, "Could not delete message.")) }
            }
        }
    }

    fun deleteMessageForEveryone(contactIdHex: String, messageIdHex: String) {
        scope.launch {
            runCatching {
                synchronized(engineLock) {
                    engine.deleteMessageForEveryone(contactIdHex, messageIdHex, nowSecs())
                }
            }.onSuccess { actions ->
                dispatchActions(actions)
                refreshAll()
            }.onFailure { err ->
                _state.update { it.copy(errorMessage = friendlyError(err, "Could not send deletion request.")) }
            }
        }
    }

    fun toggleReaction(contactIdHex: String, messageIdHex: String, emoji: String) {
        scope.launch {
            runCatching {
                synchronized(engineLock) {
                    engine.toggleReaction(contactIdHex, messageIdHex, emoji, nowSecs())
                }
            }.onSuccess { actions ->
                dispatchActions(actions)
                refreshAll()
            }.onFailure { err ->
                _state.update { it.copy(errorMessage = friendlyError(err, "Could not update reaction.")) }
            }
        }
    }

    fun setMessagePinned(messageIdHex: String, pinned: Boolean) {
        scope.launch {
            runCatching {
                synchronized(engineLock) {
                    engine.setMessagePinned(messageIdHex, pinned)
                }
            }.onSuccess {
                refreshAll()
            }.onFailure { err ->
                _state.update { it.copy(errorMessage = friendlyError(err, "Could not update pin.")) }
            }
        }
    }

    fun sendVoiceNote(contactIdHex: String, durationMs: Int, waveform: ByteArray, bytes: ByteArray) {
        scope.launch {
            if (bytes.size > MAX_BLE_FILE_BYTES) {
                _state.update {
                    it.copy(errorMessage = "Voice note exceeds the offline Bluetooth limit (${formatByteSize(MAX_BLE_FILE_BYTES.toLong())}).")
                }
                return@launch
            }
            val result = runCatching {
                synchronized(engineLock) {
                    engine.sendVoiceNote(
                        contactIdHex = contactIdHex,
                        durationMs = durationMs.coerceAtLeast(300).toUInt(),
                        mime = "audio/mp4",
                        waveform = waveform,
                        data = bytes,
                        nowSecs = nowSecs()
                    )
                }
            }
            result.onFailure { err ->
                _state.update { it.copy(errorMessage = friendlyError(err, "Could not send voice note.")) }
            }.onSuccess { res ->
                dispatchActions(res.actions)
                refreshAll()
            }
        }
    }

    fun sendFileFromUri(contactIdHex: String, uri: Uri) {
        scope.launch {
            val result = runCatching {
                val resolver = appContext.contentResolver
                val mime = resolver.getType(uri) ?: "application/octet-stream"
                var displayName = "attachment"
                resolver.query(uri, arrayOf(OpenableColumns.DISPLAY_NAME), null, null, null)?.use { c ->
                    if (c.moveToFirst()) {
                        val idx = c.getColumnIndex(OpenableColumns.DISPLAY_NAME)
                        if (idx >= 0) {
                            displayName = c.getString(idx) ?: displayName
                        }
                    }
                }
                val bytes = resolver.openInputStream(uri)?.use { stream ->
                    val buf = stream.readBytes()
                    if (buf.size > MAX_BLE_FILE_BYTES) {
                        error("File is ${formatByteSize(buf.size.toLong())}. Offline Bluetooth transfers are limited to ${formatByteSize(MAX_BLE_FILE_BYTES.toLong())} to stay reliable over BLE.")
                    }
                    buf
                } ?: error("Could not read selected file.")

                val kind = when {
                    mime.startsWith("image/") -> MediaType.IMAGE
                    mime.startsWith("audio/") -> MediaType.VOICE
                    else -> MediaType.FILE
                }
                synchronized(engineLock) {
                    engine.sendFile(
                        contactIdHex = contactIdHex,
                        mediaType = kind,
                        fileName = displayName,
                        mime = mime,
                        data = bytes,
                        nowSecs = nowSecs()
                    )
                }
            }
            result.onFailure { err ->
                _state.update { it.copy(errorMessage = err.message ?: "Could not send file.") }
            }.onSuccess { res ->
                dispatchActions(res.actions)
                refreshAll()
            }
        }
    }

    suspend fun readAttachment(transferIdHex: String): ByteArray? = withContext(Dispatchers.IO) {
        runCatching {
            synchronized(engineLock) { engine.readAttachment(transferIdHex) }
        }.getOrNull()
    }

    fun saveAttachmentToUri(transferIdHex: String, destUri: Uri) {
        scope.launch {
            val res = runCatching {
                val bytes = synchronized(engineLock) { engine.readAttachment(transferIdHex) }
                appContext.contentResolver.openOutputStream(destUri)?.use { out ->
                    out.write(bytes)
                    out.flush()
                } ?: error("Could not open destination file.")
            }
            res.onSuccess {
                _state.update { it.copy(statusMessage = "Decrypted file saved to device.") }
            }.onFailure { err ->
                _state.update { it.copy(errorMessage = friendlyError(err, "Could not save file.")) }
            }
        }
    }

    fun clearAttachmentCache() {
        scope.launch {
            runCatching {
                synchronized(engineLock) { engine.clearAttachmentCache() }
            }.onSuccess { freed ->
                refreshAll()
                _state.update {
                    it.copy(statusMessage = "Cleared attachment cache (${formatByteSize(freed.toLong())}).")
                }
            }
        }
    }

    // ---- Local Search ----

    suspend fun searchMessages(query: String): List<SearchHit> = withContext(Dispatchers.IO) {
        if (query.isBlank()) return@withContext emptyList()
        runCatching {
            synchronized(engineLock) { engine.searchMessages(query, 40u) }
        }.getOrDefault(emptyList())
    }

    fun addRecentSearch(query: String) {
        if (query.isBlank()) return
        scope.launch {
            runCatching {
                synchronized(engineLock) { engine.addRecentSearch(query) }
            }
            val updated = synchronized(engineLock) {
                runCatching { engine.recentSearches() }.getOrDefault(emptyList())
            }
            _state.update { it.copy(recentSearches = updated) }
        }
    }

    fun clearRecentSearches() {
        scope.launch {
            runCatching {
                synchronized(engineLock) { engine.clearRecentSearches() }
            }
            _state.update { it.copy(recentSearches = emptyList()) }
        }
    }

    // ---- Backup, Restore & Secure Deletion ----

    fun exportBackupToUri(uri: Uri, passphrase: String) {
        scope.launch {
            _state.update { it.copy(busy = true, errorMessage = null, statusMessage = null) }
            val result = runCatching {
                val now = nowSecs()
                val blob = synchronized(engineLock) {
                    engine.exportBackup(passphrase, now)
                }
                appContext.contentResolver.openOutputStream(uri)?.use { out ->
                    out.write(blob)
                    out.flush()
                } ?: error("Could not open backup destination.")
                synchronized(engineLock) {
                    engine.recordBackupExported(now, blob.size.toULong())
                }
                blob.size
            }
            result.onFailure { err ->
                _state.update { it.copy(busy = false, errorMessage = friendlyError(err, "Backup export failed.")) }
            }.onSuccess { bytes ->
                refreshAll()
                _state.update {
                    it.copy(
                        busy = false,
                        statusMessage = "Encrypted backup saved (${formatByteSize(bytes.toLong())}). Keep both file and passphrase safe."
                    )
                }
            }
        }
    }

    fun restoreBackupFromUri(uri: Uri, passphrase: String) {
        scope.launch {
            _state.update { it.copy(busy = true, errorMessage = null, statusMessage = null) }
            val result = runCatching {
                val blob = appContext.contentResolver.openInputStream(uri)?.use { it.readBytes() }
                    ?: error("Could not read backup file.")
                synchronized(engineLock) {
                    engine.restoreBackup(blob, passphrase)
                }
            }
            result.onFailure { err ->
                _state.update { it.copy(busy = false, errorMessage = friendlyError(err, "Restore failed.")) }
            }.onSuccess {
                refreshAll()
                syncInternetRelayConnection(forceReconnect = true)
                _state.update {
                    it.copy(busy = false, statusMessage = "Identity, theme, and conversations restored.")
                }
            }
        }
    }

    fun secureWipeAllData() {
        scope.launch {
            _state.update { it.copy(busy = true, errorMessage = null, statusMessage = null) }
            stopNearbyDiscovery()
            relayClient.disconnectNow(notifyListener = false)
            runCatching {
                synchronized(engineLock) {
                    runCatching { engine.wipeAllData() }
                    runCatching { engine.close() }
                    KeyStoreVault.destroyAllKeyMaterial(appContext)
                    engine = openEngine()
                }
            }.onFailure { err ->
                _state.update { it.copy(busy = false, errorMessage = friendlyError(err, "Wipe failed.")) }
            }.onSuccess {
                _state.update {
                    MisoUiState(
                        initialized = true,
                        hasIdentity = false,
                        bluetoothEnabled = ble.isBluetoothEnabled(),
                        statusMessage = "All local keys, contacts, and messages were permanently deleted."
                    )
                }
            }
        }
    }

    // ---- Periodic Maintenance ----

    fun tick() {
        scope.launch {
            val actions = synchronized(engineLock) {
                engine.tick(nowSecs())
            }
            dispatchActions(actions)
            ble.refreshAdvertisementIfNeeded()
        }
    }

    // ---- InternetRelayClient.Listener ----

    override fun onRelayConnecting() {
        val actions = synchronized(engineLock) { engine.onInternetConnecting() }
        dispatchActions(actions)
    }

    override fun onRelaySocketOpen() {
        val actions = synchronized(engineLock) { engine.onInternetSocketOpen() }
        dispatchActions(actions)
    }

    override fun onRelayBinaryFrame(bytes: ByteArray) {
        val actions = synchronized(engineLock) {
            engine.onInternetBinaryFrame(bytes, nowSecs())
        }
        dispatchActions(actions)
    }

    override fun onRelayDisconnected(error: String?) {
        val actions = synchronized(engineLock) {
            engine.onInternetDisconnected(error)
        }
        dispatchActions(actions)
    }

    // ---- BleTransport.Listener ----

    override fun localDiscoveryId(): ByteArray = synchronized(engineLock) {
        engine.discoveryId()
    }

    override fun onLinkConnected(linkId: Long, initiator: Boolean, mtuPayload: Int) {
        val actions = synchronized(engineLock) {
            engine.onLinkConnected(linkId.toULong(), initiator, mtuPayload.toUInt(), nowSecs())
        }
        dispatchActions(actions)
    }

    override fun onLinkMtuChanged(linkId: Long, mtuPayload: Int) {
        synchronized(engineLock) {
            engine.onLinkMtuChanged(linkId.toULong(), mtuPayload.toUInt())
        }
    }

    override fun onLinkDisconnected(linkId: Long) {
        val actions = synchronized(engineLock) {
            engine.onLinkDisconnected(linkId.toULong())
        }
        dispatchActions(actions)
    }

    override fun onLinkBytes(linkId: Long, data: ByteArray) {
        val actions = synchronized(engineLock) {
            engine.onLinkBytes(linkId.toULong(), data, nowSecs())
        }
        dispatchActions(actions)
    }

    override fun onTransportStateChanged() {
        scope.launch { refreshAll() }
    }

    private fun dispatchActions(actions: List<EngineAction>) {
        var needsRefresh = false
        for (action in actions) {
            when (action) {
                is EngineAction.SendChunks -> ble.sendChunks(action.linkId.toLong(), action.chunks)
                is EngineAction.Disconnect -> ble.disconnectLink(action.linkId.toLong())
                is EngineAction.InternetSendFrame -> relayClient.sendBinary(action.frame)
                EngineAction.InternetClose -> relayClient.disconnectNow(notifyListener = false)
                is EngineAction.MessageReceived -> {
                    if (_state.value.activeChatContactId == action.contactIdHex) {
                        runCatching {
                            synchronized(engineLock) {
                                engine.markConversationRead(action.contactIdHex)
                            }
                        }
                    } else {
                        maybePostIncomingNotification(action.contactIdHex)
                    }
                    needsRefresh = true
                }
                is EngineAction.MessagesDelivered,
                EngineAction.PeersChanged,
                EngineAction.ConversationsChanged,
                EngineAction.TransportStateChanged -> needsRefresh = true
            }
        }
        if (needsRefresh) {
            scope.launch { refreshAll() }
        }
    }

    private fun maybePostIncomingNotification(contactIdHex: String) {
        val prefs = _state.value.prefs
        if (!prefs.notificationsEnabled) return
        if (Build.VERSION.SDK_INT >= Build.VERSION_CODES.TIRAMISU &&
            ContextCompat.checkSelfPermission(appContext, Manifest.permission.POST_NOTIFICATIONS) !=
            PackageManager.PERMISSION_GRANTED
        ) {
            return
        }
        val contact = synchronized(engineLock) {
            runCatching { engine.contacts().firstOrNull { it.idHex == contactIdHex } }.getOrNull()
        } ?: return
        if (contact.muted || contact.blocked) return

        val mgr = appContext.getSystemService(Context.NOTIFICATION_SERVICE) as NotificationManager
        if (mgr.getNotificationChannel(MSG_CHANNEL_ID) == null) {
            val channel = NotificationChannel(
                MSG_CHANNEL_ID,
                "Encrypted Messages",
                NotificationManager.IMPORTANCE_DEFAULT
            ).apply {
                description = "Local notifications for incoming MISO messages."
            }
            mgr.createNotificationChannel(channel)
        }

        val senderLabel = contact.nickname.ifBlank { "MISO ${contact.idHex.take(8)}" }
        val (title, body) = when (prefs.notificationPreviewMode.toInt()) {
            2 -> senderLabel to contact.lastMessagePreview.ifBlank { "New encrypted message" }
            1 -> senderLabel to "New encrypted message"
            else -> "MISO" to "New encrypted message"
        }

        val openIntent = PendingIntent.getActivity(
            appContext,
            contactIdHex.hashCode(),
            Intent(appContext, MainActivity::class.java).apply {
                flags = Intent.FLAG_ACTIVITY_SINGLE_TOP or Intent.FLAG_ACTIVITY_CLEAR_TOP
                putExtra(EXTRA_OPEN_CONTACT_ID, contactIdHex)
            },
            PendingIntent.FLAG_IMMUTABLE or PendingIntent.FLAG_UPDATE_CURRENT
        )

        val notification = NotificationCompat.Builder(appContext, MSG_CHANNEL_ID)
            .setSmallIcon(android.R.drawable.stat_notify_chat)
            .setContentTitle(title)
            .setContentText(body)
            .setGroup("miso_encrypted_group")
            .setAutoCancel(true)
            .setContentIntent(openIntent)
            .build()

        mgr.notify(2000 + (contactIdHex.hashCode() and 0x0FFF), notification)
    }

    private fun friendlyError(err: Throwable, fallback: String): String {
        val raw = err.message.orEmpty()
        return when {
            raw.contains("WeakPassphrase", ignoreCase = true) || raw.contains("at least 10", ignoreCase = true) ->
                "Use a passphrase of at least 10 characters."
            raw.contains("AuthenticationFailed", ignoreCase = true) || raw.contains("wrong passphrase", ignoreCase = true) ->
                "Incorrect passphrase or damaged backup file."
            raw.contains("InvalidInput", ignoreCase = true) ->
                "That invitation code could not be verified."
            raw.contains("ContactBlocked", ignoreCase = true) ->
                "Unblock this contact before sending messages."
            raw.contains("InvalidMessage", ignoreCase = true) ->
                "Message is empty or exceeds the maximum length."
            else -> fallback
        }
    }

    private fun refreshAll() {
        val now = nowSecs()
        val snapshot = synchronized(engineLock) {
            val hasId = engine.hasIdentity()
            val id = if (hasId) runCatching { engine.localIdentity() }.getOrNull() else null
            val contacts = if (hasId) runCatching { engine.contacts() }.getOrDefault(emptyList()) else emptyList()
            val activeId = _state.value.activeChatContactId
            val msgs = if (hasId && activeId != null) {
                runCatching { engine.messages(activeId, 200u) }.getOrDefault(emptyList())
            } else {
                emptyList()
            }
            val peers = engine.connectedPeers()
            val discoverable = engine.isDiscoverable()
            val prefs = runCatching { engine.appPreferences() }.getOrDefault(_state.value.prefs)
            val recent = if (hasId) runCatching { engine.recentSearches() }.getOrDefault(emptyList()) else emptyList()
            val sec = runCatching { engine.securityStatus(now) }.getOrNull()
            val tStatus = engine.transportStatus()
            RefreshSnapshot(hasId, id, discoverable, contacts, msgs, peers, prefs, recent, sec, tStatus)
        }

        _state.update { prev ->
            prev.copy(
                initialized = true,
                hasIdentity = snapshot.hasId,
                identity = snapshot.identity,
                discoverable = snapshot.discoverable,
                contacts = snapshot.contacts,
                activeChatMessages = snapshot.messages,
                connectedPeers = snapshot.peers,
                prefs = snapshot.prefs,
                recentSearches = snapshot.recentSearches,
                securityStatus = snapshot.securityStatus,
                transportStatus = snapshot.transportStatus,
                internetAvailable = networkMonitor.checkCurrentlyAvailable(),
                discoveredDevices = ble.snapshotDiscovered(),
                bluetoothEnabled = ble.isBluetoothEnabled(),
                discoveryActive = ble.isRunning,
                isAdvertising = ble.isAdvertising,
                isScanning = ble.isScanning,
                transportNotice = ble.lastError
            )
        }
    }

    private data class RefreshSnapshot(
        val hasId: Boolean,
        val identity: LocalIdentityInfo?,
        val discoverable: Boolean,
        val contacts: List<ContactInfo>,
        val messages: List<MessageInfo>,
        val peers: List<PeerInfo>,
        val prefs: AppPreferences,
        val recentSearches: List<String>,
        val securityStatus: SecurityStatus?,
        val transportStatus: TransportStatusInfo
    )
}
