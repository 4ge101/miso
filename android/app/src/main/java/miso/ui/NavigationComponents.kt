package miso.ui

import androidx.activity.compose.BackHandler
import androidx.compose.animation.AnimatedVisibility
import androidx.compose.animation.animateColorAsState
import androidx.compose.animation.core.FastOutSlowInEasing
import androidx.compose.animation.core.RepeatMode
import androidx.compose.animation.core.Spring
import androidx.compose.animation.core.animateDpAsState
import androidx.compose.animation.core.animateFloat
import androidx.compose.animation.core.animateFloatAsState
import androidx.compose.animation.core.infiniteRepeatable
import androidx.compose.animation.core.rememberInfiniteTransition
import androidx.compose.animation.core.spring
import androidx.compose.animation.core.tween
import androidx.compose.animation.expandHorizontally
import androidx.compose.animation.fadeIn
import androidx.compose.animation.fadeOut
import androidx.compose.animation.shrinkHorizontally
import androidx.compose.animation.slideInVertically
import androidx.compose.animation.slideOutVertically
import androidx.compose.foundation.BorderStroke
import androidx.compose.foundation.ExperimentalFoundationApi
import androidx.compose.foundation.background
import androidx.compose.foundation.clickable
import androidx.compose.foundation.combinedClickable
import androidx.compose.foundation.horizontalScroll
import androidx.compose.foundation.interaction.MutableInteractionSource
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.Spacer
import androidx.compose.foundation.layout.fillMaxHeight
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.height
import androidx.compose.foundation.layout.imePadding
import androidx.compose.foundation.layout.navigationBarsPadding
import androidx.compose.foundation.layout.offset
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.size
import androidx.compose.foundation.layout.statusBarsPadding
import androidx.compose.foundation.layout.width
import androidx.compose.foundation.lazy.LazyColumn
import androidx.compose.foundation.lazy.items
import androidx.compose.foundation.rememberScrollState
import androidx.compose.foundation.shape.CircleShape
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.foundation.text.BasicTextField
import androidx.compose.material.icons.Icons
import androidx.compose.material.icons.outlined.Archive
import androidx.compose.material.icons.outlined.Block
import androidx.compose.material.icons.outlined.Bluetooth
import androidx.compose.material.icons.outlined.BluetoothDisabled
import androidx.compose.material.icons.outlined.ChatBubbleOutline
import androidx.compose.material.icons.outlined.Close
import androidx.compose.material.icons.outlined.CloudUpload
import androidx.compose.material.icons.outlined.History
import androidx.compose.material.icons.outlined.KeyboardArrowUp
import androidx.compose.material.icons.outlined.Palette
import androidx.compose.material.icons.outlined.QrCode2
import androidx.compose.material.icons.outlined.QrCodeScanner
import androidx.compose.material.icons.outlined.Radar
import androidx.compose.material.icons.outlined.Search
import androidx.compose.material.icons.outlined.Settings
import androidx.compose.material.icons.outlined.Shield
import androidx.compose.material.icons.outlined.VerifiedUser
import androidx.compose.material.icons.rounded.ChatBubble
import androidx.compose.material.icons.rounded.Radar
import androidx.compose.material.icons.rounded.Settings
import androidx.compose.material3.Icon
import androidx.compose.material3.IconButton
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.Surface
import androidx.compose.material3.Switch
import androidx.compose.material3.SwitchDefaults
import androidx.compose.material3.Text
import androidx.compose.runtime.Composable
import androidx.compose.runtime.LaunchedEffect
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.setValue
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.alpha
import androidx.compose.ui.draw.clip
import androidx.compose.ui.draw.rotate
import androidx.compose.ui.draw.scale
import androidx.compose.ui.focus.FocusRequester
import androidx.compose.ui.focus.focusRequester
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.graphics.SolidColor
import androidx.compose.ui.hapticfeedback.HapticFeedbackType
import androidx.compose.ui.platform.LocalDensity
import androidx.compose.ui.platform.LocalHapticFeedback
import androidx.compose.ui.semantics.Role
import androidx.compose.ui.semantics.contentDescription
import androidx.compose.ui.semantics.selected
import androidx.compose.ui.semantics.semantics
import androidx.compose.ui.text.SpanStyle
import androidx.compose.ui.text.buildAnnotatedString
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.text.style.TextOverflow
import androidx.compose.ui.text.withStyle
import androidx.compose.ui.unit.IntOffset
import androidx.compose.ui.unit.dp
import kotlin.math.roundToInt
import kotlinx.coroutines.delay
import miso.MisoUiState
import miso.core.ContactInfo
import miso.core.PeerInfo
import miso.core.SearchHit

enum class MainTab(val title: String) {
    CHATS("Chats"),
    NEARBY("Nearby"),
    SETTINGS("Settings")
}

