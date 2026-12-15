package miso.ui

import androidx.activity.compose.BackHandler
import androidx.compose.animation.AnimatedContent
import androidx.compose.animation.AnimatedVisibility
import androidx.compose.animation.animateColorAsState
import androidx.compose.animation.core.tween
import androidx.compose.animation.fadeIn
import androidx.compose.animation.fadeOut
import androidx.compose.animation.slideInHorizontally
import androidx.compose.animation.slideInVertically
import androidx.compose.animation.slideOutHorizontally
import androidx.compose.animation.slideOutVertically
import androidx.compose.animation.togetherWith
import androidx.compose.foundation.BorderStroke
import androidx.compose.foundation.ExperimentalFoundationApi
import androidx.compose.foundation.background
import androidx.compose.foundation.clickable
import androidx.compose.foundation.combinedClickable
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
import androidx.compose.foundation.lazy.items
import androidx.compose.foundation.lazy.rememberLazyListState
import androidx.compose.foundation.pager.HorizontalPager
import androidx.compose.foundation.pager.rememberPagerState
import androidx.compose.foundation.shape.CircleShape
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.material.icons.Icons
import androidx.compose.material.icons.automirrored.outlined.ArrowBack
import androidx.compose.material.icons.outlined.Add
import androidx.compose.material.icons.outlined.Archive
import androidx.compose.material.icons.outlined.Block
import androidx.compose.material.icons.outlined.Check
import androidx.compose.material.icons.outlined.Checklist
import androidx.compose.material.icons.outlined.Close
import androidx.compose.material.icons.outlined.DeleteOutline
import androidx.compose.material.icons.outlined.DeleteSweep
import androidx.compose.material.icons.outlined.Menu
import androidx.compose.material.icons.outlined.MoreVert
import androidx.compose.material.icons.outlined.NotificationsNone
import androidx.compose.material.icons.outlined.NotificationsOff
import androidx.compose.material.icons.outlined.Palette
import androidx.compose.material.icons.outlined.PushPin
import androidx.compose.material.icons.outlined.QrCode2
import androidx.compose.material.icons.outlined.QrCodeScanner
import androidx.compose.material.icons.outlined.Radar
import androidx.compose.material.icons.outlined.Search
import androidx.compose.material.icons.outlined.Shield
import androidx.compose.material.icons.outlined.Unarchive
import androidx.compose.material.icons.outlined.VerifiedUser
import androidx.compose.material3.AlertDialog
import androidx.compose.material3.Button
import androidx.compose.material3.ButtonDefaults
import androidx.compose.material3.DropdownMenu
import androidx.compose.material3.DropdownMenuItem
import androidx.compose.material3.ExperimentalMaterial3Api
import androidx.compose.material3.Icon
import androidx.compose.material3.IconButton
import androidx.compose.material3.LargeTopAppBar
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.ModalBottomSheet
import androidx.compose.material3.OutlinedButton
import androidx.compose.material3.Scaffold
import androidx.compose.material3.Surface
import androidx.compose.material3.SwipeToDismissBox
import androidx.compose.material3.SwipeToDismissBoxValue
import androidx.compose.material3.Text
import androidx.compose.material3.TextButton
import androidx.compose.material3.TopAppBar
import androidx.compose.material3.TopAppBarDefaults
import androidx.compose.material3.rememberModalBottomSheetState
import androidx.compose.material3.rememberSwipeToDismissBoxState
import androidx.compose.runtime.Composable
import androidx.compose.runtime.LaunchedEffect
import androidx.compose.runtime.derivedStateOf
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.rememberCoroutineScope
import androidx.compose.runtime.setValue
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.clip
import androidx.compose.ui.geometry.Offset
import androidx.compose.ui.hapticfeedback.HapticFeedbackType
import androidx.compose.ui.input.nestedscroll.NestedScrollConnection
import androidx.compose.ui.input.nestedscroll.NestedScrollSource
import androidx.compose.ui.input.nestedscroll.nestedScroll
import androidx.compose.ui.platform.LocalHapticFeedback
import androidx.compose.ui.text.style.TextAlign
import androidx.compose.ui.text.style.TextOverflow
import androidx.compose.ui.unit.dp
import kotlinx.coroutines.launch
import miso.MisoUiState
import miso.core.ContactInfo
import miso.core.SearchHit

private enum class SubView {
    NONE,
    ARCHIVED,
    BLOCKED,
    APPEARANCE,
    PRIVACY_CENTER
}

private enum class ChatFilter(val label: String) {
    ALL("All"),
    UNREAD("Unread"),
    NEARBY("Nearby")
}

