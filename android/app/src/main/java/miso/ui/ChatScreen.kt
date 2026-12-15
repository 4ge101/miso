package miso.ui

import android.graphics.BitmapFactory
import androidx.activity.compose.BackHandler
import androidx.compose.animation.AnimatedVisibility
import androidx.compose.animation.animateColorAsState
import androidx.compose.animation.core.Animatable
import androidx.compose.animation.core.Spring
import androidx.compose.animation.core.spring
import androidx.compose.animation.core.tween
import androidx.compose.animation.expandVertically
import androidx.compose.animation.fadeIn
import androidx.compose.animation.fadeOut
import androidx.compose.animation.shrinkVertically
import androidx.compose.foundation.BorderStroke
import androidx.compose.foundation.Canvas
import androidx.compose.foundation.ExperimentalFoundationApi
import androidx.compose.foundation.Image
import androidx.compose.foundation.background
import androidx.compose.foundation.border
import androidx.compose.foundation.clickable
import androidx.compose.foundation.combinedClickable
import androidx.compose.foundation.gestures.detectHorizontalDragGestures
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.ExperimentalLayoutApi
import androidx.compose.foundation.layout.FlowRow
import androidx.compose.foundation.layout.PaddingValues
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.Spacer
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.height
import androidx.compose.foundation.layout.heightIn
import androidx.compose.foundation.layout.imePadding
import androidx.compose.foundation.layout.navigationBarsPadding
import androidx.compose.foundation.layout.offset
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.size
import androidx.compose.foundation.layout.width
import androidx.compose.foundation.layout.widthIn
import androidx.compose.foundation.lazy.LazyColumn
import androidx.compose.foundation.lazy.items
import androidx.compose.foundation.lazy.rememberLazyListState
import androidx.compose.foundation.shape.CircleShape
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.foundation.text.BasicTextField
import androidx.compose.material.icons.Icons
import androidx.compose.material.icons.automirrored.outlined.ArrowBack
import androidx.compose.material.icons.automirrored.outlined.Forward
import androidx.compose.material.icons.automirrored.outlined.Reply
import androidx.compose.material.icons.automirrored.rounded.Send
import androidx.compose.material.icons.outlined.AttachFile
import androidx.compose.material.icons.outlined.Block
import androidx.compose.material.icons.outlined.Check
import androidx.compose.material.icons.outlined.Close
import androidx.compose.material.icons.outlined.ContentCopy
import androidx.compose.material.icons.outlined.DeleteOutline
import androidx.compose.material.icons.outlined.DeleteSweep
import androidx.compose.material.icons.outlined.Description
import androidx.compose.material.icons.outlined.Done
import androidx.compose.material.icons.outlined.DoneAll
import androidx.compose.material.icons.outlined.Download
import androidx.compose.material.icons.outlined.Edit
import androidx.compose.material.icons.outlined.ErrorOutline
import androidx.compose.material.icons.outlined.LinkOff
import androidx.compose.material.icons.outlined.Lock
import androidx.compose.material.icons.outlined.Mic
import androidx.compose.material.icons.outlined.MoreVert
import androidx.compose.material.icons.outlined.NotificationsNone
import androidx.compose.material.icons.outlined.NotificationsOff
import androidx.compose.material.icons.outlined.Pause
import androidx.compose.material.icons.outlined.Person
import androidx.compose.material.icons.outlined.PlayArrow
import androidx.compose.material.icons.outlined.PushPin
import androidx.compose.material.icons.outlined.Schedule
import androidx.compose.material.icons.outlined.Stop
import androidx.compose.material.icons.outlined.Timer
import androidx.compose.material.icons.outlined.VerifiedUser
import androidx.compose.material3.AlertDialog
import androidx.compose.material3.Button
import androidx.compose.material3.ButtonDefaults
import androidx.compose.material3.DropdownMenu
import androidx.compose.material3.DropdownMenuItem
import androidx.compose.material3.ExperimentalMaterial3Api
import androidx.compose.material3.Icon
import androidx.compose.material3.IconButton
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.ModalBottomSheet
import androidx.compose.material3.OutlinedTextField
import androidx.compose.material3.OutlinedTextFieldDefaults
import androidx.compose.material3.Scaffold
import androidx.compose.material3.Surface
import androidx.compose.material3.Text
import androidx.compose.material3.TextButton
import androidx.compose.material3.TopAppBar
import androidx.compose.material3.TopAppBarDefaults
import androidx.compose.material3.rememberModalBottomSheetState
import androidx.compose.runtime.Composable
import androidx.compose.runtime.DisposableEffect
import androidx.compose.runtime.LaunchedEffect
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableFloatStateOf
import androidx.compose.runtime.mutableIntStateOf
import androidx.compose.runtime.mutableStateListOf
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.rememberCoroutineScope
import androidx.compose.runtime.setValue
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.alpha
import androidx.compose.ui.draw.clip
import androidx.compose.ui.geometry.CornerRadius
import androidx.compose.ui.geometry.Offset
import androidx.compose.ui.geometry.Size
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.graphics.SolidColor
import androidx.compose.ui.graphics.asImageBitmap
import androidx.compose.ui.hapticfeedback.HapticFeedbackType
import androidx.compose.ui.input.pointer.pointerInput
import androidx.compose.ui.layout.ContentScale
import androidx.compose.ui.platform.LocalClipboardManager
import androidx.compose.ui.platform.LocalContext
import androidx.compose.ui.platform.LocalHapticFeedback
import androidx.compose.ui.text.AnnotatedString
import androidx.compose.ui.text.font.FontStyle
import androidx.compose.ui.text.style.TextAlign
import androidx.compose.ui.text.style.TextOverflow
import androidx.compose.ui.unit.IntOffset
import androidx.compose.ui.unit.dp
import androidx.compose.ui.unit.sp
import kotlin.math.roundToInt
import kotlinx.coroutines.delay
import kotlinx.coroutines.launch
import miso.MisoController
import miso.core.ContactInfo
import miso.core.MediaInfo
import miso.core.MediaType
import miso.core.MessageInfo
import miso.core.MessageStatus
import miso.media.VoiceNoteManager

private val QuickReactions = listOf("👍", "❤️", "😂", "😮", "😢", "🙏")