@OptIn(ExperimentalFoundationApi::class)
@Composable
fun FloatingNavigationDock(
    selectedTab: MainTab,
    collapsed: Boolean,
    unreadTotal: Int,
    connectedPeerCount: Int,
    discoveryActive: Boolean,
    showSearchTrigger: Boolean,
    onSelectTab: (MainTab) -> Unit,
    onExpandPill: () -> Unit,
    onOpenSearch: () -> Unit,
    modifier: Modifier = Modifier
) {
    val colors = MaterialTheme.miso
    val haptic = LocalHapticFeedback.current
    val hapticsOn = LocalHapticsEnabled.current
    val reducedMotion = rememberReducedMotion()
    var expandedMenuOpen by remember { mutableStateOf(false) }

    BackHandler(enabled = expandedMenuOpen) {
        expandedMenuOpen = false
    }

    val horizontalPadding by animateDpAsState(
        targetValue = if (collapsed && !expandedMenuOpen) 6.dp else 8.dp,
        animationSpec = if (reducedMotion) tween(1) else spring(
            dampingRatio = 0.85f,
            stiffness = Spring.StiffnessMediumLow
        ),
        label = "pillPadH"
    )
    val verticalPadding by animateDpAsState(
        targetValue = if (collapsed && !expandedMenuOpen) 4.dp else 6.dp,
        animationSpec = if (reducedMotion) tween(1) else spring(stiffness = Spring.StiffnessMediumLow),
        label = "pillPadV"
    )
    val pillRadius by animateDpAsState(
        targetValue = if (collapsed && !expandedMenuOpen) 24.dp else 28.dp,
        animationSpec = if (reducedMotion) tween(1) else spring(stiffness = Spring.StiffnessMediumLow),
        label = "pillRadius"
    )

    Column(
        modifier = modifier
            .fillMaxWidth()
            .navigationBarsPadding()
            .padding(horizontal = 16.dp, vertical = 12.dp),
        horizontalAlignment = Alignment.CenterHorizontally
    ) {
        // Expanded navigation menu triggered by long-press or expand icon
        AnimatedVisibility(
            visible = expandedMenuOpen,
            enter = fadeIn(tween(150)) + slideInVertically { it / 3 },
            exit = fadeOut(tween(120)) + slideOutVertically { it / 3 }
        ) {
            Surface(
                color = colors.surfaceElevated,
                shape = RoundedCornerShape(22.dp),
                border = BorderStroke(0.75.dp, colors.border),
                shadowElevation = if (colors.isDark) 6.dp else 10.dp,
                modifier = Modifier
                    .padding(bottom = 10.dp)
                    .fillMaxWidth(0.86f)
            ) {
                Column(modifier = Modifier.padding(vertical = 8.dp)) {
                    MainTab.entries.forEach { tab ->
                        val active = tab == selectedTab
                        Row(
                            modifier = Modifier
                                .fillMaxWidth()
                                .clickable {
                                    haptic.performIfEnabled(hapticsOn, HapticFeedbackType.TextHandleMove)
                                    expandedMenuOpen = false
                                    onSelectTab(tab)
                                }
                                .padding(horizontal = 18.dp, vertical = 12.dp),
                            verticalAlignment = Alignment.CenterVertically,
                            horizontalArrangement = Arrangement.SpaceBetween
                        ) {
                            Row(
                                verticalAlignment = Alignment.CenterVertically,
                                horizontalArrangement = Arrangement.spacedBy(12.dp)
                            ) {
                                NavTabIcon(
                                    tab = tab,
                                    selected = active,
                                    discoveryActive = discoveryActive,
                                    reducedMotion = reducedMotion,
                                    tint = if (active) colors.accent else colors.textSecondary
                                )
                                Column {
                                    Text(
                                        text = tab.title,
                                        style = MaterialTheme.typography.titleSmall,
                                        color = if (active) colors.accent else colors.textPrimary
                                    )
                                    val sub = when (tab) {
                                        MainTab.CHATS -> if (unreadTotal > 0) "$unreadTotal unread" else "Encrypted conversations"
                                        MainTab.NEARBY -> if (connectedPeerCount > 0) "$connectedPeerCount connected nearby" else if (discoveryActive) "Scanning over Bluetooth" else "Discovery paused"
                                        MainTab.SETTINGS -> "Appearance, privacy & backup"
                                    }
                                    Text(
                                        text = sub,
                                        style = MaterialTheme.typography.bodySmall,
                                        color = colors.textSecondary
                                    )
                                }
                            }
                            if (active) {
                                Box(
                                    modifier = Modifier
                                        .size(7.dp)
                                        .clip(CircleShape)
                                        .background(colors.accent)
                                )
                            }
                        }
                    }
                }
            }
        }

        Row(
            verticalAlignment = Alignment.CenterVertically,
            horizontalArrangement = Arrangement.spacedBy(10.dp)
        ) {
            Surface(
                color = colors.surfaceElevated,
                shape = RoundedCornerShape(pillRadius),
                border = BorderStroke(0.75.dp, colors.border),
                shadowElevation = if (colors.isDark) 4.dp else 7.dp,
                modifier = Modifier.combinedClickable(
                    interactionSource = remember { MutableInteractionSource() },
                    indication = null,
                    onClick = {
                        if (collapsed) onExpandPill()
                    },
                    onLongClick = {
                        haptic.performIfEnabled(hapticsOn, HapticFeedbackType.LongPress)
                        expandedMenuOpen = !expandedMenuOpen
                        if (collapsed) onExpandPill()
                    }
                )
            ) {
                Row(
                    modifier = Modifier.padding(horizontal = horizontalPadding, vertical = verticalPadding),
                    verticalAlignment = Alignment.CenterVertically,
                    horizontalArrangement = Arrangement.spacedBy(4.dp)
                ) {
                    MainTab.entries.forEach { tab ->
                        val isSelected = selectedTab == tab
                        val pillBg by animateColorAsState(
                            targetValue = if (isSelected) colors.accentSurface else colors.surfaceElevated.copy(alpha = 0f),
                            animationSpec = tween(180),
                            label = "navItemBg"
                        )
                        val tint by animateColorAsState(
                            targetValue = if (isSelected) colors.accent else colors.textSecondary,
                            animationSpec = tween(180),
                            label = "navItemTint"
                        )
                        val showLabel = !collapsed && isSelected

                        Row(
                            modifier = Modifier
                                .clip(RoundedCornerShape(22.dp))
                                .background(pillBg)
                                .semantics {
                                    selected = isSelected
                                    contentDescription = tab.title
                                }
                                .combinedClickable(
                                    role = Role.Tab,
                                    onClick = {
                                        haptic.performIfEnabled(hapticsOn, HapticFeedbackType.TextHandleMove)
                                        expandedMenuOpen = false
                                        if (collapsed) onExpandPill()
                                        onSelectTab(tab)
                                    },
                                    onLongClick = {
                                        haptic.performIfEnabled(hapticsOn, HapticFeedbackType.LongPress)
                                        expandedMenuOpen = !expandedMenuOpen
                                    }
                                )
                                .padding(
                                    horizontal = if (collapsed) 14.dp else if (isSelected) 16.dp else 14.dp,
                                    vertical = 10.dp
                                ),
                            verticalAlignment = Alignment.CenterVertically,
                            horizontalArrangement = Arrangement.Center
                        ) {
                            Box {
                                NavTabIcon(
                                    tab = tab,
                                    selected = isSelected,
                                    discoveryActive = discoveryActive,
                                    reducedMotion = reducedMotion,
                                    tint = tint
                                )
                                val showDot = (tab == MainTab.CHATS && unreadTotal > 0) ||
                                    (tab == MainTab.NEARBY && connectedPeerCount > 0)
                                if (showDot) {
                                    Box(
                                        modifier = Modifier
                                            .align(Alignment.TopEnd)
                                            .offset(x = 3.dp, y = (-2).dp)
                                            .size(7.dp)
                                            .clip(CircleShape)
                                            .background(
                                                if (tab == MainTab.NEARBY) colors.positive else colors.accent
                                            )
                                    )
                                }
                            }

                            AnimatedVisibility(
                                visible = showLabel,
                                enter = fadeIn(tween(150)) + expandHorizontally(
                                    animationSpec = spring(
                                        dampingRatio = 0.85f,
                                        stiffness = Spring.StiffnessMediumLow
                                    )
                                ),
                                exit = fadeOut(tween(110)) + shrinkHorizontally(
                                    animationSpec = spring(stiffness = Spring.StiffnessMediumLow)
                                )
                            ) {
                                Text(
                                    text = tab.title,
                                    style = MaterialTheme.typography.labelLarge,
                                    color = colors.onAccentSurface,
                                    maxLines = 1,
                                    modifier = Modifier.padding(start = 8.dp)
                                )
                            }
                        }
                    }

                    AnimatedVisibility(
                        visible = collapsed,
                        enter = fadeIn(tween(140)) + expandHorizontally(),
                        exit = fadeOut(tween(110)) + shrinkHorizontally()
                    ) {
                        Box(
                            modifier = Modifier
                                .clip(CircleShape)
                                .clickable(
                                    role = Role.Button,
                                    onClickLabel = "Expand navigation",
                                    onClick = {
                                        haptic.performIfEnabled(hapticsOn, HapticFeedbackType.TextHandleMove)
                                        onExpandPill()
                                    }
                                )
                                .padding(9.dp),
                            contentAlignment = Alignment.Center
                        ) {
                            Icon(
                                imageVector = Icons.Outlined.KeyboardArrowUp,
                                contentDescription = "Expand navigation",
                                tint = colors.textTertiary,
                                modifier = Modifier.size(18.dp)
                            )
                        }
                    }
                }
            }

            AnimatedVisibility(
                visible = showSearchTrigger && !collapsed,
                enter = fadeIn(tween(150)) + expandHorizontally(
                    animationSpec = spring(dampingRatio = 0.85f, stiffness = Spring.StiffnessMediumLow)
                ),
                exit = fadeOut(tween(110)) + shrinkHorizontally(
                    animationSpec = spring(stiffness = Spring.StiffnessMediumLow)
                )
            ) {
                Surface(
                    color = colors.surfaceElevated,
                    shape = CircleShape,
                    border = BorderStroke(0.75.dp, colors.border),
                    shadowElevation = if (colors.isDark) 4.dp else 7.dp,
                    modifier = Modifier
                        .size(52.dp)
                        .clip(CircleShape)
                        .clickable(
                            role = Role.Button,
                            onClick = {
                                haptic.performIfEnabled(hapticsOn, HapticFeedbackType.TextHandleMove)
                                expandedMenuOpen = false
                                onOpenSearch()
                            }
                        )
                ) {
                    Box(contentAlignment = Alignment.Center) {
                        Icon(
                            imageVector = Icons.Outlined.Search,
                            contentDescription = "Search conversations",
                            tint = colors.textPrimary,
                            modifier = Modifier.size(21.dp)
                        )
                    }
                }
            }
        }
    }
}