@OptIn(ExperimentalMaterial3Api::class)
@Composable
fun MainShell(
    state: MisoUiState,
    selectedTab: MainTab,
    onSelectTab: (MainTab) -> Unit,
    onToggleDiscovery: (Boolean) -> Unit,
    onSetTransportMode: (Int) -> Unit,
    onSetAutoFallbackNearby: (Boolean) -> Unit,
    onSetRelayUrl: (String) -> Unit,
    onReconnectRelay: () -> Unit,
    onOpenChat: (contactIdHex: String, highlightMessageId: String?) -> Unit,
    onShowMyInvite: () -> Unit,
    onAddInvite: () -> Unit,
    onConnectDiscovered: (String) -> Unit,
    onDisconnectPeer: (Long) -> Unit,
    onStartChatWithPeer: (Long) -> Unit,
    onBlockPeer: (Long) -> Unit,
    onSetDiscoverable: (Boolean) -> Unit,
    onUpdateNickname: (String) -> Unit,
    onRequestExportBackup: (String) -> Unit,
    onRequestRestoreBackup: (String) -> Unit,
    onVerifyContact: suspend (String) -> String?,
    onSetContactVerified: (String, Boolean) -> Unit,
    onSetContactPinned: (String, Boolean) -> Unit,
    onSetContactArchived: (String, Boolean) -> Unit,
    onSetContactMuted: (String, Boolean) -> Unit,
    onSetContactBlocked: (String, Boolean) -> Unit,
    onClearConversation: (String) -> Unit,
    onDeleteContact: (String) -> Unit,
    onUpdateThemeMode: (ThemeMode) -> Unit,
    onUpdateAccentColor: (Int) -> Unit,
    onUpdateMessageTextScale: (MessageTextScale) -> Unit,
    onSetHapticsEnabled: (Boolean) -> Unit,
    onSetReducedMotion: (Boolean) -> Unit,
    onSetAppLockEnabled: (Boolean) -> Unit,
    onSetAppLockTimeoutSecs: (Long) -> Unit,
    onManualLock: () -> Unit,
    onSetScreenshotProtection: (Boolean) -> Unit,
    onSetInvisibleMode: (Boolean) -> Unit,
    onSetNotificationPreviewMode: (Int) -> Unit,
    onSetNotificationsEnabled: (Boolean) -> Unit,
    onSetDefaultDisappearing: (Long) -> Unit,
    onClearAttachmentCache: () -> Unit,
    onWipeAllData: () -> Unit,
    onSearchMessages: suspend (String) -> List<SearchHit>,
    onRecordRecentSearch: (String) -> Unit,
    onClearRecentSearches: () -> Unit
) {
    val colors = MaterialTheme.miso
    val scope = rememberCoroutineScope()
    val haptic = LocalHapticFeedback.current
    val hapticsOn = LocalHapticsEnabled.current

    val pagerState = rememberPagerState(
        initialPage = selectedTab.ordinal,
        pageCount = { MainTab.entries.size }
    )
    var drawerOpen by remember { mutableStateOf(false) }
    var searchOpen by remember { mutableStateOf(false) }
    var newChatSheetOpen by remember { mutableStateOf(false) }
    var overflowOpen by remember { mutableStateOf(false) }
    var pillCollapsed by remember { mutableStateOf(false) }
    var subView by remember { mutableStateOf(SubView.NONE) }
    var selectedContactIds by remember { mutableStateOf<Set<String>>(emptySet()) }
    var contextContact by remember { mutableStateOf<ContactInfo?>(null) }
    var confirmClearTarget by remember { mutableStateOf<ContactInfo?>(null) }
    var confirmBlockTarget by remember { mutableStateOf<ContactInfo?>(null) }
    var confirmDeleteTargets by remember { mutableStateOf<List<ContactInfo>>(emptyList()) }
    var verifyDialogData by remember { mutableStateOf<Pair<ContactInfo, String>?>(null) }
    var quickBackupDialog by remember { mutableStateOf(false) }
    var relayConfigDialogOpen by remember { mutableStateOf(false) }

    LaunchedEffect(selectedTab) {
        if (pagerState.currentPage != selectedTab.ordinal) {
            pagerState.animateScrollToPage(selectedTab.ordinal)
        }
        pillCollapsed = false
    }
    LaunchedEffect(pagerState.settledPage) {
        val pageTab = MainTab.entries[pagerState.settledPage]
        if (pageTab != selectedTab) {
            onSelectTab(pageTab)
        }
        pillCollapsed = false
    }

    BackHandler(enabled = selectedContactIds.isNotEmpty() || subView != SubView.NONE) {
        when {
            selectedContactIds.isNotEmpty() -> selectedContactIds = emptySet()
            subView != SubView.NONE -> subView = SubView.NONE
        }
    }

    val scrollBehavior = TopAppBarDefaults.exitUntilCollapsedScrollBehavior()
    val pillScrollConnection = remember {
        object : NestedScrollConnection {
            override fun onPreScroll(available: Offset, source: NestedScrollSource): Offset {
                if (available.y < -14f) {
                    pillCollapsed = true
                } else if (available.y > 14f) {
                    pillCollapsed = false
                }
                return Offset.Zero
            }
        }
    }

    val unreadTotal = remember(state.contacts) {
        state.contacts.filter { !it.blocked && !it.archived }.sumOf { it.unread.toInt() }
    }
    val archivedContacts = remember(state.contacts) {
        state.contacts.filter { it.archived && !it.blocked }
    }
    val blockedContacts = remember(state.contacts) {
        state.contacts.filter { it.blocked }
    }

    PushOverDrawerContainer(
        isOpen = drawerOpen,
        state = state,
        onClose = { drawerOpen = false },
        onToggleDiscovery = onToggleDiscovery,
        onShowMyInvite = onShowMyInvite,
        onAddInvite = onAddInvite,
        onOpenArchived = { subView = SubView.ARCHIVED },
        onOpenBlocked = { subView = SubView.BLOCKED },
        onOpenAppearance = { subView = SubView.APPEARANCE },
        onOpenPrivacyCenter = { subView = SubView.PRIVACY_CENTER },
        onOpenBackupSettings = {
            subView = SubView.NONE
            onSelectTab(MainTab.SETTINGS)
        },
        onOpenSettings = {
            subView = SubView.NONE
            onSelectTab(MainTab.SETTINGS)
        }
    ) {
        Box(modifier = Modifier.fillMaxSize()) {
            AnimatedContent(
                targetState = subView,
                transitionSpec = {
                    if (targetState != SubView.NONE && initialState == SubView.NONE) {
                        (slideInHorizontally { it / 5 } + fadeIn(tween(180))) togetherWith
                            (slideOutHorizontally { -it / 8 } + fadeOut(tween(140)))
                    } else if (targetState == SubView.NONE && initialState != SubView.NONE) {
                        (slideInHorizontally { -it / 8 } + fadeIn(tween(180))) togetherWith
                            (slideOutHorizontally { it / 5 } + fadeOut(tween(140)))
                    } else {
                        fadeIn(tween(160)) togetherWith fadeOut(tween(120))
                    }
                },
                label = "subViewTransition"
            ) { currentSub ->
                when (currentSub) {
                    SubView.APPEARANCE -> {
                        AppearanceScreen(
                            themeMode = ThemeMode.fromCode(state.prefs.themeMode.toInt()),
                            accentColorArgb = state.prefs.accentColorArgb.toInt(),
                            messageTextScale = MessageTextScale.fromCode(state.prefs.messageTextScale.toInt()),
                            hapticsEnabled = state.prefs.hapticsEnabled,
                            reducedMotion = state.prefs.reducedMotion,
                            onBack = { subView = SubView.NONE },
                            onUpdateThemeMode = onUpdateThemeMode,
                            onUpdateAccentColor = onUpdateAccentColor,
                            onUpdateMessageTextScale = onUpdateMessageTextScale,
                            onUpdateHapticsEnabled = onSetHapticsEnabled,
                            onUpdateReducedMotion = onSetReducedMotion
                        )
                    }

                    SubView.PRIVACY_CENTER -> {
                        PrivacyCenterScreen(
                            state = state,
                            onBack = { subView = SubView.NONE },
                            onManualLock = onManualLock,
                            onExportBackup = { quickBackupDialog = true },
                            onVerifyContacts = {
                                subView = SubView.NONE
                                onSelectTab(MainTab.SETTINGS)
                            }
                        )
                    }

                    SubView.ARCHIVED -> {
                        SecondaryContactsScreen(
                            title = "Archived chats",
                            emptyTitle = "No archived conversations",
                            emptySubtitle = "Swipe left or long-press any conversation in Chats to archive it out of your inbox.",
                            contacts = archivedContacts,
                            connectedIds = state.connectedPeers.mapNotNull { it.contactIdHex }.toSet(),
                            primaryActionLabel = "Unarchive",
                            onBack = { subView = SubView.NONE },
                            onOpenChat = { id -> onOpenChat(id, null) },
                            onPrimaryAction = { c -> onSetContactArchived(c.idHex, false) },
                            onLongPressContact = { c -> contextContact = c }
                        )
                    }

                    SubView.BLOCKED -> {
                        SecondaryContactsScreen(
                            title = "Blocked contacts",
                            emptyTitle = "No blocked contacts",
                            emptySubtitle = "Blocked contacts cannot message you and their packets are silently dropped.",
                            contacts = blockedContacts,
                            connectedIds = emptySet(),
                            primaryActionLabel = "Unblock",
                            onBack = { subView = SubView.NONE },
                            onOpenChat = {},
                            onPrimaryAction = { c -> onSetContactBlocked(c.idHex, false) },
                            onLongPressContact = {}
                        )
                    }

                    SubView.NONE -> {
                        Box(modifier = Modifier.fillMaxSize()) {
                            Scaffold(
                                modifier = Modifier
                                    .fillMaxSize()
                                    .nestedScroll(scrollBehavior.nestedScrollConnection)
                                    .nestedScroll(pillScrollConnection),
                                containerColor = colors.background,
                                topBar = {
                                    if (selectedContactIds.isNotEmpty()) {
                                        val selectedContacts = state.contacts.filter { it.idHex in selectedContactIds }
                                        val allPinned = selectedContacts.isNotEmpty() && selectedContacts.all { it.pinned }
                                        val allMuted = selectedContacts.isNotEmpty() && selectedContacts.all { it.muted }
                                        TopAppBar(
                                            colors = TopAppBarDefaults.topAppBarColors(
                                                containerColor = colors.surface,
                                                titleContentColor = colors.textPrimary,
                                                navigationIconContentColor = colors.textPrimary,
                                                actionIconContentColor = colors.textPrimary
                                            ),
                                            navigationIcon = {
                                                IconButton(onClick = { selectedContactIds = emptySet() }) {
                                                    Icon(Icons.Outlined.Close, contentDescription = "Clear selection")
                                                }
                                            },
                                            title = {
                                                Text(
                                                    text = "${selectedContactIds.size} selected",
                                                    style = MaterialTheme.typography.titleLarge
                                                )
                                            },
                                            actions = {
                                                IconButton(onClick = {
                                                    selectedContactIds.forEach { onSetContactPinned(it, !allPinned) }
                                                    selectedContactIds = emptySet()
                                                }) {
                                                    Icon(
                                                        Icons.Outlined.PushPin,
                                                        contentDescription = if (allPinned) "Unpin" else "Pin"
                                                    )
                                                }
                                                IconButton(onClick = {
                                                    selectedContactIds.forEach { onSetContactMuted(it, !allMuted) }
                                                    selectedContactIds = emptySet()
                                                }) {
                                                    Icon(
                                                        if (allMuted) Icons.Outlined.NotificationsNone else Icons.Outlined.NotificationsOff,
                                                        contentDescription = if (allMuted) "Unmute" else "Mute"
                                                    )
                                                }
                                                IconButton(onClick = {
                                                    selectedContactIds.forEach { onSetContactArchived(it, true) }
                                                    selectedContactIds = emptySet()
                                                }) {
                                                    Icon(Icons.Outlined.Archive, contentDescription = "Archive")
                                                }
                                                IconButton(onClick = {
                                                    confirmDeleteTargets = selectedContacts
                                                }) {
                                                    Icon(
                                                        Icons.Outlined.DeleteOutline,
                                                        contentDescription = "Delete",
                                                        tint = colors.destructive
                                                    )
                                                }
                                            }
                                        )
                                    } else {
                                        LargeTopAppBar(
                                            scrollBehavior = scrollBehavior,
                                            colors = TopAppBarDefaults.largeTopAppBarColors(
                                                containerColor = colors.background,
                                                scrolledContainerColor = colors.surface,
                                                titleContentColor = colors.textPrimary,
                                                navigationIconContentColor = colors.textPrimary,
                                                actionIconContentColor = colors.textPrimary
                                            ),
                                            navigationIcon = {
                                                IconButton(onClick = { drawerOpen = true }) {
                                                    Icon(Icons.Outlined.Menu, contentDescription = "Open menu")
                                                }
                                            },
                                            title = {
                                                Text(
                                                    text = selectedTab.title,
                                                    maxLines = 1,
                                                    overflow = TextOverflow.Ellipsis
                                                )
                                            },
                                            actions = {
                                                when (selectedTab) {
                                                    MainTab.CHATS -> {
                                                        IconButton(onClick = { newChatSheetOpen = true }) {
                                                            Icon(Icons.Outlined.Add, contentDescription = "New conversation")
                                                        }
                                                        Box {
                                                            IconButton(onClick = { overflowOpen = true }) {
                                                                Icon(Icons.Outlined.MoreVert, contentDescription = "More options")
                                                            }
                                                            DropdownMenu(
                                                                expanded = overflowOpen,
                                                                onDismissRequest = { overflowOpen = false },
                                                                containerColor = colors.surfaceElevated
                                                            ) {
                                                                DropdownMenuItem(
                                                                    text = { Text("New conversation") },
                                                                    leadingIcon = { Icon(Icons.Outlined.Add, null, modifier = Modifier.size(19.dp)) },
                                                                    onClick = {
                                                                        overflowOpen = false
                                                                        newChatSheetOpen = true
                                                                    }
                                                                )
                                                                DropdownMenuItem(
                                                                    text = { Text("Search") },
                                                                    leadingIcon = { Icon(Icons.Outlined.Search, null, modifier = Modifier.size(19.dp)) },
                                                                    onClick = {
                                                                        overflowOpen = false
                                                                        searchOpen = true
                                                                    }
                                                                )
                                                                val selectable = state.contacts.firstOrNull { !it.blocked && !it.archived }
                                                                if (selectable != null) {
                                                                    DropdownMenuItem(
                                                                        text = { Text("Select conversations") },
                                                                        leadingIcon = { Icon(Icons.Outlined.Checklist, null, modifier = Modifier.size(19.dp)) },
                                                                        onClick = {
                                                                            overflowOpen = false
                                                                            selectedContactIds = setOf(selectable.idHex)
                                                                        }
                                                                    )
                                                                }
                                                                DropdownMenuItem(
                                                                    text = {
                                                                        Text(
                                                                            if (archivedContacts.isNotEmpty()) {
                                                                                "Archived (${archivedContacts.size})"
                                                                            } else {
                                                                                "Archived chats"
                                                                            }
                                                                        )
                                                                    },
                                                                    leadingIcon = { Icon(Icons.Outlined.Archive, null, modifier = Modifier.size(19.dp)) },
                                                                    onClick = {
                                                                        overflowOpen = false
                                                                        subView = SubView.ARCHIVED
                                                                    }
                                                                )
                                                                DropdownMenuItem(
                                                                    text = { Text("Appearance") },
                                                                    leadingIcon = { Icon(Icons.Outlined.Palette, null, modifier = Modifier.size(19.dp)) },
                                                                    onClick = {
                                                                        overflowOpen = false
                                                                        subView = SubView.APPEARANCE
                                                                    }
                                                                )
                                                                DropdownMenuItem(
                                                                    text = { Text("My QR invitation") },
                                                                    leadingIcon = { Icon(Icons.Outlined.QrCode2, null, modifier = Modifier.size(19.dp)) },
                                                                    onClick = {
                                                                        overflowOpen = false
                                                                        onShowMyInvite()
                                                                    }
                                                                )
                                                            }
                                                        }
                                                    }

                                                    MainTab.NEARBY -> {
                                                        IconButton(onClick = onShowMyInvite) {
                                                            Icon(Icons.Outlined.QrCode2, contentDescription = "My QR code")
                                                        }
                                                        Box {
                                                            IconButton(onClick = { overflowOpen = true }) {
                                                                Icon(Icons.Outlined.MoreVert, contentDescription = "Nearby options")
                                                            }
                                                            DropdownMenu(
                                                                expanded = overflowOpen,
                                                                onDismissRequest = { overflowOpen = false },
                                                                containerColor = colors.surfaceElevated
                                                            ) {
                                                                DropdownMenuItem(
                                                                    text = { Text(if (state.discoveryActive) "Pause discovery" else "Start discovery") },
                                                                    leadingIcon = { Icon(Icons.Outlined.Radar, null, modifier = Modifier.size(19.dp)) },
                                                                    onClick = {
                                                                        overflowOpen = false
                                                                        onToggleDiscovery(!state.discoveryActive)
                                                                    }
                                                                )
                                                                DropdownMenuItem(
                                                                    text = { Text("Scan or add QR") },
                                                                    leadingIcon = { Icon(Icons.Outlined.QrCodeScanner, null, modifier = Modifier.size(19.dp)) },
                                                                    onClick = {
                                                                        overflowOpen = false
                                                                        onAddInvite()
                                                                    }
                                                                )
                                                                DropdownMenuItem(
                                                                    text = { Text("Blocked contacts") },
                                                                    leadingIcon = { Icon(Icons.Outlined.Block, null, modifier = Modifier.size(19.dp)) },
                                                                    onClick = {
                                                                        overflowOpen = false
                                                                        subView = SubView.BLOCKED
                                                                    }
                                                                )
                                                            }
                                                        }
                                                    }

                                                    MainTab.SETTINGS -> {
                                                        IconButton(onClick = { subView = SubView.PRIVACY_CENTER }) {
                                                            Icon(Icons.Outlined.Shield, contentDescription = "Privacy Center")
                                                        }
                                                        IconButton(onClick = onShowMyInvite) {
                                                            Icon(Icons.Outlined.QrCode2, contentDescription = "My QR code")
                                                        }
                                                    }
                                                }
                                            }
                                        )
                                    }
                                }
                            ) { innerPadding ->
                                Column(
                                    modifier = Modifier
                                        .fillMaxSize()
                                        .padding(innerPadding)
                                ) {
                                    AnimatedVisibility(
                                        visible = state.errorMessage != null || state.statusMessage != null,
                                        enter = fadeIn() + slideInVertically { -it / 2 },
                                        exit = fadeOut() + slideOutVertically { -it / 2 }
                                    ) {
                                        val err = state.errorMessage
                                        val msg = err ?: state.statusMessage.orEmpty()
                                        NoticeStrip(text = msg, isError = err != null)
                                    }

                                    HorizontalPager(
                                        state = pagerState,
                                        userScrollEnabled = !drawerOpen && !searchOpen && selectedContactIds.isEmpty(),
                                        modifier = Modifier
                                            .weight(1f)
                                            .fillMaxWidth()
                                    ) { page ->
                                        when (MainTab.entries[page]) {
                                            MainTab.CHATS -> ChatsTabContent(
                                                state = state,
                                                selectedIds = selectedContactIds,
                                                archivedCount = archivedContacts.size,
                                                onAtTopChanged = { atTop ->
                                                    if (atTop) pillCollapsed = false
                                                },
                                                onOpenChat = { id ->
                                                    if (selectedContactIds.isNotEmpty()) {
                                                        selectedContactIds = if (id in selectedContactIds) {
                                                            selectedContactIds - id
                                                        } else {
                                                            selectedContactIds + id
                                                        }
                                                    } else {
                                                        onOpenChat(id, null)
                                                    }
                                                },
                                                onLongPressContact = { contact ->
                                                    haptic.performIfEnabled(hapticsOn, HapticFeedbackType.LongPress)
                                                    if (selectedContactIds.isNotEmpty()) {
                                                        selectedContactIds = selectedContactIds + contact.idHex
                                                    } else {
                                                        contextContact = contact
                                                    }
                                                },
                                                onSwipeArchive = { contact ->
                                                    haptic.performIfEnabled(hapticsOn, HapticFeedbackType.TextHandleMove)
                                                    onSetContactArchived(contact.idHex, true)
                                                },
                                                onSwipePin = { contact ->
                                                    haptic.performIfEnabled(hapticsOn, HapticFeedbackType.TextHandleMove)
                                                    onSetContactPinned(contact.idHex, !contact.pinned)
                                                },
                                                onOpenArchived = { subView = SubView.ARCHIVED },
                                                onGoToNearby = { onSelectTab(MainTab.NEARBY) },
                                                onAddInvite = onAddInvite,
                                                onToggleDiscovery = onToggleDiscovery,
                                                onSetTransportMode = onSetTransportMode,
                                                onConfigureRelay = { relayConfigDialogOpen = true },
                                                onReconnectRelay = onReconnectRelay
                                            )

                                            MainTab.NEARBY -> NearbyScreen(
                                                state = state,
                                                onToggleDiscovery = onToggleDiscovery,
                                                onSetDiscoverable = onSetDiscoverable,
                                                onConnectDiscovered = onConnectDiscovered,
                                                onDisconnectPeer = onDisconnectPeer,
                                                onStartChatWithPeer = onStartChatWithPeer,
                                                onBlockPeer = onBlockPeer,
                                                onVerifyContact = onVerifyContact,
                                                onSetContactVerified = onSetContactVerified,
                                                onAddInvite = onAddInvite,
                                                onShowMyInvite = onShowMyInvite
                                            )

                                            MainTab.SETTINGS -> SettingsScreen(
                                                state = state,
                                                onOpenAppearance = { subView = SubView.APPEARANCE },
                                                onOpenPrivacyCenter = { subView = SubView.PRIVACY_CENTER },
                                                onSetTransportMode = onSetTransportMode,
                                                onSetAutoFallbackNearby = onSetAutoFallbackNearby,
                                                onSetRelayUrl = onSetRelayUrl,
                                                onReconnectRelay = onReconnectRelay,
                                                onToggleDiscovery = onToggleDiscovery,
                                                onSetDiscoverable = onSetDiscoverable,
                                                onSetInvisibleMode = onSetInvisibleMode,
                                                onUpdateNickname = onUpdateNickname,
                                                onShowMyInvite = onShowMyInvite,
                                                onAddInvite = onAddInvite,
                                                onRequestExportBackup = onRequestExportBackup,
                                                onRequestRestoreBackup = onRequestRestoreBackup,
                                                onVerifyContact = onVerifyContact,
                                                onSetContactVerified = onSetContactVerified,
                                                onOpenBlockedContacts = { subView = SubView.BLOCKED },
                                                onUpdateThemeMode = onUpdateThemeMode,
                                                onSetAppLockEnabled = onSetAppLockEnabled,
                                                onSetAppLockTimeoutSecs = onSetAppLockTimeoutSecs,
                                                onManualLock = onManualLock,
                                                onSetScreenshotProtection = onSetScreenshotProtection,
                                                onSetNotificationPreviewMode = onSetNotificationPreviewMode,
                                                onSetNotificationsEnabled = onSetNotificationsEnabled,
                                                onSetDefaultDisappearing = onSetDefaultDisappearing,
                                                onClearAttachmentCache = onClearAttachmentCache,
                                                onWipeAllData = onWipeAllData
                                            )
                                        }
                                    }
                                }
                            }

                            AnimatedVisibility(
                                visible = selectedContactIds.isEmpty() && !searchOpen,
                                enter = fadeIn() + slideInVertically { it / 2 },
                                exit = fadeOut() + slideOutVertically { it / 2 },
                                modifier = Modifier.align(Alignment.BottomCenter)
                            ) {
                                FloatingNavigationDock(
                                    selectedTab = selectedTab,
                                    collapsed = pillCollapsed,
                                    unreadTotal = unreadTotal,
                                    connectedPeerCount = state.connectedPeers.size,
                                    discoveryActive = state.discoveryActive && state.bluetoothEnabled,
                                    showSearchTrigger = selectedTab != MainTab.SETTINGS,
                                    onSelectTab = onSelectTab,
                                    onExpandPill = { pillCollapsed = false },
                                    onOpenSearch = { searchOpen = true }
                                )
                            }
                        }
                    }
                }
            }

            AnimatedVisibility(
                visible = searchOpen,
                enter = fadeIn(tween(150)),
                exit = fadeOut(tween(120))
            ) {
                BottomSearchSheetOverlay(
                    contacts = state.contacts,
                    connectedPeers = state.connectedPeers,
                    recentSearches = state.recentSearches,
                    onSearchMessages = onSearchMessages,
                    onRecordRecentSearch = onRecordRecentSearch,
                    onClearRecentSearches = onClearRecentSearches,
                    onOpenChat = onOpenChat,
                    onStartChatWithPeer = onStartChatWithPeer,
                    onDismiss = { searchOpen = false }
                )
            }
        }
    }

    if (quickBackupDialog) {
        PassphraseDialog(
            title = "Encrypt backup",
            description = "Choose a strong passphrase (at least 10 characters). MISO has no account recovery, so you need both this file and passphrase to restore.",
            confirmLabel = "Choose location",
            requireConfirmation = true,
            onConfirm = { pass ->
                quickBackupDialog = false
                onRequestExportBackup(pass)
            },
            onDismiss = { quickBackupDialog = false }
        )
    }

    if (relayConfigDialogOpen) {
        RelayServerDialog(
            currentUrl = state.transportStatus.relayUrl,
            onSave = { url ->
                relayConfigDialogOpen = false
                onSetRelayUrl(url)
            },
            onDismiss = { relayConfigDialogOpen = false }
        )
    }

    if (newChatSheetOpen) {
        ModalBottomSheet(
            onDismissRequest = { newChatSheetOpen = false },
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
                    text = "New conversation",
                    style = MaterialTheme.typography.titleLarge,
                    color = colors.textPrimary,
                    modifier = Modifier.padding(horizontal = 20.dp, vertical = 8.dp)
                )
                MisoSheetActionRow(
                    icon = Icons.Outlined.Radar,
                    label = "Find someone nearby",
                    subtitle = "Connect directly over Bluetooth with no internet",
                    onClick = {
                        newChatSheetOpen = false
                        onSelectTab(MainTab.NEARBY)
                    }
                )
                MisoSheetActionRow(
                    icon = Icons.Outlined.QrCodeScanner,
                    label = "Scan or paste QR invitation",
                    subtitle = "Add a verified contact in person",
                    onClick = {
                        newChatSheetOpen = false
                        onAddInvite()
                    }
                )
                MisoSheetActionRow(
                    icon = Icons.Outlined.QrCode2,
                    label = "Share my QR invitation",
                    subtitle = "Let someone scan your code to connect",
                    onClick = {
                        newChatSheetOpen = false
                        onShowMyInvite()
                    }
                )
            }
        }
    }

    val activeCtx = contextContact
    if (activeCtx != null) {
        val displayName = activeCtx.nickname.ifBlank { "MISO ${activeCtx.idHex.take(8)}" }
        ModalBottomSheet(
            onDismissRequest = { contextContact = null },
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
                    MisoAvatar(label = displayName, size = 38.dp)
                    Spacer(modifier = Modifier.width(12.dp))
                    Column {
                        Text(displayName, style = MaterialTheme.typography.titleMedium, color = colors.textPrimary)
                        Text(
                            if (activeCtx.verified) "Verified identity" else "Unverified identity",
                            style = MaterialTheme.typography.bodySmall,
                            color = if (activeCtx.verified) colors.positive else colors.textSecondary
                        )
                    }
                }
                MisoHairline(modifier = Modifier.padding(vertical = 4.dp))

                if (!activeCtx.archived) {
                    MisoSheetActionRow(
                        icon = Icons.Outlined.PushPin,
                        label = if (activeCtx.pinned) "Unpin conversation" else "Pin to top",
                        onClick = {
                            contextContact = null
                            onSetContactPinned(activeCtx.idHex, !activeCtx.pinned)
                        }
                    )
                }
                MisoSheetActionRow(
                    icon = if (activeCtx.muted) Icons.Outlined.NotificationsNone else Icons.Outlined.NotificationsOff,
                    label = if (activeCtx.muted) "Unmute notifications" else "Mute notifications",
                    onClick = {
                        contextContact = null
                        onSetContactMuted(activeCtx.idHex, !activeCtx.muted)
                    }
                )
                MisoSheetActionRow(
                    icon = if (activeCtx.archived) Icons.Outlined.Unarchive else Icons.Outlined.Archive,
                    label = if (activeCtx.archived) "Unarchive conversation" else "Archive conversation",
                    onClick = {
                        contextContact = null
                        onSetContactArchived(activeCtx.idHex, !activeCtx.archived)
                    }
                )
                MisoSheetActionRow(
                    icon = Icons.Outlined.VerifiedUser,
                    label = "Verify identity",
                    onClick = {
                        contextContact = null
                        scope.launch {
                            val digits = onVerifyContact(activeCtx.idHex)
                            if (digits != null) {
                                verifyDialogData = activeCtx to digits
                            }
                        }
                    }
                )
                if (!activeCtx.archived) {
                    MisoSheetActionRow(
                        icon = Icons.Outlined.Checklist,
                        label = "Select multiple",
                        onClick = {
                            contextContact = null
                            selectedContactIds = setOf(activeCtx.idHex)
                        }
                    )
                }
                MisoHairline(modifier = Modifier.padding(vertical = 4.dp))
                MisoSheetActionRow(
                    icon = Icons.Outlined.DeleteSweep,
                    label = "Clear message history",
                    onClick = {
                        contextContact = null
                        confirmClearTarget = activeCtx
                    }
                )
                MisoSheetActionRow(
                    icon = Icons.Outlined.Block,
                    label = "Block contact",
                    destructive = true,
                    onClick = {
                        contextContact = null
                        confirmBlockTarget = activeCtx
                    }
                )
                MisoSheetActionRow(
                    icon = Icons.Outlined.DeleteOutline,
                    label = "Delete conversation",
                    destructive = true,
                    onClick = {
                        contextContact = null
                        confirmDeleteTargets = listOf(activeCtx)
                    }
                )
            }
        }
    }

    val verifyPair = verifyDialogData
    if (verifyPair != null) {
        val (contact, digits) = verifyPair
        SafetyNumberDialog(
            contactName = contact.nickname.ifBlank { "MISO ${contact.idHex.take(8)}" },
            digits = digits,
            verified = contact.verified,
            onToggleVerified = { newVerified ->
                onSetContactVerified(contact.idHex, newVerified)
                verifyDialogData = null
            },
            onDismiss = { verifyDialogData = null }
        )
    }

    val clearTarget = confirmClearTarget
    if (clearTarget != null) {
        val name = clearTarget.nickname.ifBlank { "MISO ${clearTarget.idHex.take(8)}" }
        AlertDialog(
            onDismissRequest = { confirmClearTarget = null },
            containerColor = colors.surface,
            title = { Text("Clear history with $name?") },
            text = {
                Text(
                    "All locally stored messages in this conversation will be deleted. The contact and encryption session will remain.",
                    color = colors.textSecondary
                )
            },
            confirmButton = {
                Button(
                    onClick = {
                        confirmClearTarget = null
                        onClearConversation(clearTarget.idHex)
                    },
                    colors = ButtonDefaults.buttonColors(containerColor = colors.destructive)
                ) { Text("Clear history") }
            },
            dismissButton = {
                TextButton(onClick = { confirmClearTarget = null }) { Text("Cancel") }
            }
        )
    }

    val blockTarget = confirmBlockTarget
    if (blockTarget != null) {
        val name = blockTarget.nickname.ifBlank { "MISO ${blockTarget.idHex.take(8)}" }
        AlertDialog(
            onDismissRequest = { confirmBlockTarget = null },
            containerColor = colors.surface,
            title = { Text("Block $name?") },
            text = {
                Text(
                    "You will no longer receive messages from $name and they will be hidden from your inbox. You can unblock them in Settings.",
                    color = colors.textSecondary
                )
            },
            confirmButton = {
                Button(
                    onClick = {
                        confirmBlockTarget = null
                        onSetContactBlocked(blockTarget.idHex, true)
                    },
                    colors = ButtonDefaults.buttonColors(containerColor = colors.destructive)
                ) { Text("Block") }
            },
            dismissButton = {
                TextButton(onClick = { confirmBlockTarget = null }) { Text("Cancel") }
            }
        )
    }

    if (confirmDeleteTargets.isNotEmpty()) {
        val count = confirmDeleteTargets.size
        val title = if (count == 1) {
            val n = confirmDeleteTargets.first().nickname.ifBlank { "this contact" }
            "Delete conversation with $n?"
        } else {
            "Delete $count conversations?"
        }
        AlertDialog(
            onDismissRequest = { confirmDeleteTargets = emptyList() },
            containerColor = colors.surface,
            title = { Text(title) },
            text = {
                Text(
                    "This permanently removes the selected contact(s) and all locally stored messages from this device.",
                    color = colors.textSecondary
                )
            },
            confirmButton = {
                Button(
                    onClick = {
                        val targets = confirmDeleteTargets
                        confirmDeleteTargets = emptyList()
                        selectedContactIds = emptySet()
                        targets.forEach { onDeleteContact(it.idHex) }
                    },
                    colors = ButtonDefaults.buttonColors(containerColor = colors.destructive)
                ) { Text("Delete") }
            },
            dismissButton = {
                TextButton(onClick = { confirmDeleteTargets = emptyList() }) { Text("Cancel") }
            }
        )
    }
}