@OptIn(ExperimentalMaterial3Api::class)
@Composable
fun ChatScreen(
    contact: ContactInfo,
    allContacts: List<ContactInfo>,
    myInviteCode: String,
    messages: List<MessageInfo>,
    loadingMessages: Boolean,
    highlightMessageId: String?,
    activeLinkId: Long?,
    transportMode: Int,
    internetRelayConnected: Boolean,
    internetAvailable: Boolean,
    hasRecordAudioPermission: Boolean,
    onRequestRecordAudioPermission: () -> Unit,
    onRequestPickFile: () -> Unit,
    onRequestSaveAttachment: (transferIdHex: String, fileName: String, mime: String) -> Unit,
    onReadAttachment: suspend (String) -> ByteArray?,
    onClearHighlight: () -> Unit,
    onBack: () -> Unit,
    onSendMessage: (String) -> Unit,
    onSendReply: (text: String, replyToIdHex: String, replyQuote: String) -> Unit,
    onEditMessage: (messageIdHex: String, newText: String) -> Unit,
    onDeleteMessageLocal: (String) -> Unit,
    onDeleteMessageForEveryone: (String) -> Unit,
    onToggleReaction: (messageIdHex: String, emoji: String) -> Unit,
    onSetMessagePinned: (messageIdHex: String, pinned: Boolean) -> Unit,
    onSendVoiceNote: (durationMs: Int, waveform: ByteArray, bytes: ByteArray) -> Unit,
    onForwardMessage: (targetContactIdHex: String, text: String) -> Unit,
    onLoadSafetyNumber: suspend () -> String?,
    onSetContactNickname: (String) -> Unit,
    onSetVerified: (Boolean) -> Unit,
    onSetMuted: (Boolean) -> Unit,
    onSetDisappearing: (Long) -> Unit,
    onSetBlocked: (Boolean) -> Unit,
    onClearHistory: () -> Unit,
    onDisconnectLink: (Long) -> Unit,
    onDeleteContact: () -> Unit
) {
    val colors = MaterialTheme.miso
    val context = LocalContext.current
    val scope = rememberCoroutineScope()
    val haptic = LocalHapticFeedback.current
    val hapticsOn = LocalHapticsEnabled.current
    val listState = rememberLazyListState()
    val clipboard = LocalClipboardManager.current

    val voiceManager = remember(context) { VoiceNoteManager(context) }
    DisposableEffect(voiceManager) {
        onDispose {
            voiceManager.cancelRecording()
            voiceManager.stopPlayback()
        }
    }

    var draft by remember { mutableStateOf("") }
    var replyingTo by remember { mutableStateOf<MessageInfo?>(null) }
    var editingMessage by remember { mutableStateOf<MessageInfo?>(null) }
    var menuExpanded by remember { mutableStateOf(false) }
    var profileSheetOpen by remember { mutableStateOf(false) }
    var editContactNickDialog by remember { mutableStateOf(false) }
    var disappearingSheetOpen by remember { mutableStateOf(false) }
    var safetyDialogDigits by remember { mutableStateOf<String?>(null) }
    var selectedMessage by remember { mutableStateOf<MessageInfo?>(null) }
    var forwardMessage by remember { mutableStateOf<MessageInfo?>(null) }
    var confirmDeleteMessage by remember { mutableStateOf<MessageInfo?>(null) }
    var confirmClearHistory by remember { mutableStateOf(false) }
    var confirmBlock by remember { mutableStateOf(false) }
    var confirmDeleteConversation by remember { mutableStateOf(false) }
    var pinnedIndex by remember { mutableIntStateOf(0) }

    // Voice recording live state
    var isRecording by remember { mutableStateOf(false) }
    var recordingElapsedMs by remember { mutableIntStateOf(0) }
    val liveWaveform = remember { mutableStateListOf<Int>() }

    // Voice playback live state
    var playingTransferId by remember { mutableStateOf<String?>(null) }
    var playbackProgress by remember { mutableFloatStateOf(0f) }
    var playbackSpeed by remember { mutableFloatStateOf(1.0f) }

    LaunchedEffect(isRecording) {
        if (isRecording) {
            liveWaveform.clear()
            while (isRecording) {
                recordingElapsedMs = voiceManager.elapsedMs()
                val amp = voiceManager.sampleAmplitude()
                liveWaveform.add(amp)
                if (liveWaveform.size > 32) liveWaveform.removeAt(0)
                if (recordingElapsedMs >= 44_500) {
                    val rec = voiceManager.finishRecording()
                    isRecording = false
                    if (rec != null) {
                        onSendVoiceNote(rec.durationMs, rec.waveform, rec.bytes)
                    }
                    break
                }
                delay(90)
            }
        }
    }

    LaunchedEffect(playingTransferId) {
        while (playingTransferId != null) {
            if (!voiceManager.isPlaying()) {
                playbackProgress = 0f
                playingTransferId = null
                break
            }
            playbackProgress = voiceManager.playbackProgress()
            delay(80)
        }
    }

    val displayName = contact.nickname.ifBlank { "MISO ${contact.idHex.take(8)}" }
    val pinnedMessages = remember(messages) { messages.filter { it.pinned && !it.deleted } }

    BackHandler(onBack = onBack)

    // Scroll to search hit or newest message
    LaunchedEffect(messages.size, highlightMessageId) {
        if (messages.isEmpty()) return@LaunchedEffect
        val targetId = highlightMessageId
        if (targetId != null) {
            val idx = messages.indexOfFirst { it.idHex == targetId }
            if (idx >= 0) {
                listState.animateScrollToItem(idx)
                delay(1800)
                onClearHighlight()
                return@LaunchedEffect
            }
        }
        listState.animateScrollToItem(messages.size - 1)
    }

    Scaffold(
        modifier = Modifier
            .fillMaxSize()
            .imePadding(),
        containerColor = colors.background,
        topBar = {
            TopAppBar(
                colors = TopAppBarDefaults.topAppBarColors(
                    containerColor = colors.surface,
                    titleContentColor = colors.textPrimary,
                    navigationIconContentColor = colors.textPrimary,
                    actionIconContentColor = colors.textPrimary
                ),
                navigationIcon = {
                    IconButton(onClick = onBack) {
                        Icon(Icons.AutoMirrored.Outlined.ArrowBack, contentDescription = "Back")
                    }
                },
                title = {
                    Row(
                        modifier = Modifier
                            .fillMaxWidth()
                            .clip(RoundedCornerShape(10.dp))
                            .clickable { profileSheetOpen = true }
                            .padding(vertical = 4.dp),
                        verticalAlignment = Alignment.CenterVertically
                    ) {
                        val isReachableNow = contact.onlineInternet || activeLinkId != null || contact.nearbyConnected
                        MisoAvatar(
                            label = displayName,
                            size = 36.dp,
                            showConnectedDot = isReachableNow
                        )
                        Spacer(modifier = Modifier.width(10.dp))
                        Column(modifier = Modifier.weight(1f)) {
                            Row(verticalAlignment = Alignment.CenterVertically) {
                                Text(
                                    text = displayName,
                                    style = MaterialTheme.typography.titleMedium,
                                    color = colors.textPrimary,
                                    maxLines = 1,
                                    overflow = TextOverflow.Ellipsis,
                                    modifier = Modifier.weight(1f, fill = false)
                                )
                                if (contact.verified) {
                                    Spacer(modifier = Modifier.width(5.dp))
                                    Icon(
                                        Icons.Outlined.VerifiedUser,
                                        contentDescription = "Verified",
                                        tint = colors.positive,
                                        modifier = Modifier.size(14.dp)
                                    )
                                }
                                if (contact.disappearingSecs > 0uL) {
                                    Spacer(modifier = Modifier.width(5.dp))
                                    Icon(
                                        Icons.Outlined.Timer,
                                        contentDescription = "Disappearing messages active",
                                        tint = colors.textTertiary,
                                        modifier = Modifier.size(13.dp)
                                    )
                                }
                            }
                            val headerSubtitle = when {
                                contact.onlineInternet && (activeLinkId != null || contact.nearbyConnected) ->
                                    "Online · Internet & Nearby encrypted"
                                contact.onlineInternet ->
                                    "Online via Internet · encrypted"
                                activeLinkId != null || contact.nearbyConnected ->
                                    "Connected nearby · Bluetooth encrypted"
                                transportMode == MisoController.MODE_INTERNET && internetRelayConnected ->
                                    "Offline · queued via encrypted relay"
                                transportMode == MisoController.MODE_INTERNET && !internetAvailable ->
                                    "No internet · messages queued locally"
                                transportMode == MisoController.MODE_INTERNET ->
                                    "Internet mode · relay not connected"
                                else ->
                                    "Nearby mode · offline Bluetooth mesh"
                            }
                            Text(
                                text = headerSubtitle,
                                style = MaterialTheme.typography.bodySmall,
                                color = if (isReachableNow) colors.positive else colors.textSecondary,
                                maxLines = 1,
                                overflow = TextOverflow.Ellipsis
                            )
                        }
                    }
                },
                actions = {
                    Box {
                        IconButton(onClick = { menuExpanded = true }) {
                            Icon(Icons.Outlined.MoreVert, contentDescription = "Conversation options")
                        }
                        DropdownMenu(
                            expanded = menuExpanded,
                            onDismissRequest = { menuExpanded = false },
                            containerColor = colors.surfaceElevated
                        ) {
                            DropdownMenuItem(
                                text = { Text("Contact & identity") },
                                leadingIcon = { Icon(Icons.Outlined.Person, null, modifier = Modifier.size(19.dp)) },
                                onClick = {
                                    menuExpanded = false
                                    profileSheetOpen = true
                                }
                            )
                            DropdownMenuItem(
                                text = { Text("Verify identity") },
                                leadingIcon = { Icon(Icons.Outlined.VerifiedUser, null, modifier = Modifier.size(19.dp)) },
                                onClick = {
                                    menuExpanded = false
                                    scope.launch { safetyDialogDigits = onLoadSafetyNumber() }
                                }
                            )
                            DropdownMenuItem(
                                text = {
                                    Text("Disappearing (${formatDisappearingDuration(contact.disappearingSecs.toLong())})")
                                },
                                leadingIcon = { Icon(Icons.Outlined.Timer, null, modifier = Modifier.size(19.dp)) },
                                onClick = {
                                    menuExpanded = false
                                    disappearingSheetOpen = true
                                }
                            )
                            DropdownMenuItem(
                                text = { Text(if (contact.muted) "Unmute notifications" else "Mute notifications") },
                                leadingIcon = {
                                    Icon(
                                        if (contact.muted) Icons.Outlined.NotificationsNone else Icons.Outlined.NotificationsOff,
                                        null,
                                        modifier = Modifier.size(19.dp)
                                    )
                                },
                                onClick = {
                                    menuExpanded = false
                                    onSetMuted(!contact.muted)
                                }
                            )
                            if (activeLinkId != null) {
                                DropdownMenuItem(
                                    text = { Text("Disconnect Bluetooth") },
                                    leadingIcon = { Icon(Icons.Outlined.LinkOff, null, modifier = Modifier.size(19.dp)) },
                                    onClick = {
                                        menuExpanded = false
                                        onDisconnectLink(activeLinkId)
                                    }
                                )
                            }
                            DropdownMenuItem(
                                text = { Text("Clear history") },
                                leadingIcon = { Icon(Icons.Outlined.DeleteSweep, null, modifier = Modifier.size(19.dp)) },
                                onClick = {
                                    menuExpanded = false
                                    confirmClearHistory = true
                                }
                            )
                            DropdownMenuItem(
                                text = { Text(if (contact.blocked) "Unblock contact" else "Block contact") },
                                leadingIcon = { Icon(Icons.Outlined.Block, null, modifier = Modifier.size(19.dp)) },
                                onClick = {
                                    menuExpanded = false
                                    if (contact.blocked) onSetBlocked(false) else confirmBlock = true
                                }
                            )
                            DropdownMenuItem(
                                text = { Text("Delete conversation", color = colors.destructive) },
                                leadingIcon = {
                                    Icon(
                                        Icons.Outlined.DeleteOutline,
                                        null,
                                        tint = colors.destructive,
                                        modifier = Modifier.size(19.dp)
                                    )
                                },
                                onClick = {
                                    menuExpanded = false
                                    confirmDeleteConversation = true
                                }
                            )
                        }
                    }
                }
            )
        }
    ) { padding ->
        Column(
            modifier = Modifier
                .fillMaxSize()
                .padding(padding)
        ) {
            MisoHairline()

            // Pinned message jump banner
            AnimatedVisibility(visible = pinnedMessages.isNotEmpty()) {
                val pinned = pinnedMessages[pinnedIndex % pinnedMessages.size.coerceAtLeast(1)]
                Surface(
                    color = colors.surface,
                    modifier = Modifier
                        .fillMaxWidth()
                        .clickable {
                            haptic.performIfEnabled(hapticsOn, HapticFeedbackType.TextHandleMove)
                            val targetIdx = messages.indexOfFirst { it.idHex == pinned.idHex }
                            if (targetIdx >= 0) {
                                scope.launch { listState.animateScrollToItem(targetIdx) }
                            }
                            if (pinnedMessages.size > 1) {
                                pinnedIndex = (pinnedIndex + 1) % pinnedMessages.size
                            }
                        }
                ) {
                    Row(
                        modifier = Modifier
                            .fillMaxWidth()
                            .padding(horizontal = 16.dp, vertical = 9.dp),
                        verticalAlignment = Alignment.CenterVertically
                    ) {
                        Box(
                            modifier = Modifier
                                .width(2.5.dp)
                                .height(26.dp)
                                .clip(CircleShape)
                                .background(colors.accent)
                        )
                        Spacer(modifier = Modifier.width(10.dp))
                        Icon(
                            Icons.Outlined.PushPin,
                            contentDescription = null,
                            tint = colors.accent,
                            modifier = Modifier.size(15.dp)
                        )
                        Spacer(modifier = Modifier.width(8.dp))
                        Column(modifier = Modifier.weight(1f)) {
                            Text(
                                text = if (pinnedMessages.size > 1) {
                                    "Pinned message (${(pinnedIndex % pinnedMessages.size) + 1}/${pinnedMessages.size})"
                                } else {
                                    "Pinned message"
                                },
                                style = MaterialTheme.typography.labelMedium,
                                color = colors.accent
                            )
                            Text(
                                text = pinned.text,
                                style = MaterialTheme.typography.bodySmall,
                                color = colors.textSecondary,
                                maxLines = 1,
                                overflow = TextOverflow.Ellipsis
                            )
                        }
                    }
                }
                MisoHairline()
            }

            if (!contact.verified) {
                Surface(
                    color = colors.surfaceSecondary,
                    modifier = Modifier.fillMaxWidth()
                ) {
                    Row(
                        modifier = Modifier
                            .fillMaxWidth()
                            .padding(horizontal = 16.dp, vertical = 6.dp),
                        verticalAlignment = Alignment.CenterVertically,
                        horizontalArrangement = Arrangement.SpaceBetween
                    ) {
                        Row(
                            verticalAlignment = Alignment.CenterVertically,
                            modifier = Modifier.weight(1f)
                        ) {
                            Icon(
                                Icons.Outlined.Lock,
                                contentDescription = null,
                                tint = colors.textSecondary,
                                modifier = Modifier.size(14.dp)
                            )
                            Spacer(modifier = Modifier.width(6.dp))
                            Text(
                                text = "Identity not verified in person yet",
                                style = MaterialTheme.typography.bodySmall,
                                color = colors.textSecondary
                            )
                        }
                        TextButton(onClick = {
                            scope.launch { safetyDialogDigits = onLoadSafetyNumber() }
                        }) {
                            Text("Verify", color = colors.accent)
                        }
                    }
                }
                MisoHairline()
            }

            // Genuine skeleton only while loading from encrypted DB
            if (loadingMessages && messages.isEmpty()) {
                ChatMessagesSkeleton(
                    modifier = Modifier
                        .weight(1f)
                        .fillMaxWidth()
                )
            } else {
                LazyColumn(
                    state = listState,
                    modifier = Modifier
                        .weight(1f)
                        .fillMaxWidth(),
                    contentPadding = PaddingValues(horizontal = 16.dp, vertical = 14.dp),
                    verticalArrangement = Arrangement.spacedBy(8.dp)
                ) {
                    if (messages.isEmpty()) {
                        item(key = "empty_chat") {
                            Column(
                                modifier = Modifier
                                    .fillMaxWidth()
                                    .padding(horizontal = 24.dp, vertical = 40.dp),
                                horizontalAlignment = Alignment.CenterHorizontally,
                                verticalArrangement = Arrangement.spacedBy(8.dp)
                            ) {
                                Icon(
                                    Icons.Outlined.Lock,
                                    contentDescription = null,
                                    tint = colors.textTertiary,
                                    modifier = Modifier.size(22.dp)
                                )
                                Text(
                                    text = "End-to-end encrypted",
                                    style = MaterialTheme.typography.titleSmall,
                                    color = colors.textPrimary
                                )
                                Text(
                                    text = "Messages, voice notes, and files are locked for $displayName only and travel directly or across nearby MISO devices without internet.",
                                    style = MaterialTheme.typography.bodySmall,
                                    color = colors.textSecondary,
                                    textAlign = TextAlign.Center
                                )
                            }
                        }
                    }

                    items(messages, key = { it.idHex }) { msg ->
                        SwipeableMessageItem(
                            canReply = !msg.deleted && !contact.blocked,
                            onSwipeReply = {
                                haptic.performIfEnabled(hapticsOn, HapticFeedbackType.TextHandleMove)
                                editingMessage = null
                                replyingTo = msg
                            }
                        ) {
                            val mediaTransferId = msg.media?.transferIdHex
                            MessageBubble(
                                message = msg,
                                highlighted = highlightMessageId == msg.idHex,
                                isPlayingVoice = mediaTransferId != null && playingTransferId == mediaTransferId,
                                voiceProgress = if (mediaTransferId == playingTransferId) playbackProgress else 0f,
                                playbackSpeed = playbackSpeed,
                                onToggleVoicePlay = { media ->
                                    if (playingTransferId == media.transferIdHex) {
                                        voiceManager.stopPlayback()
                                        playingTransferId = null
                                        playbackProgress = 0f
                                    } else {
                                        scope.launch {
                                            val bytes = onReadAttachment(media.transferIdHex)
                                            if (bytes != null) {
                                                val started = voiceManager.playBytes(bytes, playbackSpeed) {
                                                    playingTransferId = null
                                                    playbackProgress = 0f
                                                }
                                                if (started) {
                                                    playingTransferId = media.transferIdHex
                                                }
                                            }
                                        }
                                    }
                                },
                                onCyclePlaybackSpeed = {
                                    playbackSpeed = when (playbackSpeed) {
                                        1.0f -> 1.5f
                                        1.5f -> 2.0f
                                        else -> 1.0f
                                    }
                                    voiceManager.setPlaybackSpeed(playbackSpeed)
                                },
                                onReadAttachment = onReadAttachment,
                                onSaveAttachment = { media ->
                                    onRequestSaveAttachment(media.transferIdHex, media.fileName, media.mime)
                                },
                                onToggleReaction = { emoji ->
                                    if (!contact.blocked && !msg.deleted) {
                                        haptic.performIfEnabled(hapticsOn, HapticFeedbackType.TextHandleMove)
                                        onToggleReaction(msg.idHex, emoji)
                                    }
                                },
                                onLongClick = {
                                    haptic.performIfEnabled(hapticsOn, HapticFeedbackType.LongPress)
                                    selectedMessage = msg
                                }
                            )
                        }
                    }
                }
            }

            MisoHairline()

            if (contact.blocked) {
                Surface(
                    color = colors.surface,
                    modifier = Modifier
                        .fillMaxWidth()
                        .navigationBarsPadding()
                ) {
                    Row(
                        modifier = Modifier
                            .fillMaxWidth()
                            .padding(horizontal = 20.dp, vertical = 14.dp),
                        verticalAlignment = Alignment.CenterVertically,
                        horizontalArrangement = Arrangement.SpaceBetween
                    ) {
                        Text(
                            text = "You blocked $displayName.",
                            style = MaterialTheme.typography.bodyMedium,
                            color = colors.textSecondary
                        )
                        TextButton(onClick = { onSetBlocked(false) }) {
                            Text("Unblock", color = colors.accent)
                        }
                    }
                }
            } else {
                Surface(
                    color = colors.surface,
                    modifier = Modifier
                        .fillMaxWidth()
                        .navigationBarsPadding()
                ) {
                    Column(modifier = Modifier.fillMaxWidth()) {
                        // Reply or Edit strip
                        AnimatedVisibility(
                            visible = replyingTo != null || editingMessage != null,
                            enter = fadeIn() + expandVertically(),
                            exit = fadeOut() + shrinkVertically()
                        ) {
                            val activeEdit = editingMessage
                            val activeReply = replyingTo
                            if (activeEdit != null || activeReply != null) {
                                Row(
                                    modifier = Modifier
                                        .fillMaxWidth()
                                        .background(colors.surfaceSecondary)
                                        .padding(horizontal = 16.dp, vertical = 8.dp),
                                    verticalAlignment = Alignment.CenterVertically
                                ) {
                                    Box(
                                        modifier = Modifier
                                            .width(2.5.dp)
                                            .height(30.dp)
                                            .clip(CircleShape)
                                            .background(colors.accent)
                                    )
                                    Spacer(modifier = Modifier.width(10.dp))
                                    Column(modifier = Modifier.weight(1f)) {
                                        Text(
                                            text = when {
                                                activeEdit != null -> "Editing message"
                                                activeReply!!.outgoing -> "Replying to yourself"
                                                else -> "Replying to $displayName"
                                            },
                                            style = MaterialTheme.typography.labelMedium,
                                            color = colors.accent
                                        )
                                        Text(
                                            text = activeEdit?.text ?: activeReply?.text.orEmpty(),
                                            style = MaterialTheme.typography.bodySmall,
                                            color = colors.textSecondary,
                                            maxLines = 1,
                                            overflow = TextOverflow.Ellipsis
                                        )
                                    }
                                    IconButton(
                                        onClick = {
                                            replyingTo = null
                                            if (editingMessage != null) {
                                                editingMessage = null
                                                draft = ""
                                            }
                                        },
                                        modifier = Modifier.size(32.dp)
                                    ) {
                                        Icon(
                                            Icons.Outlined.Close,
                                            contentDescription = "Cancel",
                                            tint = colors.textSecondary,
                                            modifier = Modifier.size(18.dp)
                                        )
                                    }
                                }
                            }
                        }

                        if (isRecording) {
                            // Live voice recording bar with waveform
                            Row(
                                modifier = Modifier
                                    .fillMaxWidth()
                                    .padding(horizontal = 12.dp, vertical = 10.dp),
                                verticalAlignment = Alignment.CenterVertically,
                                horizontalArrangement = Arrangement.spacedBy(8.dp)
                            ) {
                                IconButton(
                                    onClick = {
                                        haptic.performIfEnabled(hapticsOn, HapticFeedbackType.TextHandleMove)
                                        voiceManager.cancelRecording()
                                        isRecording = false
                                    }
                                ) {
                                    Icon(
                                        Icons.Outlined.DeleteOutline,
                                        contentDescription = "Cancel recording",
                                        tint = colors.destructive
                                    )
                                }
                                Row(
                                    modifier = Modifier
                                        .weight(1f)
                                        .clip(RoundedCornerShape(22.dp))
                                        .background(colors.surfaceSecondary)
                                        .padding(horizontal = 14.dp, vertical = 10.dp),
                                    verticalAlignment = Alignment.CenterVertically,
                                    horizontalArrangement = Arrangement.spacedBy(10.dp)
                                ) {
                                    Box(
                                        modifier = Modifier
                                            .size(8.dp)
                                            .clip(CircleShape)
                                            .background(colors.destructive)
                                    )
                                    Text(
                                        text = formatDurationMs(recordingElapsedMs),
                                        style = MonoStyle.copy(fontSize = 12.5.sp),
                                        color = colors.textPrimary
                                    )
                                    WaveformBars(
                                        bars = liveWaveform.toList(),
                                        progress = 1f,
                                        activeColor = colors.accent,
                                        inactiveColor = colors.border,
                                        modifier = Modifier
                                            .weight(1f)
                                            .height(22.dp)
                                    )
                                }
                                Box(
                                    modifier = Modifier
                                        .size(44.dp)
                                        .clip(CircleShape)
                                        .background(colors.accent)
                                        .clickable {
                                            haptic.performIfEnabled(hapticsOn, HapticFeedbackType.TextHandleMove)
                                            val rec = voiceManager.finishRecording()
                                            isRecording = false
                                            if (rec != null) {
                                                onSendVoiceNote(rec.durationMs, rec.waveform, rec.bytes)
                                            }
                                        },
                                    contentAlignment = Alignment.Center
                                ) {
                                    Icon(
                                        Icons.AutoMirrored.Rounded.Send,
                                        contentDescription = "Send voice message",
                                        tint = colors.onAccent,
                                        modifier = Modifier.size(20.dp)
                                    )
                                }
                            }
                        } else {
                            // Standard composer with Attach, Input, Voice / Send
                            Row(
                                modifier = Modifier
                                    .fillMaxWidth()
                                    .padding(horizontal = 8.dp, vertical = 10.dp),
                                verticalAlignment = Alignment.Bottom
                            ) {
                                if (editingMessage == null) {
                                    IconButton(
                                        onClick = {
                                            haptic.performIfEnabled(hapticsOn, HapticFeedbackType.TextHandleMove)
                                            onRequestPickFile()
                                        },
                                        modifier = Modifier.size(42.dp)
                                    ) {
                                        Icon(
                                            Icons.Outlined.AttachFile,
                                            contentDescription = "Attach encrypted file or image",
                                            tint = colors.textSecondary,
                                            modifier = Modifier.size(21.dp)
                                        )
                                    }
                                }

                                Surface(
                                    color = colors.surfaceSecondary,
                                    shape = RoundedCornerShape(24.dp),
                                    border = BorderStroke(0.75.dp, colors.border),
                                    modifier = Modifier.weight(1f)
                                ) {
                                    Box(
                                        modifier = Modifier
                                            .fillMaxWidth()
                                            .padding(horizontal = 16.dp, vertical = 11.dp)
                                    ) {
                                        if (draft.isEmpty()) {
                                            Text(
                                                text = if (editingMessage != null) "Edit message" else "Message",
                                                style = MaterialTheme.typography.bodyLarge,
                                                color = colors.textTertiary
                                            )
                                        }
                                        BasicTextField(
                                            value = draft,
                                            onValueChange = { if (it.length <= 2000) draft = it },
                                            maxLines = 5,
                                            textStyle = MaterialTheme.typography.bodyLarge.copy(color = colors.textPrimary),
                                            cursorBrush = SolidColor(colors.accent),
                                            modifier = Modifier.fillMaxWidth()
                                        )
                                    }
                                }

                                Spacer(modifier = Modifier.width(6.dp))

                                val canSend = draft.trim().isNotEmpty()
                                if (canSend) {
                                    Box(
                                        modifier = Modifier
                                            .size(44.dp)
                                            .clip(CircleShape)
                                            .background(colors.accent)
                                            .clickable {
                                                val text = draft.trim()
                                                if (text.isNotEmpty()) {
                                                    haptic.performIfEnabled(hapticsOn, HapticFeedbackType.TextHandleMove)
                                                    val e = editingMessage
                                                    val r = replyingTo
                                                    when {
                                                        e != null -> {
                                                            onEditMessage(e.idHex, text)
                                                            editingMessage = null
                                                        }
                                                        r != null -> {
                                                            onSendReply(text, r.idHex, r.text.take(120))
                                                            replyingTo = null
                                                        }
                                                        else -> onSendMessage(text)
                                                    }
                                                    draft = ""
                                                }
                                            },
                                        contentAlignment = Alignment.Center
                                    ) {
                                        Icon(
                                            imageVector = if (editingMessage != null) Icons.Outlined.Check else Icons.AutoMirrored.Rounded.Send,
                                            contentDescription = if (editingMessage != null) "Save edit" else "Send message",
                                            tint = colors.onAccent,
                                            modifier = Modifier.size(20.dp)
                                        )
                                    }
                                } else {
                                    Box(
                                        modifier = Modifier
                                            .size(44.dp)
                                            .clip(CircleShape)
                                            .background(colors.surfaceSecondary)
                                            .border(0.75.dp, colors.border, CircleShape)
                                            .clickable {
                                                haptic.performIfEnabled(hapticsOn, HapticFeedbackType.TextHandleMove)
                                                if (!hasRecordAudioPermission) {
                                                    onRequestRecordAudioPermission()
                                                } else if (voiceManager.startRecording()) {
                                                    isRecording = true
                                                }
                                            },
                                        contentAlignment = Alignment.Center
                                    ) {
                                        Icon(
                                            imageVector = Icons.Outlined.Mic,
                                            contentDescription = "Record encrypted voice message",
                                            tint = colors.accent,
                                            modifier = Modifier.size(20.dp)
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

    // Contact Profile & Identity Bottom Sheet
    if (profileSheetOpen) {
        var copiedInvite by remember { mutableStateOf(false) }
        ModalBottomSheet(
            onDismissRequest = { profileSheetOpen = false },
            sheetState = rememberModalBottomSheetState(skipPartiallyExpanded = true),
            containerColor = colors.surface
        ) {
            Column(
                modifier = Modifier
                    .fillMaxWidth()
                    .navigationBarsPadding()
                    .padding(bottom = 24.dp)
            ) {
                Column(
                    modifier = Modifier
                        .fillMaxWidth()
                        .padding(horizontal = 24.dp, vertical = 8.dp),
                    horizontalAlignment = Alignment.CenterHorizontally
                ) {
                    MisoAvatar(
                        label = displayName,
                        size = 64.dp,
                        isAccent = true,
                        showConnectedDot = activeLinkId != null
                    )
                    Spacer(modifier = Modifier.height(12.dp))
                    Text(displayName, style = MaterialTheme.typography.titleLarge, color = colors.textPrimary)
                    Spacer(modifier = Modifier.height(4.dp))
                    MisoStatusPill(
                        label = if (contact.verified) "Verified identity" else "Unverified identity",
                        dotColor = if (contact.verified) colors.positive else colors.warning,
                        backgroundColor = if (contact.verified) colors.positiveSurface else colors.warningSurface,
                        textColor = if (contact.verified) colors.positive else colors.warning
                    )
                    Spacer(modifier = Modifier.height(14.dp))
                    Surface(
                        color = colors.surfaceSecondary,
                        shape = RoundedCornerShape(12.dp),
                        border = BorderStroke(0.75.dp, colors.border),
                        modifier = Modifier.fillMaxWidth()
                    ) {
                        Column(
                            modifier = Modifier.padding(12.dp),
                            horizontalAlignment = Alignment.CenterHorizontally
                        ) {
                            Text("CONTACT FINGERPRINT", style = MaterialTheme.typography.labelSmall, color = colors.textSecondary)
                            Spacer(modifier = Modifier.height(4.dp))
                            Text(
                                text = formatGroupedDigits(contact.fingerprint),
                                style = MonoStyle,
                                color = colors.textPrimary,
                                textAlign = TextAlign.Center
                            )
                        }
                    }
                }

                Spacer(modifier = Modifier.height(8.dp))
                MisoHairline()

                MisoSheetActionRow(
                    icon = Icons.Outlined.Edit,
                    label = "Set local nickname",
                    subtitle = "Local label only — never changes cryptographic identity",
                    onClick = {
                        profileSheetOpen = false
                        editContactNickDialog = true
                    }
                )
                MisoSheetActionRow(
                    icon = Icons.Outlined.VerifiedUser,
                    label = "Verify identity",
                    subtitle = "Compare 60-digit safety numbers in person",
                    onClick = {
                        profileSheetOpen = false
                        scope.launch { safetyDialogDigits = onLoadSafetyNumber() }
                    }
                )
                if (myInviteCode.isNotBlank()) {
                    MisoSheetActionRow(
                        icon = if (copiedInvite) Icons.Outlined.Check else Icons.Outlined.ContentCopy,
                        label = if (copiedInvite) "Invitation link copied" else "Copy my invitation link",
                        onClick = {
                            clipboard.setText(AnnotatedString(myInviteCode))
                            haptic.performIfEnabled(hapticsOn, HapticFeedbackType.TextHandleMove)
                            copiedInvite = true
                        }
                    )
                }
                MisoSheetActionRow(
                    icon = Icons.Outlined.Timer,
                    label = "Disappearing messages",
                    trailingText = formatDisappearingDuration(contact.disappearingSecs.toLong()),
                    onClick = {
                        profileSheetOpen = false
                        disappearingSheetOpen = true
                    }
                )
                MisoSheetActionRow(
                    icon = if (contact.muted) Icons.Outlined.NotificationsNone else Icons.Outlined.NotificationsOff,
                    label = if (contact.muted) "Unmute notifications" else "Mute notifications",
                    onClick = {
                        profileSheetOpen = false
                        onSetMuted(!contact.muted)
                    }
                )
                if (activeLinkId != null) {
                    MisoSheetActionRow(
                        icon = Icons.Outlined.LinkOff,
                        label = "Disconnect Bluetooth link",
                        onClick = {
                            profileSheetOpen = false
                            onDisconnectLink(activeLinkId)
                        }
                    )
                }
                MisoHairline(modifier = Modifier.padding(vertical = 4.dp))
                MisoSheetActionRow(
                    icon = Icons.Outlined.DeleteSweep,
                    label = "Clear conversation history",
                    onClick = {
                        profileSheetOpen = false
                        confirmClearHistory = true
                    }
                )
                MisoSheetActionRow(
                    icon = Icons.Outlined.Block,
                    label = if (contact.blocked) "Unblock contact" else "Block contact",
                    destructive = !contact.blocked,
                    onClick = {
                        profileSheetOpen = false
                        if (contact.blocked) onSetBlocked(false) else confirmBlock = true
                    }
                )
            }
        }
    }

    // Rename contact local nickname dialog
    if (editContactNickDialog) {
        var nick by remember { mutableStateOf(contact.nickname) }
        AlertDialog(
            onDismissRequest = { editContactNickDialog = false },
            containerColor = colors.surface,
            title = { Text("Local contact nickname") },
            text = {
                OutlinedTextField(
                    value = nick,
                    onValueChange = { if (it.length <= 32) nick = it },
                    label = { Text("Nickname") },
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
                        onSetContactNickname(nick)
                        editContactNickDialog = false
                    },
                    colors = ButtonDefaults.buttonColors(containerColor = colors.accent)
                ) { Text("Save") }
            },
            dismissButton = {
                TextButton(onClick = { editContactNickDialog = false }) { Text("Cancel") }
            }
        )
    }

    // Disappearing messages picker sheet
    if (disappearingSheetOpen) {
        ModalBottomSheet(
            onDismissRequest = { disappearingSheetOpen = false },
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
                    text = "Disappearing messages",
                    style = MaterialTheme.typography.titleLarge,
                    color = colors.textPrimary,
                    modifier = Modifier.padding(horizontal = 20.dp, vertical = 6.dp)
                )
                Text(
                    text = "Messages expire locally after the selected interval. This cannot erase copies on offline devices or screenshots.",
                    style = MaterialTheme.typography.bodySmall,
                    color = colors.textSecondary,
                    modifier = Modifier.padding(horizontal = 20.dp, vertical = 4.dp)
                )
                Spacer(modifier = Modifier.height(6.dp))
                DisappearingOptions.forEach { (secs, label) ->
                    val current = contact.disappearingSecs.toLong() == secs
                    Row(
                        modifier = Modifier
                            .fillMaxWidth()
                            .clickable {
                                onSetDisappearing(secs)
                                disappearingSheetOpen = false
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
                            Icon(Icons.Outlined.Check, contentDescription = "Selected", tint = colors.accent, modifier = Modifier.size(20.dp))
                        }
                    }
                }
            }
        }
    }

    // Message long-press contextual sheet (with reaction bar, Reply, Edit, Pin, Copy, Forward, Delete)
    val msgCtx = selectedMessage
    if (msgCtx != null) {
        ModalBottomSheet(
            onDismissRequest = { selectedMessage = null },
            sheetState = rememberModalBottomSheetState(skipPartiallyExpanded = true),
            containerColor = colors.surface
        ) {
            Column(
                modifier = Modifier
                    .fillMaxWidth()
                    .navigationBarsPadding()
                    .padding(bottom = 20.dp)
            ) {
                // Quick reaction strip
                if (!contact.blocked && !msgCtx.deleted) {
                    Row(
                        modifier = Modifier
                            .fillMaxWidth()
                            .padding(horizontal = 16.dp, vertical = 8.dp),
                        horizontalArrangement = Arrangement.SpaceBetween
                    ) {
                        QuickReactions.forEach { emoji ->
                            val active = msgCtx.reactions.any { it.emoji == emoji && it.reactedByMe }
                            Box(
                                modifier = Modifier
                                    .size(44.dp)
                                    .clip(CircleShape)
                                    .background(if (active) colors.accentSurface else colors.surfaceSecondary)
                                    .clickable {
                                        haptic.performIfEnabled(hapticsOn, HapticFeedbackType.TextHandleMove)
                                        onToggleReaction(msgCtx.idHex, emoji)
                                        selectedMessage = null
                                    },
                                contentAlignment = Alignment.Center
                            ) {
                                Text(text = emoji, fontSize = 20.sp)
                            }
                        }
                    }
                    MisoHairline()
                }

                if (!contact.blocked && !msgCtx.deleted) {
                    MisoSheetActionRow(
                        icon = Icons.AutoMirrored.Outlined.Reply,
                        label = "Reply",
                        onClick = {
                            editingMessage = null
                            replyingTo = msgCtx
                            selectedMessage = null
                        }
                    )
                }
                if (msgCtx.outgoing && !msgCtx.deleted && msgCtx.media == null && !contact.blocked) {
                    MisoSheetActionRow(
                        icon = Icons.Outlined.Edit,
                        label = "Edit message",
                        onClick = {
                            replyingTo = null
                            editingMessage = msgCtx
                            draft = msgCtx.text
                            selectedMessage = null
                        }
                    )
                }
                if (!msgCtx.deleted) {
                    MisoSheetActionRow(
                        icon = Icons.Outlined.PushPin,
                        label = if (msgCtx.pinned) "Unpin message" else "Pin message",
                        onClick = {
                            onSetMessagePinned(msgCtx.idHex, !msgCtx.pinned)
                            selectedMessage = null
                        }
                    )
                    MisoSheetActionRow(
                        icon = Icons.Outlined.ContentCopy,
                        label = "Copy text",
                        onClick = {
                            clipboard.setText(AnnotatedString(msgCtx.text))
                            haptic.performIfEnabled(hapticsOn, HapticFeedbackType.TextHandleMove)
                            selectedMessage = null
                        }
                    )
                    val otherContacts = allContacts.filter { !it.blocked && it.idHex != contact.idHex }
                    if (otherContacts.isNotEmpty() && msgCtx.media == null) {
                        MisoSheetActionRow(
                            icon = Icons.AutoMirrored.Outlined.Forward,
                            label = "Forward",
                            onClick = {
                                forwardMessage = msgCtx
                                selectedMessage = null
                            }
                        )
                    }
                }
                MisoHairline(modifier = Modifier.padding(vertical = 4.dp))
                MisoSheetActionRow(
                    icon = Icons.Outlined.DeleteOutline,
                    label = if (msgCtx.outgoing && !msgCtx.deleted) "Delete message..." else "Delete locally",
                    subtitle = if (msgCtx.outgoing && !msgCtx.deleted) {
                        "Delete locally or send a deletion request to $displayName"
                    } else {
                        "Removes this message from your device only"
                    },
                    destructive = true,
                    onClick = {
                        confirmDeleteMessage = msgCtx
                        selectedMessage = null
                    }
                )
            }
        }
    }

    val fwdMsg = forwardMessage
    if (fwdMsg != null) {
        val targets = allContacts.filter { !it.blocked && it.idHex != contact.idHex }
        ModalBottomSheet(
            onDismissRequest = { forwardMessage = null },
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
                    text = "Forward to",
                    style = MaterialTheme.typography.titleLarge,
                    color = colors.textPrimary,
                    modifier = Modifier.padding(horizontal = 20.dp, vertical = 10.dp)
                )
                MisoHairline()
                targets.forEach { target ->
                    val name = target.nickname.ifBlank { "MISO ${target.idHex.take(8)}" }
                    Row(
                        modifier = Modifier
                            .fillMaxWidth()
                            .clickable {
                                onForwardMessage(target.idHex, fwdMsg.text)
                                forwardMessage = null
                            }
                            .padding(horizontal = 20.dp, vertical = 12.dp),
                        verticalAlignment = Alignment.CenterVertically
                    ) {
                        MisoAvatar(label = name, size = 38.dp)
                        Spacer(modifier = Modifier.width(12.dp))
                        Text(name, style = MaterialTheme.typography.titleMedium, color = colors.textPrimary)
                    }
                }
            }
        }
    }

    if (safetyDialogDigits != null) {
        SafetyNumberDialog(
            contactName = displayName,
            digits = safetyDialogDigits.orEmpty(),
            verified = contact.verified,
            onToggleVerified = { newState ->
                onSetVerified(newState)
                safetyDialogDigits = null
            },
            onDismiss = { safetyDialogDigits = null }
        )
    }

    val delMsg = confirmDeleteMessage
    if (delMsg != null) {
        val canRequestRemote = delMsg.outgoing && !delMsg.deleted && !contact.blocked
        AlertDialog(
            onDismissRequest = { confirmDeleteMessage = null },
            containerColor = colors.surface,
            title = { Text("Delete message?") },
            text = {
                Text(
                    if (canRequestRemote) {
                        "You can remove this message on this device only, or send an authenticated deletion request to $displayName. Deletion requests cannot erase screenshots, exported copies, or devices that stay offline."
                    } else {
                        "This removes the message from your device only."
                    },
                    color = colors.textSecondary
                )
            },
            confirmButton = {
                Row(horizontalArrangement = Arrangement.spacedBy(6.dp)) {
                    if (canRequestRemote) {
                        Button(
                            onClick = {
                                confirmDeleteMessage = null
                                onDeleteMessageForEveryone(delMsg.idHex)
                            },
                            colors = ButtonDefaults.buttonColors(containerColor = colors.destructive)
                        ) { Text("Delete for both") }
                    } else {
                        Button(
                            onClick = {
                                confirmDeleteMessage = null
                                onDeleteMessageLocal(delMsg.idHex)
                            },
                            colors = ButtonDefaults.buttonColors(containerColor = colors.destructive)
                        ) { Text("Delete locally") }
                    }
                }
            },
            dismissButton = {
                Row {
                    if (canRequestRemote) {
                        TextButton(
                            onClick = {
                                confirmDeleteMessage = null
                                onDeleteMessageLocal(delMsg.idHex)
                            }
                        ) { Text("Local only", color = colors.textPrimary) }
                    }
                    TextButton(onClick = { confirmDeleteMessage = null }) { Text("Cancel") }
                }
            }
        )
    }

    if (confirmClearHistory) {
        AlertDialog(
            onDismissRequest = { confirmClearHistory = false },
            containerColor = colors.surface,
            title = { Text("Clear conversation history?") },
            text = {
                Text(
                    "All locally stored messages with $displayName will be permanently deleted from this phone.",
                    color = colors.textSecondary
                )
            },
            confirmButton = {
                Button(
                    onClick = {
                        confirmClearHistory = false
                        onClearHistory()
                    },
                    colors = ButtonDefaults.buttonColors(containerColor = colors.destructive)
                ) { Text("Clear") }
            },
            dismissButton = {
                TextButton(onClick = { confirmClearHistory = false }) { Text("Cancel") }
            }
        )
    }

    if (confirmBlock) {
        AlertDialog(
            onDismissRequest = { confirmBlock = false },
            containerColor = colors.surface,
            title = { Text("Block $displayName?") },
            text = {
                Text(
                    "You will stop receiving messages from $displayName until you unblock them.",
                    color = colors.textSecondary
                )
            },
            confirmButton = {
                Button(
                    onClick = {
                        confirmBlock = false
                        onSetBlocked(true)
                    },
                    colors = ButtonDefaults.buttonColors(containerColor = colors.destructive)
                ) { Text("Block") }
            },
            dismissButton = {
                TextButton(onClick = { confirmBlock = false }) { Text("Cancel") }
            }
        )
    }

    if (confirmDeleteConversation) {
        AlertDialog(
            onDismissRequest = { confirmDeleteConversation = false },
            containerColor = colors.surface,
            title = { Text("Delete conversation?") },
            text = {
                Text(
                    "This permanently deletes $displayName and all locally stored messages with them from this device.",
                    color = colors.textSecondary
                )
            },
            confirmButton = {
                Button(
                    onClick = {
                        confirmDeleteConversation = false
                        onDeleteContact()
                        onBack()
                    },
                    colors = ButtonDefaults.buttonColors(containerColor = colors.destructive)
                ) { Text("Delete") }
            },
            dismissButton = {
                TextButton(onClick = { confirmDeleteConversation = false }) { Text("Cancel") }
            }
        )
    }
}

@Composable
private fun SwipeableMessageItem(
    canReply: Boolean,
    onSwipeReply: () -> Unit,
    content: @Composable () -> Unit
) {
    val colors = MaterialTheme.miso
    val scope = rememberCoroutineScope()
    val offsetX = remember { Animatable(0f) }
    val threshold = 110f

    Box(modifier = Modifier.fillMaxWidth()) {
        val revealProgress = (offsetX.value / threshold).coerceIn(0f, 1f)
        if (revealProgress > 0.05f) {
            Box(
                modifier = Modifier
                    .align(Alignment.CenterStart)
                    .padding(start = 6.dp)
                    .size(32.dp)
                    .alpha(revealProgress)
                    .clip(CircleShape)
                    .background(colors.accentSurface),
                contentAlignment = Alignment.Center
            ) {
                Icon(
                    imageVector = Icons.AutoMirrored.Outlined.Reply,
                    contentDescription = "Reply",
                    tint = colors.accent,
                    modifier = Modifier.size(17.dp)
                )
            }
        }

        Box(
            modifier = Modifier
                .fillMaxWidth()
                .offset { IntOffset(offsetX.value.roundToInt(), 0) }
                .then(
                    if (canReply) {
                        Modifier.pointerInput(Unit) {
                            detectHorizontalDragGestures(
                                onDragEnd = {
                                    if (offsetX.value >= threshold * 0.85f) {
                                        onSwipeReply()
                                    }
                                    scope.launch {
                                        offsetX.animateTo(
                                            targetValue = 0f,
                                            animationSpec = spring(
                                                dampingRatio = 0.72f,
                                                stiffness = Spring.StiffnessMedium
                                            )
                                        )
                                    }
                                },
                                onDragCancel = {
                                    scope.launch { offsetX.animateTo(0f) }
                                },
                                onHorizontalDrag = { _, dragAmount ->
                                    val next = (offsetX.value + dragAmount).coerceIn(0f, threshold * 1.15f)
                                    scope.launch { offsetX.snapTo(next) }
                                }
                            )
                        }
                    } else {
                        Modifier
                    }
                )
        ) {
            content()
        }
    }
}

@OptIn(ExperimentalFoundationApi::class, ExperimentalLayoutApi::class)
@Composable
private fun MessageBubble(
    message: MessageInfo,
    highlighted: Boolean,
    isPlayingVoice: Boolean,
    voiceProgress: Float,
    playbackSpeed: Float,
    onToggleVoicePlay: (MediaInfo) -> Unit,
    onCyclePlaybackSpeed: () -> Unit,
    onReadAttachment: suspend (String) -> ByteArray?,
    onSaveAttachment: (MediaInfo) -> Unit,
    onToggleReaction: (String) -> Unit,
    onLongClick: () -> Unit
) {
    val colors = MaterialTheme.miso
    val textScale = LocalMessageTextScale.current
    val alignment = if (message.outgoing) Alignment.CenterEnd else Alignment.CenterStart
    val bubbleShape = if (message.outgoing) {
        RoundedCornerShape(topStart = 18.dp, topEnd = 18.dp, bottomStart = 18.dp, bottomEnd = 5.dp)
    } else {
        RoundedCornerShape(topStart = 18.dp, topEnd = 18.dp, bottomStart = 5.dp, bottomEnd = 18.dp)
    }
    val containerColor = if (message.outgoing) colors.accentSurface else colors.surface
    val textColor = if (message.outgoing) colors.onAccentSurface else colors.textPrimary
    val metaColor = if (message.outgoing) colors.onAccentSurface.copy(alpha = 0.65f) else colors.textTertiary
    val borderColor by animateColorAsState(
        targetValue = when {
            highlighted -> colors.accent
            message.outgoing -> colors.accent.copy(alpha = 0.18f)
            else -> colors.border
        },
        animationSpec = tween(220),
        label = "bubbleBorder"
    )
    val border = BorderStroke(if (highlighted) 1.5.dp else 0.75.dp, borderColor)

    Column(
        modifier = Modifier.fillMaxWidth(),
        horizontalAlignment = if (message.outgoing) Alignment.End else Alignment.Start
    ) {
        Surface(
            color = containerColor,
            shape = bubbleShape,
            border = border,
            modifier = Modifier
                .widthIn(min = 84.dp, max = 308.dp)
                .clip(bubbleShape)
                .combinedClickable(
                    onClick = {},
                    onLongClick = onLongClick
                )
        ) {
            Column(
                modifier = Modifier.padding(horizontal = 13.dp, vertical = 9.dp),
                verticalArrangement = Arrangement.spacedBy(6.dp)
            ) {
                val quote = message.replyQuote
                if (!quote.isNullOrBlank() && !message.deleted) {
                    Row(
                        modifier = Modifier
                            .clip(RoundedCornerShape(8.dp))
                            .background(
                                if (message.outgoing) {
                                    colors.accent.copy(alpha = 0.11f)
                                } else {
                                    colors.surfaceSecondary
                                }
                            )
                            .padding(horizontal = 8.dp, vertical = 6.dp),
                        verticalAlignment = Alignment.CenterVertically
                    ) {
                        Box(
                            modifier = Modifier
                                .width(2.5.dp)
                                .height(16.dp)
                                .clip(CircleShape)
                                .background(colors.accent)
                        )
                        Spacer(modifier = Modifier.width(8.dp))
                        Text(
                            text = quote,
                            style = MaterialTheme.typography.bodySmall,
                            color = textColor.copy(alpha = 0.78f),
                            maxLines = 2,
                            overflow = TextOverflow.Ellipsis
                        )
                    }
                }

                val media = message.media
                if (media != null && !message.deleted) {
                    when (media.mediaType) {
                        MediaType.VOICE -> {
                            VoiceBubbleContent(
                                media = media,
                                playing = isPlayingVoice,
                                progress = voiceProgress,
                                speed = playbackSpeed,
                                textColor = textColor,
                                onTogglePlay = { onToggleVoicePlay(media) },
                                onCycleSpeed = onCyclePlaybackSpeed
                            )
                        }
                        MediaType.IMAGE -> {
                            ImageBubbleContent(
                                media = media,
                                textColor = textColor,
                                onReadAttachment = onReadAttachment,
                                onSave = { onSaveAttachment(media) }
                            )
                        }
                        MediaType.FILE -> {
                            FileBubbleContent(
                                media = media,
                                textColor = textColor,
                                onSave = { onSaveAttachment(media) }
                            )
                        }
                    }
                } else {
                    Text(
                        text = if (message.deleted) "Message deleted" else message.text,
                        style = MaterialTheme.typography.bodyLarge.copy(
                            fontSize = (15f * textScale.factor).sp,
                            lineHeight = (21.5f * textScale.factor).sp,
                            fontStyle = if (message.deleted) FontStyle.Italic else FontStyle.Normal
                        ),
                        color = if (message.deleted) metaColor else textColor
                    )
                }

                Row(
                    modifier = Modifier.align(Alignment.End),
                    verticalAlignment = Alignment.CenterVertically,
                    horizontalArrangement = Arrangement.spacedBy(4.dp)
                ) {
                    if (message.pinned && !message.deleted) {
                        Icon(
                            Icons.Outlined.PushPin,
                            contentDescription = "Pinned",
                            tint = metaColor,
                            modifier = Modifier.size(11.dp)
                        )
                    }
                    if (message.editedAt != null && !message.deleted) {
                        Text(
                            text = "edited",
                            style = MaterialTheme.typography.labelSmall,
                            color = metaColor
                        )
                    }
                    Text(
                        text = formatMessageTime(message.sentAt.toLong()),
                        style = MaterialTheme.typography.labelSmall,
                        color = metaColor
                    )
                    if (message.outgoing) {
                        val (icon, desc, tint) = when (message.status) {
                            MessageStatus.PENDING -> Triple(Icons.Outlined.Schedule, "Queued offline", metaColor)
                            MessageStatus.SENT -> Triple(Icons.Outlined.Done, "Relayed", metaColor)
                            MessageStatus.DELIVERED -> Triple(Icons.Outlined.DoneAll, "Delivered", colors.accent)
                            MessageStatus.FAILED -> Triple(Icons.Outlined.ErrorOutline, "Expired", colors.destructive)
                            MessageStatus.RECEIVED -> Triple(Icons.Outlined.Done, "Received", metaColor)
                            MessageStatus.UNDECRYPTABLE -> Triple(Icons.Outlined.ErrorOutline, "Undecryptable", colors.destructive)
                        }
                        Icon(
                            imageVector = icon,
                            contentDescription = desc,
                            tint = tint,
                            modifier = Modifier.size(13.dp)
                        )
                    }
                }
            }
        }

        // Compact reaction chips below bubble
        if (message.reactions.isNotEmpty() && !message.deleted) {
            FlowRow(
                horizontalArrangement = Arrangement.spacedBy(5.dp),
                modifier = Modifier.padding(top = 4.dp)
            ) {
                message.reactions.forEach { reaction ->
                    Surface(
                        color = if (reaction.reactedByMe) colors.accentSurface else colors.surface,
                        shape = CircleShape,
                        border = BorderStroke(
                            0.75.dp,
                            if (reaction.reactedByMe) colors.accent.copy(alpha = 0.45f) else colors.border
                        ),
                        modifier = Modifier
                            .clip(CircleShape)
                            .clickable { onToggleReaction(reaction.emoji) }
                    ) {
                        Row(
                            modifier = Modifier.padding(horizontal = 8.dp, vertical = 3.dp),
                            verticalAlignment = Alignment.CenterVertically,
                            horizontalArrangement = Arrangement.spacedBy(4.dp)
                        ) {
                            Text(text = reaction.emoji, fontSize = 13.sp)
                            if (reaction.count > 1u) {
                                Text(
                                    text = reaction.count.toString(),
                                    style = MaterialTheme.typography.labelSmall,
                                    color = if (reaction.reactedByMe) colors.onAccentSurface else colors.textSecondary
                                )
                            }
                        }
                    }
                }
            }
        }
    }
}

@Composable
private fun VoiceBubbleContent(
    media: MediaInfo,
    playing: Boolean,
    progress: Float,
    speed: Float,
    textColor: Color,
    onTogglePlay: () -> Unit,
    onCycleSpeed: () -> Unit
) {
    val colors = MaterialTheme.miso
    val bars = remember(media.waveform) {
        if (media.waveform.isEmpty()) List(24) { 28 } else media.waveform.map { (it.toInt() and 0xFF).coerceIn(10, 100) }
    }

    Row(
        verticalAlignment = Alignment.CenterVertically,
        horizontalArrangement = Arrangement.spacedBy(10.dp),
        modifier = Modifier.widthIn(min = 216.dp)
    ) {
        Box(
            modifier = Modifier
                .size(36.dp)
                .clip(CircleShape)
                .background(colors.accent)
                .clickable(enabled = media.verified, onClick = onTogglePlay),
            contentAlignment = Alignment.Center
        ) {
            Icon(
                imageVector = if (playing) Icons.Outlined.Pause else Icons.Outlined.PlayArrow,
                contentDescription = if (playing) "Pause voice note" else "Play voice note",
                tint = colors.onAccent,
                modifier = Modifier.size(20.dp)
            )
        }
        Column(modifier = Modifier.weight(1f), verticalArrangement = Arrangement.spacedBy(4.dp)) {
            WaveformBars(
                bars = bars,
                progress = if (playing) progress else 0f,
                activeColor = colors.accent,
                inactiveColor = textColor.copy(alpha = 0.25f),
                modifier = Modifier
                    .fillMaxWidth()
                    .height(22.dp)
            )
            Row(
                modifier = Modifier.fillMaxWidth(),
                horizontalArrangement = Arrangement.SpaceBetween,
                verticalAlignment = Alignment.CenterVertically
            ) {
                Text(
                    text = if (media.verified) {
                        formatDurationMs(media.durationMs.toInt())
                    } else {
                        "Receiving ${media.receivedChunks}/${media.totalChunks}"
                    },
                    style = MonoStyle.copy(fontSize = 11.sp),
                    color = textColor.copy(alpha = 0.72f)
                )
                if (media.verified) {
                    Text(
                        text = "${if (speed == 1.0f) "1" else speed}x",
                        style = MaterialTheme.typography.labelSmall,
                        color = colors.accent,
                        modifier = Modifier
                            .clip(RoundedCornerShape(6.dp))
                            .clickable(onClick = onCycleSpeed)
                            .padding(horizontal = 5.dp, vertical = 1.dp)
                    )
                }
            }
        }
    }
}

@Composable
private fun ImageBubbleContent(
    media: MediaInfo,
    textColor: Color,
    onReadAttachment: suspend (String) -> ByteArray?,
    onSave: () -> Unit
) {
    val colors = MaterialTheme.miso
    var bitmap by remember(media.transferIdHex, media.verified) {
        mutableStateOf<androidx.compose.ui.graphics.ImageBitmap?>(null)
    }

    LaunchedEffect(media.transferIdHex, media.verified) {
        if (media.verified) {
            val bytes = onReadAttachment(media.transferIdHex)
            if (bytes != null) {
                bitmap = runCatching {
                    BitmapFactory.decodeByteArray(bytes, 0, bytes.size)?.asImageBitmap()
                }.getOrNull()
            }
        }
    }

    Column(verticalArrangement = Arrangement.spacedBy(6.dp)) {
        val bmp = bitmap
        if (bmp != null) {
            Image(
                bitmap = bmp,
                contentDescription = media.fileName,
                contentScale = ContentScale.Crop,
                modifier = Modifier
                    .fillMaxWidth()
                    .heightIn(min = 120.dp, max = 220.dp)
                    .clip(RoundedCornerShape(12.dp))
                    .clickable(onClick = onSave)
            )
        } else {
            Box(
                modifier = Modifier
                    .fillMaxWidth()
                    .height(112.dp)
                    .clip(RoundedCornerShape(12.dp))
                    .background(colors.surfaceSecondary),
                contentAlignment = Alignment.Center
            ) {
                Text(
                    text = if (media.verified) media.fileName else "Receiving ${media.receivedChunks}/${media.totalChunks} chunks...",
                    style = MaterialTheme.typography.bodySmall,
                    color = colors.textSecondary
                )
            }
        }
        Row(
            modifier = Modifier.fillMaxWidth(),
            horizontalArrangement = Arrangement.SpaceBetween,
            verticalAlignment = Alignment.CenterVertically
        ) {
            Text(
                text = "${media.fileName} · ${formatByteSize(media.totalSize.toLong())}",
                style = MaterialTheme.typography.bodySmall,
                color = textColor.copy(alpha = 0.78f),
                maxLines = 1,
                overflow = TextOverflow.Ellipsis,
                modifier = Modifier.weight(1f)
            )
            if (media.verified) {
                Icon(
                    Icons.Outlined.Download,
                    contentDescription = "Save image",
                    tint = colors.accent,
                    modifier = Modifier
                        .size(18.dp)
                        .clickable(onClick = onSave)
                )
            }
        }
    }
}

@Composable
private fun FileBubbleContent(
    media: MediaInfo,
    textColor: Color,
    onSave: () -> Unit
) {
    val colors = MaterialTheme.miso
    Row(
        modifier = Modifier
            .fillMaxWidth()
            .clip(RoundedCornerShape(10.dp))
            .background(colors.surfaceSecondary.copy(alpha = 0.65f))
            .clickable(enabled = media.verified, onClick = onSave)
            .padding(10.dp),
        verticalAlignment = Alignment.CenterVertically,
        horizontalArrangement = Arrangement.spacedBy(10.dp)
    ) {
        Box(
            modifier = Modifier
                .size(36.dp)
                .clip(RoundedCornerShape(9.dp))
                .background(colors.accentSurface),
            contentAlignment = Alignment.Center
        ) {
            Icon(
                Icons.Outlined.Description,
                contentDescription = null,
                tint = colors.accent,
                modifier = Modifier.size(19.dp)
            )
        }
        Column(modifier = Modifier.weight(1f)) {
            Text(
                text = media.fileName,
                style = MaterialTheme.typography.titleSmall,
                color = textColor,
                maxLines = 1,
                overflow = TextOverflow.Ellipsis
            )
            Text(
                text = if (media.verified) {
                    "${formatByteSize(media.totalSize.toLong())} · SHA-256 verified"
                } else {
                    "Receiving ${media.receivedChunks}/${media.totalChunks} encrypted chunks"
                },
                style = MaterialTheme.typography.labelSmall,
                color = if (media.verified) colors.positive else colors.textSecondary
            )
        }
        if (media.verified) {
            Icon(
                Icons.Outlined.Download,
                contentDescription = "Save file",
                tint = colors.accent,
                modifier = Modifier.size(19.dp)
            )
        }
    }
}

@Composable
private fun WaveformBars(
    bars: List<Int>,
    progress: Float,
    activeColor: Color,
    inactiveColor: Color,
    modifier: Modifier = Modifier
) {
    val safeBars = if (bars.isEmpty()) List(24) { 20 } else bars
    Canvas(modifier = modifier) {
        val count = safeBars.size
        val step = size.width / count.coerceAtLeast(1)
        val barW = (step * 0.56f).coerceIn(2.dp.toPx(), 4.dp.toPx())
        safeBars.forEachIndexed { i, amp ->
            val frac = (amp.coerceIn(10, 100) / 100f)
            val barH = (size.height * frac).coerceAtLeast(3.dp.toPx())
            val x = i * step + (step - barW) / 2f
            val y = (size.height - barH) / 2f
            val filled = (i.toFloat() / count.toFloat()) <= progress
            drawRoundRect(
                color = if (filled) activeColor else inactiveColor,
                topLeft = Offset(x, y),
                size = Size(barW, barH),
                cornerRadius = CornerRadius(barW / 2f, barW / 2f)
            )
        }
    }
}

private fun formatDurationMs(ms: Int): String {
    val secs = (ms / 1000).coerceAtLeast(0)
    val m = secs / 60
    val s = secs % 60
    return String.format("%d:%02d", m, s)
}

@Composable
fun SafetyNumberDialog(
    contactName: String,
    digits: String,
    verified: Boolean,
    onToggleVerified: (Boolean) -> Unit,
    onDismiss: () -> Unit
) {
    val colors = MaterialTheme.miso
    AlertDialog(
        onDismissRequest = onDismiss,
        containerColor = colors.surface,
        title = { Text("Verify $contactName") },
        text = {
            Column(verticalArrangement = Arrangement.spacedBy(12.dp)) {
                Text(
                    text = "Compare these 60 digits with $contactName in person. Matching numbers confirm end-to-end encryption with the right device.",
                    style = MaterialTheme.typography.bodySmall,
                    color = colors.textSecondary
                )
                Surface(
                    color = colors.surfaceSecondary,
                    shape = RoundedCornerShape(12.dp),
                    border = BorderStroke(0.75.dp, colors.border),
                    modifier = Modifier.fillMaxWidth()
                ) {
                    Text(
                        text = digits.chunked(5).chunked(4).joinToString("\n") { it.joinToString("  ") },
                        style = MonoStyle,
                        color = colors.textPrimary,
                        modifier = Modifier.padding(14.dp)
                    )
                }
            }
        },
        confirmButton = {
            Button(
                onClick = { onToggleVerified(!verified) },
                colors = ButtonDefaults.buttonColors(
                    containerColor = if (verified) colors.surfaceSecondary else colors.accent,
                    contentColor = if (verified) colors.textPrimary else colors.onAccent
                )
            ) {
                Text(if (verified) "Clear verification" else "Mark as verified")
            }
        },
        dismissButton = {
            TextButton(onClick = onDismiss) { Text("Close") }
        }
    )
}