@Composable
private fun NavTabIcon(
    tab: MainTab,
    selected: Boolean,
    discoveryActive: Boolean,
    reducedMotion: Boolean,
    tint: Color
) {
    val scale by animateFloatAsState(
        targetValue = if (selected && !reducedMotion) 1.07f else 1f,
        animationSpec = spring(
            dampingRatio = Spring.DampingRatioMediumBouncy,
            stiffness = Spring.StiffnessMedium
        ),
        label = "navIconScale"
    )
    val settingsRotation by animateFloatAsState(
        targetValue = if (tab == MainTab.SETTINGS && selected && !reducedMotion) 45f else 0f,
        animationSpec = spring(stiffness = Spring.StiffnessMediumLow),
        label = "settingsRotate"
    )

    val nearbyPulse = if (tab == MainTab.NEARBY && discoveryActive && !reducedMotion) {
        val infinite = rememberInfiniteTransition(label = "nearbyPulse")
        infinite.animateFloat(
            initialValue = 0.88f,
            targetValue = 1.06f,
            animationSpec = infiniteRepeatable(
                animation = tween(1800, easing = FastOutSlowInEasing),
                repeatMode = RepeatMode.Reverse
            ),
            label = "nearbyScale"
        ).value
    } else {
        1f
    }

    val iconVector = when (tab) {
        MainTab.CHATS -> if (selected) Icons.Rounded.ChatBubble else Icons.Outlined.ChatBubbleOutline
        MainTab.NEARBY -> if (selected) Icons.Rounded.Radar else Icons.Outlined.Radar
        MainTab.SETTINGS -> if (selected) Icons.Rounded.Settings else Icons.Outlined.Settings
    }

    Icon(
        imageVector = iconVector,
        contentDescription = null,
        tint = tint,
        modifier = Modifier
            .size(22.dp)
            .scale(if (tab == MainTab.NEARBY && discoveryActive) nearbyPulse else scale)
            .rotate(settingsRotation)
    )
}