@Composable
private fun NoticeStrip(text: String, isError: Boolean) {
    val colors = MaterialTheme.miso
    Surface(
        color = if (isError) colors.destructiveSurface else colors.accentSurface,
        modifier = Modifier
            .fillMaxWidth()
            .padding(horizontal = 16.dp, vertical = 6.dp),
        shape = RoundedCornerShape(12.dp),
        border = BorderStroke(
            0.75.dp,
            if (isError) colors.destructive.copy(alpha = 0.25f) else colors.accent.copy(alpha = 0.22f)
        )
    ) {
        Text(
            text = text,
            style = MaterialTheme.typography.bodySmall,
            color = if (isError) colors.destructive else colors.onAccentSurface,
            modifier = Modifier.padding(horizontal = 14.dp, vertical = 10.dp)
        )
    }
}

@OptIn(ExperimentalMaterial3Api::class)
@Composable
private fun ChatsTabContent(
    state: MisoUiState,
    selectedIds: Set<String>,
    archivedCount: Int,
    onAtTopChanged: (Boolean) -> Unit,
    onOpenChat: (String) -> Unit,
    onLongPressContact: (ContactInfo) -> Unit,
    onSwipeArchive: (ContactInfo) -> Unit,
    onSwipePin: (ContactInfo) -> Unit,
    onOpenArchived: () -> Unit,
    onGoToNearby: () -> Unit,
    onAddInvite: () -> Unit,
    onToggleDiscovery: (Boolean) -> Unit,
    onSetTransportMode: (Int) -> Unit,
    onConfigureRelay: () -> Unit,
    onReconnectRelay: () -> Unit
) {
    val colors = MaterialTheme.miso
    val listState = rememberLazyListState()
    var activeFilter by remember { mutableStateOf(ChatFilter.ALL) }

    val isAtTop by remember {
        derivedStateOf {
            listState.firstVisibleItemIndex == 0 && listState.firstVisibleItemScrollOffset < 10
        }
    }
    LaunchedEffect(isAtTop) {
        onAtTopChanged(isAtTop)
    }

    val connectedIds = remember(state.connectedPeers) {
        state.connectedPeers.mapNotNull { it.contactIdHex }.toSet()
    }
    val allActiveContacts = remember(state.contacts) {
        state.contacts.filter { !it.blocked && !it.archived }
    }
    val filteredContacts = remember(allActiveContacts, activeFilter, connectedIds) {
        when (activeFilter) {
            ChatFilter.ALL -> allActiveContacts
            ChatFilter.UNREAD -> allActiveContacts.filter { it.unread > 0u }
            ChatFilter.NEARBY -> allActiveContacts.filter { it.idHex in connectedIds }
        }
    }

    if (allActiveContacts.isEmpty()) {
        Column(
            modifier = Modifier
                .fillMaxSize()
                .padding(horizontal = 20.dp)
                .padding(bottom = 112.dp),
            horizontalAlignment = Alignment.CenterHorizontally
        ) {
            Spacer(modifier = Modifier.height(6.dp))
            TransportModeCard(
                state = state,
                onSelectMode = onSetTransportMode,
                onConfigureRelay = onConfigureRelay,
                onReconnectRelay = onReconnectRelay,
                onToggleDiscovery = onToggleDiscovery
            )

            Column(
                modifier = Modifier
                    .weight(1f)
                    .padding(horizontal = 8.dp),
                verticalArrangement = Arrangement.Center,
                horizontalAlignment = Alignment.CenterHorizontally
            ) {
                EmptyChatsIllustration(modifier = Modifier.size(104.dp))

                Spacer(modifier = Modifier.height(16.dp))

                Text(
                    text = "No conversations yet",
                    style = MaterialTheme.typography.headlineMedium,
                    color = colors.textPrimary,
                    textAlign = TextAlign.Center
                )
                Spacer(modifier = Modifier.height(8.dp))
                Text(
                    text = "Add a contact with a QR invite to message over the internet globally, or connect directly with a nearby MISO device over Bluetooth.",
                    style = MaterialTheme.typography.bodyMedium,
                    color = colors.textSecondary,
                    textAlign = TextAlign.Center
                )

                Spacer(modifier = Modifier.height(22.dp))

                Row(horizontalArrangement = Arrangement.spacedBy(10.dp)) {
                    Button(
                        onClick = onAddInvite,
                        shape = RoundedCornerShape(14.dp),
                        colors = ButtonDefaults.buttonColors(
                            containerColor = colors.accent,
                            contentColor = colors.onAccent
                        )
                    ) {
                        Text("Add by QR")
                    }
                    OutlinedButton(
                        onClick = onGoToNearby,
                        shape = RoundedCornerShape(14.dp),
                        border = BorderStroke(0.75.dp, colors.border)
                    ) {
                        Text("Find nearby", color = colors.textPrimary)
                    }
                }

                if (archivedCount > 0) {
                    Spacer(modifier = Modifier.height(18.dp))
                    TextButton(onClick = onOpenArchived) {
                        Icon(
                            Icons.Outlined.Archive,
                            contentDescription = null,
                            tint = colors.textSecondary,
                            modifier = Modifier.size(16.dp)
                        )
                        Spacer(modifier = Modifier.width(6.dp))
                        Text(
                            text = "View archived ($archivedCount)",
                            color = colors.textSecondary
                        )
                    }
                }
            }
        }
        return
    }

    LazyColumn(
        state = listState,
        modifier = Modifier.fillMaxSize(),
        contentPadding = PaddingValues(bottom = 116.dp)
    ) {
        item(key = "connectivity_bar") {
            Column(
                modifier = Modifier
                    .fillMaxWidth()
                    .padding(horizontal = 16.dp, vertical = 6.dp),
                verticalArrangement = Arrangement.spacedBy(10.dp)
            ) {
                TransportModeCard(
                    state = state,
                    onSelectMode = onSetTransportMode,
                    onConfigureRelay = onConfigureRelay,
                    onReconnectRelay = onReconnectRelay,
                    onToggleDiscovery = onToggleDiscovery
                )

                if (archivedCount > 0 || allActiveContacts.size >= 2) {
                    Row(
                        modifier = Modifier
                            .fillMaxWidth()
                            .padding(horizontal = 4.dp),
                        verticalAlignment = Alignment.CenterVertically,
                        horizontalArrangement = Arrangement.SpaceBetween
                    ) {
                        if (allActiveContacts.size >= 2) {
                            Row(horizontalArrangement = Arrangement.spacedBy(8.dp)) {
                                ChatFilter.entries.forEach { filter ->
                                    val selected = activeFilter == filter
                                    val bg by animateColorAsState(
                                        targetValue = if (selected) colors.accentSurface else colors.surfaceSecondary,
                                        animationSpec = tween(160),
                                        label = "filterBg"
                                    )
                                    Surface(
                                        color = bg,
                                        shape = CircleShape,
                                        border = if (selected) BorderStroke(0.6.dp, colors.accent.copy(alpha = 0.25f)) else null,
                                        modifier = Modifier
                                            .clip(CircleShape)
                                            .clickable { activeFilter = filter }
                                    ) {
                                        Text(
                                            text = filter.label,
                                            style = MaterialTheme.typography.labelMedium,
                                            color = if (selected) colors.onAccentSurface else colors.textSecondary,
                                            modifier = Modifier.padding(horizontal = 12.dp, vertical = 6.dp)
                                        )
                                    }
                                }
                            }
                        } else {
                            Spacer(modifier = Modifier.width(1.dp))
                        }

                        if (archivedCount > 0) {
                            Row(
                                modifier = Modifier
                                    .clip(CircleShape)
                                    .clickable(onClick = onOpenArchived)
                                    .padding(horizontal = 10.dp, vertical = 5.dp),
                                verticalAlignment = Alignment.CenterVertically,
                                horizontalArrangement = Arrangement.spacedBy(5.dp)
                            ) {
                                Icon(
                                    Icons.Outlined.Archive,
                                    contentDescription = null,
                                    tint = colors.textSecondary,
                                    modifier = Modifier.size(14.dp)
                                )
                                Text(
                                    text = "Archived ($archivedCount)",
                                    style = MaterialTheme.typography.labelMedium,
                                    color = colors.textSecondary
                                )
                            }
                        }
                    }
                }
            }
        }

        if (filteredContacts.isEmpty()) {
            item(key = "filter_empty") {
                Box(
                    modifier = Modifier
                        .fillMaxWidth()
                        .padding(horizontal = 24.dp, vertical = 48.dp),
                    contentAlignment = Alignment.Center
                ) {
                    Text(
                        text = when (activeFilter) {
                            ChatFilter.UNREAD -> "All conversations are caught up."
                            ChatFilter.NEARBY -> "None of your contacts are currently linked over Bluetooth."
                            ChatFilter.ALL -> "No conversations."
                        },
                        style = MaterialTheme.typography.bodyMedium,
                        color = colors.textSecondary,
                        textAlign = TextAlign.Center
                    )
                }
            }
        }

        items(filteredContacts, key = { it.idHex }) { contact ->
            val dismissState = rememberSwipeToDismissBoxState(
                confirmValueChange = { target ->
                    when (target) {
                        SwipeToDismissBoxValue.EndToStart -> {
                            onSwipeArchive(contact)
                            false
                        }
                        SwipeToDismissBoxValue.StartToEnd -> {
                            onSwipePin(contact)
                            false
                        }
                        SwipeToDismissBoxValue.Settled -> false
                    }
                }
            )

            SwipeToDismissBox(
                state = dismissState,
                gesturesEnabled = selectedIds.isEmpty(),
                backgroundContent = {
                    val direction = dismissState.dismissDirection
                    val bgColor = when (direction) {
                        SwipeToDismissBoxValue.EndToStart -> colors.surfaceSecondary
                        SwipeToDismissBoxValue.StartToEnd -> colors.accentSurface
                        else -> colors.background
                    }
                    val align = if (direction == SwipeToDismissBoxValue.StartToEnd) {
                        Alignment.CenterStart
                    } else {
                        Alignment.CenterEnd
                    }
                    Box(
                        modifier = Modifier
                            .fillMaxSize()
                            .background(bgColor)
                            .padding(horizontal = 24.dp),
                        contentAlignment = align
                    ) {
                        if (direction == SwipeToDismissBoxValue.StartToEnd) {
                            Row(
                                verticalAlignment = Alignment.CenterVertically,
                                horizontalArrangement = Arrangement.spacedBy(8.dp)
                            ) {
                                Icon(
                                    Icons.Outlined.PushPin,
                                    contentDescription = if (contact.pinned) "Unpin" else "Pin",
                                    tint = colors.accent,
                                    modifier = Modifier.size(19.dp)
                                )
                                Text(
                                    text = if (contact.pinned) "Unpin" else "Pin",
                                    style = MaterialTheme.typography.labelLarge,
                                    color = colors.onAccentSurface
                                )
                            }
                        } else if (direction == SwipeToDismissBoxValue.EndToStart) {
                            Row(
                                verticalAlignment = Alignment.CenterVertically,
                                horizontalArrangement = Arrangement.spacedBy(8.dp)
                            ) {
                                Text(
                                    text = "Archive",
                                    style = MaterialTheme.typography.labelLarge,
                                    color = colors.textSecondary
                                )
                                Icon(
                                    Icons.Outlined.Archive,
                                    contentDescription = "Archive",
                                    tint = colors.textSecondary,
                                    modifier = Modifier.size(19.dp)
                                )
                            }
                        }
                    }
                }
            ) {
                ConversationRow(
                    contact = contact,
                    directlyConnected = contact.idHex in connectedIds || contact.nearbyConnected || contact.onlineInternet,
                    selected = contact.idHex in selectedIds,
                    onClick = { onOpenChat(contact.idHex) },
                    onLongClick = { onLongPressContact(contact) }
                )
            }
            MisoHairline(startIndent = 80.dp)
        }
    }
}

@OptIn(ExperimentalFoundationApi::class)
@Composable
private fun ConversationRow(
    contact: ContactInfo,
    directlyConnected: Boolean,
    selected: Boolean,
    onClick: () -> Unit,
    onLongClick: () -> Unit
) {
    val colors = MaterialTheme.miso
    val displayName = contact.nickname.ifBlank { "MISO ${contact.idHex.take(8)}" }
    val rowBg by animateColorAsState(
        targetValue = if (selected) colors.accentSurface.copy(alpha = 0.55f) else colors.background,
        animationSpec = tween(150),
        label = "convRowBg"
    )

    Row(
        modifier = Modifier
            .fillMaxWidth()
            .background(rowBg)
            .combinedClickable(
                onClick = onClick,
                onLongClick = onLongClick
            )
            .padding(horizontal = 20.dp, vertical = 13.dp),
        verticalAlignment = Alignment.CenterVertically
    ) {
        Box {
            MisoAvatar(
                label = displayName,
                size = 46.dp,
                isAccent = contact.unread > 0u,
                showConnectedDot = directlyConnected,
                selected = selected
            )
            if (selected) {
                Box(
                    modifier = Modifier
                        .size(46.dp)
                        .clip(CircleShape)
                        .background(colors.accent),
                    contentAlignment = Alignment.Center
                ) {
                    Icon(
                        Icons.Outlined.Check,
                        contentDescription = "Selected",
                        tint = colors.onAccent,
                        modifier = Modifier.size(20.dp)
                    )
                }
            }
        }

        Spacer(modifier = Modifier.width(14.dp))

        Column(modifier = Modifier.weight(1f)) {
            Row(
                verticalAlignment = Alignment.CenterVertically,
                modifier = Modifier.fillMaxWidth()
            ) {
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
                        imageVector = Icons.Outlined.VerifiedUser,
                        contentDescription = "Verified",
                        tint = colors.positive,
                        modifier = Modifier.size(14.dp)
                    )
                }
                if (contact.muted) {
                    Spacer(modifier = Modifier.width(5.dp))
                    Icon(
                        imageVector = Icons.Outlined.NotificationsOff,
                        contentDescription = "Muted",
                        tint = colors.textTertiary,
                        modifier = Modifier.size(14.dp)
                    )
                }
                Spacer(modifier = Modifier.weight(1f))
                if (contact.lastActivity > 0uL) {
                    Text(
                        text = formatTimestamp(contact.lastActivity.toLong()),
                        style = MaterialTheme.typography.bodySmall,
                        color = if (contact.unread > 0u) colors.accent else colors.textTertiary
                    )
                }
            }

            Spacer(modifier = Modifier.height(3.dp))

            Row(
                verticalAlignment = Alignment.CenterVertically,
                modifier = Modifier.fillMaxWidth()
            ) {
                Text(
                    text = contact.lastMessagePreview.ifBlank {
                        if (directlyConnected) "Connected over Bluetooth" else "Encrypted chat"
                    },
                    style = MaterialTheme.typography.bodyMedium,
                    color = if (contact.unread > 0u) colors.textPrimary else colors.textSecondary,
                    maxLines = 1,
                    overflow = TextOverflow.Ellipsis,
                    modifier = Modifier.weight(1f)
                )
                if (contact.pinned) {
                    Spacer(modifier = Modifier.width(8.dp))
                    Icon(
                        imageVector = Icons.Outlined.PushPin,
                        contentDescription = "Pinned",
                        tint = colors.textTertiary,
                        modifier = Modifier.size(14.dp)
                    )
                }
                if (contact.unread > 0u) {
                    Spacer(modifier = Modifier.width(8.dp))
                    Box(
                        modifier = Modifier
                            .clip(CircleShape)
                            .background(if (contact.muted) colors.surfaceSecondary else colors.accent)
                            .padding(horizontal = 7.dp, vertical = 2.dp),
                        contentAlignment = Alignment.Center
                    ) {
                        Text(
                            text = contact.unread.toString(),
                            style = MaterialTheme.typography.labelSmall,
                            color = if (contact.muted) colors.textSecondary else colors.onAccent
                        )
                    }
                }
            }
        }
    }
}