@Composable
fun PushOverDrawerContainer(
    isOpen: Boolean,
    state: MisoUiState,
    onClose: () -> Unit,
    onToggleDiscovery: (Boolean) -> Unit,
    onShowMyInvite: () -> Unit,
    onAddInvite: () -> Unit,
    onOpenArchived: () -> Unit,
    onOpenBlocked: () -> Unit,
    onOpenAppearance: () -> Unit,
    onOpenPrivacyCenter: () -> Unit,
    onOpenBackupSettings: () -> Unit,
    onOpenSettings: () -> Unit,
    content: @Composable () -> Unit
) {
    val colors = MaterialTheme.miso
    val density = LocalDensity.current
    val drawerWidth = 292.dp
    val drawerWidthPx = with(density) { drawerWidth.toPx() }
    val reducedMotion = rememberReducedMotion()

    val progress by animateFloatAsState(
        targetValue = if (isOpen) 1f else 0f,
        animationSpec = if (reducedMotion) {
            tween(100)
        } else {
            spring(dampingRatio = 0.9f, stiffness = Spring.StiffnessMediumLow)
        },
        label = "drawerPushProgress"
    )

    BackHandler(enabled = isOpen) {
        onClose()
    }

    Box(
        modifier = Modifier
            .fillMaxSize()
            .background(colors.surface)
    ) {
        if (progress > 0.01f) {
            DrawerPanel(
                state = state,
                modifier = Modifier
                    .width(drawerWidth)
                    .fillMaxHeight()
                    .offset {
                        IntOffset(x = ((-1f + progress) * drawerWidthPx * 0.25f).roundToInt(), y = 0)
                    }
                    .alpha(progress.coerceIn(0f, 1f)),
                onToggleDiscovery = onToggleDiscovery,
                onShowMyInvite = {
                    onClose()
                    onShowMyInvite()
                },
                onAddInvite = {
                    onClose()
                    onAddInvite()
                },
                onOpenArchived = {
                    onClose()
                    onOpenArchived()
                },
                onOpenBlocked = {
                    onClose()
                    onOpenBlocked()
                },
                onOpenAppearance = {
                    onClose()
                    onOpenAppearance()
                },
                onOpenPrivacyCenter = {
                    onClose()
                    onOpenPrivacyCenter()
                },
                onOpenBackupSettings = {
                    onClose()
                    onOpenBackupSettings()
                },
                onOpenSettings = {
                    onClose()
                    onOpenSettings()
                }
            )
        }

        Box(
            modifier = Modifier
                .fillMaxSize()
                .offset { IntOffset(x = (progress * drawerWidthPx).roundToInt(), y = 0) }
        ) {
            content()

            if (progress > 0.01f) {
                Box(
                    modifier = Modifier
                        .fillMaxSize()
                        .background(colors.scrim.copy(alpha = colors.scrim.alpha * progress))
                        .clickable(
                            interactionSource = remember { MutableInteractionSource() },
                            indication = null,
                            onClick = onClose
                        )
                )
            }
        }
    }
}

@Composable
private fun DrawerPanel(
    state: MisoUiState,
    modifier: Modifier = Modifier,
    onToggleDiscovery: (Boolean) -> Unit,
    onShowMyInvite: () -> Unit,
    onAddInvite: () -> Unit,
    onOpenArchived: () -> Unit,
    onOpenBlocked: () -> Unit,
    onOpenAppearance: () -> Unit,
    onOpenPrivacyCenter: () -> Unit,
    onOpenBackupSettings: () -> Unit,
    onOpenSettings: () -> Unit
) {
    val colors = MaterialTheme.miso
    val identity = state.identity
    val nickname = identity?.nickname?.ifBlank { "Local identity" } ?: "MISO"
    val archivedCount = state.contacts.count { it.archived && !it.blocked }
    val blockedCount = state.contacts.count { it.blocked }

    Column(
        modifier = modifier
            .background(colors.surface)
            .statusBarsPadding()
            .navigationBarsPadding()
            .padding(vertical = 14.dp),
        verticalArrangement = Arrangement.SpaceBetween
    ) {
        Column {
            Row(
                modifier = Modifier
                    .fillMaxWidth()
                    .padding(horizontal = 20.dp, vertical = 12.dp),
                verticalAlignment = Alignment.CenterVertically
            ) {
                MisoAvatar(
                    label = nickname,
                    size = 46.dp,
                    isAccent = true
                )
                Spacer(modifier = Modifier.width(12.dp))
                Column(modifier = Modifier.weight(1f)) {
                    Text(
                        text = nickname,
                        style = MaterialTheme.typography.titleMedium,
                        color = colors.textPrimary,
                        maxLines = 1,
                        overflow = TextOverflow.Ellipsis
                    )
                    if (identity != null) {
                        Text(
                            text = identity.fingerprint.take(10).chunked(5).joinToString(" "),
                            style = MonoStyle.copy(fontSize = MaterialTheme.typography.bodySmall.fontSize),
                            color = colors.textSecondary
                        )
                    }
                }
            }

            MisoHairline(modifier = Modifier.padding(vertical = 6.dp))

            Row(
                modifier = Modifier
                    .fillMaxWidth()
                    .padding(horizontal = 20.dp, vertical = 10.dp),
                verticalAlignment = Alignment.CenterVertically,
                horizontalArrangement = Arrangement.SpaceBetween
            ) {
                Row(
                    verticalAlignment = Alignment.CenterVertically,
                    horizontalArrangement = Arrangement.spacedBy(12.dp),
                    modifier = Modifier.weight(1f)
                ) {
                    Icon(
                        imageVector = if (state.bluetoothEnabled) Icons.Outlined.Bluetooth else Icons.Outlined.BluetoothDisabled,
                        contentDescription = null,
                        tint = if (state.discoveryActive && state.bluetoothEnabled) colors.positive else colors.textSecondary,
                        modifier = Modifier.size(20.dp)
                    )
                    Column {
                        Text(
                            text = "Nearby discovery",
                            style = MaterialTheme.typography.titleSmall,
                            color = colors.textPrimary
                        )
                        Text(
                            text = when {
                                state.prefs.invisibleMode -> "Invisible mode"
                                !state.bluetoothEnabled -> "Bluetooth is off"
                                state.discoveryActive -> "Active · ${state.connectedPeers.size} linked"
                                else -> "Paused"
                            },
                            style = MaterialTheme.typography.bodySmall,
                            color = colors.textSecondary
                        )
                    }
                }
                Switch(
                    checked = state.discoveryActive,
                    onCheckedChange = onToggleDiscovery,
                    colors = SwitchDefaults.colors(
                        checkedThumbColor = colors.onAccent,
                        checkedTrackColor = colors.accent,
                        uncheckedThumbColor = colors.textSecondary,
                        uncheckedTrackColor = colors.surfaceSecondary,
                        uncheckedBorderColor = colors.border
                    )
                )
            }

            MisoHairline(modifier = Modifier.padding(vertical = 6.dp))

            MisoSheetActionRow(
                icon = Icons.Outlined.QrCode2,
                label = "My invitation QR",
                onClick = onShowMyInvite
            )
            MisoSheetActionRow(
                icon = Icons.Outlined.QrCodeScanner,
                label = "Scan or add contact",
                onClick = onAddInvite
            )
            MisoSheetActionRow(
                icon = Icons.Outlined.Palette,
                label = "Appearance & themes",
                onClick = onOpenAppearance
            )
            MisoSheetActionRow(
                icon = Icons.Outlined.Shield,
                label = "Privacy & Security Center",
                onClick = onOpenPrivacyCenter
            )
            MisoSheetActionRow(
                icon = Icons.Outlined.Archive,
                label = "Archived chats",
                trailingText = if (archivedCount > 0) archivedCount.toString() else null,
                onClick = onOpenArchived
            )
            MisoSheetActionRow(
                icon = Icons.Outlined.Block,
                label = "Blocked contacts",
                trailingText = if (blockedCount > 0) blockedCount.toString() else null,
                onClick = onOpenBlocked
            )
            MisoSheetActionRow(
                icon = Icons.Outlined.CloudUpload,
                label = "Backup & migration",
                onClick = onOpenBackupSettings
            )
            MisoSheetActionRow(
                icon = Icons.Outlined.Settings,
                label = "Settings",
                onClick = onOpenSettings
            )
        }

        Column(
            modifier = Modifier
                .fillMaxWidth()
                .padding(horizontal = 20.dp, vertical = 6.dp)
        ) {
            Text(
                text = "MISO · Offline Bluetooth Mesh",
                style = MaterialTheme.typography.labelMedium,
                color = colors.textTertiary
            )
            Text(
                text = "No servers · End-to-end encrypted",
                style = MaterialTheme.typography.bodySmall,
                color = colors.textTertiary
            )
        }
    }
}