@OptIn(ExperimentalMaterial3Api::class)
@Composable
private fun SecondaryContactsScreen(
    title: String,
    emptyTitle: String,
    emptySubtitle: String,
    contacts: List<ContactInfo>,
    connectedIds: Set<String>,
    primaryActionLabel: String,
    onBack: () -> Unit,
    onOpenChat: (String) -> Unit,
    onPrimaryAction: (ContactInfo) -> Unit,
    onLongPressContact: (ContactInfo) -> Unit
) {
    val colors = MaterialTheme.miso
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
                title = { Text(title, style = MaterialTheme.typography.titleLarge) }
            )
        }
    ) { padding ->
        if (contacts.isEmpty()) {
            Box(
                modifier = Modifier
                    .fillMaxSize()
                    .padding(padding)
                    .padding(horizontal = 32.dp),
                contentAlignment = Alignment.Center
            ) {
                Column(
                    horizontalAlignment = Alignment.CenterHorizontally,
                    verticalArrangement = Arrangement.spacedBy(8.dp)
                ) {
                    Text(emptyTitle, style = MaterialTheme.typography.titleMedium, color = colors.textPrimary)
                    Text(
                        emptySubtitle,
                        style = MaterialTheme.typography.bodyMedium,
                        color = colors.textSecondary,
                        textAlign = TextAlign.Center
                    )
                }
            }
        } else {
            LazyColumn(
                modifier = Modifier
                    .fillMaxSize()
                    .padding(padding)
            ) {
                items(contacts, key = { it.idHex }) { contact ->
                    val name = contact.nickname.ifBlank { "MISO ${contact.idHex.take(8)}" }
                    Row(
                        modifier = Modifier
                            .fillMaxWidth()
                            .clickable { onOpenChat(contact.idHex) }
                            .padding(horizontal = 20.dp, vertical = 12.dp),
                        verticalAlignment = Alignment.CenterVertically
                    ) {
                        MisoAvatar(
                            label = name,
                            size = 42.dp,
                            showConnectedDot = contact.idHex in connectedIds
                        )
                        Spacer(modifier = Modifier.width(12.dp))
                        Column(modifier = Modifier.weight(1f)) {
                            Text(name, style = MaterialTheme.typography.titleMedium, color = colors.textPrimary)
                            Text(
                                text = contact.fingerprint.take(10).chunked(5).joinToString(" "),
                                style = MonoStyle.copy(fontSize = MaterialTheme.typography.bodySmall.fontSize),
                                color = colors.textSecondary
                            )
                        }
                        TextButton(onClick = { onPrimaryAction(contact) }) {
                            Text(primaryActionLabel, color = colors.accent)
                        }
                    }
                    MisoHairline(startIndent = 74.dp)
                }
            }
        }
    }
}