@Composable
fun BottomSearchSheetOverlay(
    contacts: List<ContactInfo>,
    connectedPeers: List<PeerInfo>,
    recentSearches: List<String>,
    onSearchMessages: suspend (String) -> List<SearchHit>,
    onRecordRecentSearch: (String) -> Unit,
    onClearRecentSearches: () -> Unit,
    onOpenChat: (contactIdHex: String, highlightMessageId: String?) -> Unit,
    onStartChatWithPeer: (Long) -> Unit,
    onDismiss: () -> Unit
) {
    val colors = MaterialTheme.miso
    var query by remember { mutableStateOf("") }
    var messageHits by remember { mutableStateOf<List<SearchHit>>(emptyList()) }
    val focusRequester = remember { FocusRequester() }

    LaunchedEffect(Unit) {
        focusRequester.requestFocus()
    }

    LaunchedEffect(query) {
        val trimmed = query.trim()
        if (trimmed.length < 2) {
            messageHits = emptyList()
        } else {
            delay(120)
            messageHits = onSearchMessages(trimmed)
        }
    }

    BackHandler(onBack = onDismiss)

    val trimmed = query.trim().lowercase()
    val matchingContacts = remember(contacts, trimmed) {
        val visible = contacts.filterNot { it.blocked }
        if (trimmed.isEmpty()) {
            visible.take(6)
        } else {
            visible.filter { c ->
                c.nickname.lowercase().contains(trimmed) ||
                    c.idHex.lowercase().contains(trimmed) ||
                    c.lastMessagePreview.lowercase().contains(trimmed)
            }
        }
    }
    val connectedContactIds = remember(connectedPeers) {
        connectedPeers.mapNotNull { it.contactIdHex }.toSet()
    }
    val matchingUnaddedPeers = remember(connectedPeers, contacts, trimmed) {
        val knownIds = contacts.map { it.idHex }.toSet()
        connectedPeers.filter { p ->
            val cid = p.contactIdHex
            p.handshakeComplete &&
                cid != null &&
                cid !in knownIds &&
                (trimmed.isEmpty() ||
                    p.nickname.lowercase().contains(trimmed) ||
                    cid.lowercase().contains(trimmed))
        }
    }

    Box(
        modifier = Modifier
            .fillMaxSize()
            .background(colors.background)
            .statusBarsPadding()
            .navigationBarsPadding()
            .imePadding()
    ) {
        Column(modifier = Modifier.fillMaxSize()) {
            LazyColumn(
                modifier = Modifier
                    .weight(1f)
                    .fillMaxWidth()
                    .padding(horizontal = 16.dp),
                verticalArrangement = Arrangement.spacedBy(2.dp)
            ) {
                item {
                    Row(
                        modifier = Modifier
                            .fillMaxWidth()
                            .padding(top = 12.dp, bottom = 8.dp),
                        horizontalArrangement = Arrangement.SpaceBetween,
                        verticalAlignment = Alignment.CenterVertically
                    ) {
                        Text(
                            text = if (trimmed.isEmpty()) "RECENT CONVERSATIONS" else "LOCAL RESULTS",
                            style = MaterialTheme.typography.labelMedium,
                            color = colors.textSecondary
                        )
                        Text(
                            text = "Done",
                            style = MaterialTheme.typography.labelLarge,
                            color = colors.accent,
                            modifier = Modifier
                                .clip(RoundedCornerShape(8.dp))
                                .clickable(onClick = onDismiss)
                                .padding(horizontal = 8.dp, vertical = 4.dp)
                        )
                    }
                }

                // Local recent searches strip when query is empty
                if (trimmed.isEmpty() && recentSearches.isNotEmpty()) {
                    item(key = "recent_searches") {
                        Column(
                            modifier = Modifier
                                .fillMaxWidth()
                                .padding(bottom = 12.dp),
                            verticalArrangement = Arrangement.spacedBy(6.dp)
                        ) {
                            Row(
                                modifier = Modifier.fillMaxWidth(),
                                horizontalArrangement = Arrangement.SpaceBetween,
                                verticalAlignment = Alignment.CenterVertically
                            ) {
                                Text(
                                    text = "RECENT SEARCHES",
                                    style = MaterialTheme.typography.labelSmall,
                                    color = colors.textTertiary
                                )
                                Text(
                                    text = "Clear",
                                    style = MaterialTheme.typography.labelMedium,
                                    color = colors.textSecondary,
                                    modifier = Modifier
                                        .clip(RoundedCornerShape(6.dp))
                                        .clickable(onClick = onClearRecentSearches)
                                        .padding(horizontal = 6.dp, vertical = 2.dp)
                                )
                            }
                            Row(
                                modifier = Modifier
                                    .fillMaxWidth()
                                    .horizontalScroll(rememberScrollState()),
                                horizontalArrangement = Arrangement.spacedBy(8.dp)
                            ) {
                                recentSearches.forEach { term ->
                                    Surface(
                                        color = colors.surfaceSecondary,
                                        shape = CircleShape,
                                        border = BorderStroke(0.5.dp, colors.border),
                                        modifier = Modifier
                                            .clip(CircleShape)
                                            .clickable { query = term }
                                    ) {
                                        Row(
                                            modifier = Modifier.padding(horizontal = 11.dp, vertical = 6.dp),
                                            verticalAlignment = Alignment.CenterVertically,
                                            horizontalArrangement = Arrangement.spacedBy(5.dp)
                                        ) {
                                            Icon(
                                                Icons.Outlined.History,
                                                contentDescription = null,
                                                tint = colors.textTertiary,
                                                modifier = Modifier.size(14.dp)
                                            )
                                            Text(
                                                text = term,
                                                style = MaterialTheme.typography.bodySmall,
                                                color = colors.textPrimary
                                            )
                                        }
                                    }
                                }
                            }
                        }
                    }
                }

                if (matchingContacts.isEmpty() && messageHits.isEmpty() && matchingUnaddedPeers.isEmpty()) {
                    item {
                        Column(
                            modifier = Modifier
                                .fillMaxWidth()
                                .padding(vertical = 48.dp, horizontal = 16.dp),
                            horizontalAlignment = Alignment.CenterHorizontally,
                            verticalArrangement = Arrangement.spacedBy(6.dp)
                        ) {
                            Icon(
                                imageVector = Icons.Outlined.Search,
                                contentDescription = null,
                                tint = colors.textTertiary,
                                modifier = Modifier.size(30.dp)
                            )
                            Text(
                                text = if (trimmed.isEmpty()) "No conversations to search" else "No matches for \"$query\"",
                                style = MaterialTheme.typography.titleSmall,
                                color = colors.textPrimary
                            )
                            Text(
                                text = if (trimmed.isEmpty()) {
                                    "Conversations and decrypted message history stored locally will appear here."
                                } else {
                                    "Search runs strictly offline across local contacts, messages, and file names."
                                },
                                style = MaterialTheme.typography.bodySmall,
                                color = colors.textSecondary,
                                textAlign = androidx.compose.ui.text.style.TextAlign.Center
                            )
                        }
                    }
                } else {
                    items(matchingContacts, key = { "c_${it.idHex}" }) { contact ->
                        val name = contact.nickname.ifBlank { "MISO ${contact.idHex.take(8)}" }
                        Row(
                            modifier = Modifier
                                .fillMaxWidth()
                                .clip(RoundedCornerShape(12.dp))
                                .clickable {
                                    if (trimmed.isNotEmpty()) onRecordRecentSearch(query.trim())
                                    onDismiss()
                                    onOpenChat(contact.idHex, null)
                                }
                                .padding(horizontal = 8.dp, vertical = 10.dp),
                            verticalAlignment = Alignment.CenterVertically
                        ) {
                            MisoAvatar(
                                label = name,
                                size = 40.dp,
                                showConnectedDot = contact.idHex in connectedContactIds
                            )
                            Spacer(modifier = Modifier.width(12.dp))
                            Column(modifier = Modifier.weight(1f)) {
                                Row(verticalAlignment = Alignment.CenterVertically) {
                                    Text(
                                        text = highlightQuery(name, query.trim(), colors.accent, colors.accentSurface),
                                        style = MaterialTheme.typography.titleSmall,
                                        color = colors.textPrimary,
                                        maxLines = 1,
                                        overflow = TextOverflow.Ellipsis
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
                                    if (contact.archived) {
                                        Spacer(modifier = Modifier.width(6.dp))
                                        Text(
                                            text = "Archived",
                                            style = MaterialTheme.typography.labelSmall,
                                            color = colors.textTertiary
                                        )
                                    }
                                }
                                if (contact.lastMessagePreview.isNotBlank()) {
                                    Text(
                                        text = contact.lastMessagePreview,
                                        style = MaterialTheme.typography.bodySmall,
                                        color = colors.textSecondary,
                                        maxLines = 1,
                                        overflow = TextOverflow.Ellipsis
                                    )
                                }
                            }
                        }
                    }

                    // Full-text decrypted message hits
                    if (messageHits.isNotEmpty()) {
                        item(key = "msg_hits_header") {
                            Text(
                                text = "MESSAGES (${messageHits.size})",
                                style = MaterialTheme.typography.labelMedium,
                                color = colors.textSecondary,
                                modifier = Modifier.padding(top = 14.dp, bottom = 6.dp)
                            )
                        }
                        items(messageHits, key = { "m_${it.messageIdHex}" }) { hit ->
                            Row(
                                modifier = Modifier
                                    .fillMaxWidth()
                                    .clip(RoundedCornerShape(12.dp))
                                    .clickable {
                                        onRecordRecentSearch(query.trim())
                                        onDismiss()
                                        onOpenChat(hit.contactIdHex, hit.messageIdHex)
                                    }
                                    .padding(horizontal = 8.dp, vertical = 10.dp),
                                verticalAlignment = Alignment.CenterVertically
                            ) {
                                MisoAvatar(label = hit.contactName, size = 36.dp)
                                Spacer(modifier = Modifier.width(12.dp))
                                Column(modifier = Modifier.weight(1f)) {
                                    Row(
                                        modifier = Modifier.fillMaxWidth(),
                                        horizontalArrangement = Arrangement.SpaceBetween
                                    ) {
                                        Text(
                                            text = if (hit.outgoing) "You → ${hit.contactName}" else hit.contactName,
                                            style = MaterialTheme.typography.labelLarge,
                                            color = colors.textPrimary,
                                            maxLines = 1,
                                            overflow = TextOverflow.Ellipsis,
                                            modifier = Modifier.weight(1f)
                                        )
                                        Text(
                                            text = formatTimestamp(hit.timestamp.toLong()),
                                            style = MaterialTheme.typography.labelSmall,
                                            color = colors.textTertiary
                                        )
                                    }
                                    Spacer(modifier = Modifier.height(2.dp))
                                    Text(
                                        text = highlightQuery(hit.text, query.trim(), colors.accent, colors.accentSurface),
                                        style = MaterialTheme.typography.bodySmall,
                                        color = colors.textSecondary,
                                        maxLines = 2,
                                        overflow = TextOverflow.Ellipsis
                                    )
                                }
                            }
                        }
                    }

                    if (matchingUnaddedPeers.isNotEmpty()) {
                        item {
                            Text(
                                text = "CONNECTED NEARBY",
                                style = MaterialTheme.typography.labelMedium,
                                color = colors.textSecondary,
                                modifier = Modifier.padding(top = 12.dp, bottom = 6.dp)
                            )
                        }
                        items(matchingUnaddedPeers, key = { "p_${it.linkId}" }) { peer ->
                            val peerName = peer.nickname.ifBlank {
                                "MISO ${peer.contactIdHex.orEmpty().take(8)}"
                            }
                            Row(
                                modifier = Modifier
                                    .fillMaxWidth()
                                    .clip(RoundedCornerShape(12.dp))
                                    .clickable {
                                        onDismiss()
                                        onStartChatWithPeer(peer.linkId.toLong())
                                    }
                                    .padding(horizontal = 8.dp, vertical = 10.dp),
                                verticalAlignment = Alignment.CenterVertically
                            ) {
                                MisoAvatar(label = peerName, size = 40.dp, showConnectedDot = true)
                                Spacer(modifier = Modifier.width(12.dp))
                                Column(modifier = Modifier.weight(1f)) {
                                    Text(peerName, style = MaterialTheme.typography.titleSmall, color = colors.textPrimary)
                                    Text("Tap to start encrypted chat", style = MaterialTheme.typography.bodySmall, color = colors.textSecondary)
                                }
                            }
                        }
                    }
                }
            }

            MisoHairline()

            Surface(
                color = colors.surface,
                modifier = Modifier.fillMaxWidth()
            ) {
                Row(
                    modifier = Modifier
                        .fillMaxWidth()
                        .padding(horizontal = 16.dp, vertical = 10.dp),
                    verticalAlignment = Alignment.CenterVertically
                ) {
                    Surface(
                        color = colors.surfaceSecondary,
                        shape = RoundedCornerShape(24.dp),
                        border = BorderStroke(0.75.dp, colors.border),
                        modifier = Modifier.weight(1f)
                    ) {
                        Row(
                            modifier = Modifier
                                .fillMaxWidth()
                                .padding(horizontal = 14.dp, vertical = 11.dp),
                            verticalAlignment = Alignment.CenterVertically
                        ) {
                            Icon(
                                imageVector = Icons.Outlined.Search,
                                contentDescription = null,
                                tint = colors.textSecondary,
                                modifier = Modifier.size(19.dp)
                            )
                            Spacer(modifier = Modifier.width(10.dp))
                            Box(modifier = Modifier.weight(1f)) {
                                if (query.isEmpty()) {
                                    Text(
                                        text = "Search chats, messages, or files",
                                        style = MaterialTheme.typography.bodyMedium,
                                        color = colors.textTertiary
                                    )
                                }
                                BasicTextField(
                                    value = query,
                                    onValueChange = { query = it },
                                    singleLine = true,
                                    textStyle = MaterialTheme.typography.bodyMedium.copy(color = colors.textPrimary),
                                    cursorBrush = SolidColor(colors.accent),
                                    modifier = Modifier
                                        .fillMaxWidth()
                                        .focusRequester(focusRequester)
                                )
                            }
                            if (query.isNotEmpty()) {
                                Spacer(modifier = Modifier.width(6.dp))
                                Icon(
                                    imageVector = Icons.Outlined.Close,
                                    contentDescription = "Clear search",
                                    tint = colors.textSecondary,
                                    modifier = Modifier
                                        .size(18.dp)
                                        .clip(CircleShape)
                                        .clickable { query = "" }
                                )
                            }
                        }
                    }
                    Spacer(modifier = Modifier.width(6.dp))
                    IconButton(onClick = onDismiss) {
                        Icon(
                            imageVector = Icons.Outlined.Close,
                            contentDescription = "Close search",
                            tint = colors.textSecondary
                        )
                    }
                }
            }
        }
    }
}

private fun highlightQuery(
    source: String,
    needle: String,
    accent: Color,
    highlightBg: Color
) = buildAnnotatedString {
    if (needle.isBlank()) {
        append(source)
        return@buildAnnotatedString
    }
    val lowerSource = source.lowercase()
    val lowerNeedle = needle.lowercase()
    var cursor = 0
    while (cursor < source.length) {
        val idx = lowerSource.indexOf(lowerNeedle, cursor)
        if (idx < 0) {
            append(source.substring(cursor))
            break
        }
        if (idx > cursor) {
            append(source.substring(cursor, idx))
        }
        withStyle(
            SpanStyle(
                color = accent,
                background = highlightBg,
                fontWeight = FontWeight.SemiBold
            )
        ) {
            append(source.substring(idx, idx + needle.length))
        }
        cursor = idx + needle.length
    }
}
