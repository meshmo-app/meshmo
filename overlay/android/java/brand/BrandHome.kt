package com.bitchat.android.brand

import android.app.Activity
import android.app.ActivityManager
import android.content.Context
import android.os.Build
import android.os.SystemClock
import android.text.format.DateUtils
import androidx.compose.foundation.Image
import androidx.compose.foundation.background
import androidx.compose.foundation.border
import androidx.compose.foundation.clickable
import androidx.compose.foundation.gestures.detectTapGestures
import androidx.compose.foundation.interaction.MutableInteractionSource
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.PaddingValues
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.Spacer
import androidx.compose.foundation.layout.WindowInsets
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.height
import androidx.compose.foundation.layout.heightIn
import androidx.compose.foundation.layout.navigationBars
import androidx.compose.foundation.layout.offset
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.size
import androidx.compose.foundation.layout.statusBars
import androidx.compose.foundation.layout.widthIn
import androidx.compose.foundation.layout.windowInsetsPadding
import androidx.compose.foundation.lazy.LazyColumn
import androidx.compose.foundation.lazy.itemsIndexed
import androidx.compose.foundation.shape.CircleShape
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.material.icons.Icons
import androidx.compose.material.icons.filled.Bluetooth
import androidx.compose.material.icons.filled.Edit
import androidx.compose.material.icons.filled.Person
import androidx.compose.material.icons.filled.PushPin
import androidx.compose.material.icons.filled.Settings
import androidx.compose.material.icons.filled.Star
import androidx.compose.material.icons.outlined.Delete
import androidx.compose.material.icons.outlined.Flag
import androidx.compose.material.icons.outlined.Home
import androidx.compose.material.icons.outlined.Info
import androidx.compose.material.icons.outlined.LocationCity
import androidx.compose.material.icons.outlined.Map
import androidx.compose.material.icons.outlined.MarkEmailUnread
import androidx.compose.material.icons.outlined.NotificationsOff
import androidx.compose.material.icons.outlined.Place
import androidx.compose.material.icons.outlined.Public
import androidx.compose.material.icons.outlined.PushPin
import androidx.compose.material.icons.outlined.QrCodeScanner
import androidx.compose.material.icons.outlined.Signpost
import androidx.compose.material3.AlertDialog
import androidx.compose.material3.ExtendedFloatingActionButton
import androidx.compose.material3.HorizontalDivider
import androidx.compose.material3.Icon
import androidx.compose.material3.IconButton
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.Text
import androidx.compose.material3.TextButton
import androidx.compose.runtime.Composable
import androidx.compose.runtime.LaunchedEffect
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableIntStateOf
import androidx.compose.runtime.mutableLongStateOf
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.rememberCoroutineScope
import androidx.compose.runtime.setValue
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.clip
import androidx.compose.ui.draw.drawBehind
import androidx.compose.ui.draw.rotate
import androidx.compose.ui.geometry.CornerRadius
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.graphics.ImageBitmap
import androidx.compose.ui.graphics.PathEffect
import androidx.compose.ui.graphics.drawscope.Stroke
import androidx.compose.ui.graphics.toArgb
import androidx.compose.ui.graphics.vector.ImageVector
import androidx.compose.ui.layout.ContentScale
import androidx.compose.ui.layout.onSizeChanged
import androidx.compose.ui.input.pointer.pointerInput
import androidx.compose.ui.platform.LocalContext
import androidx.compose.ui.platform.LocalDensity
import androidx.compose.ui.res.imageResource
import androidx.compose.ui.res.painterResource
import androidx.compose.ui.res.pluralStringResource
import androidx.compose.ui.res.stringResource
import androidx.compose.ui.semantics.clearAndSetSemantics
import androidx.compose.ui.semantics.contentDescription
import androidx.compose.ui.semantics.heading
import androidx.compose.ui.semantics.selected
import androidx.compose.ui.semantics.semantics
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.text.style.TextOverflow
import androidx.compose.ui.unit.Dp
import androidx.compose.ui.unit.IntOffset
import androidx.compose.ui.unit.IntSize
import androidx.compose.ui.unit.dp
import androidx.compose.ui.unit.sp
import androidx.compose.ui.zIndex
import androidx.lifecycle.compose.LifecycleResumeEffect
import androidx.lifecycle.compose.collectAsStateWithLifecycle
import com.bitchat.android.R
import com.bitchat.android.geohash.ChannelID
import com.bitchat.android.geohash.GeohashBookmarksStore
import com.bitchat.android.geohash.GeohashChannel
import com.bitchat.android.geohash.GeohashChannelLevel
import com.bitchat.android.geohash.LocationChannelManager
import com.bitchat.android.model.BitchatMessage
import com.bitchat.android.model.BitchatMessageType
import com.bitchat.android.services.AppStateStore
import com.bitchat.android.ui.ChatViewModel
import com.bitchat.android.ui.ConversationSummary
import java.text.DateFormat
import java.util.Date
import kotlin.math.abs
import kotlin.math.roundToInt
import kotlinx.coroutines.delay
import kotlinx.coroutines.flow.MutableStateFlow
import kotlinx.coroutines.flow.StateFlow
import kotlinx.coroutines.launch

/** Longer than the slide that brings home over the room. */
private const val HOME_COVERS_ROOM_MS = 600L
/** Taps on the logo count towards the wipe while each comes this soon after the last. */
private const val LOGO_TAP_WINDOW_MS = 500L
private const val LOGO_TAPS_TO_WIPE = 3
/** Prefix of an area room's timeline in upstream's channel storage. */
private const val GEO_CHANNEL_PREFIX = "geo:"

/**
 * Meshmo home: who is in range and the private conversations, drawn over the public room.
 * It only reads ChatViewModel state and calls the same navigation the upstream sheets use.
 */
@Composable
fun BrandHome(
    viewModel: ChatViewModel,
    onOpenRoom: () -> Unit,
    onOpenPrivateChat: (String) -> Unit,
    onWrite: () -> Unit,
    onOpenSettings: () -> Unit,
) {
    val connectedPeers by viewModel.connectedPeers.collectAsStateWithLifecycle()
    val conversations by viewModel.conversations.collectAsStateWithLifecycle()
    val privateMessages by AppStateStore.privateMessages.collectAsStateWithLifecycle()
    val aliases = rememberBrandAliases()
    val nickname by viewModel.nickname.collectAsStateWithLifecycle()
    val dark = brandIsDark()
    val scope = rememberCoroutineScope()
    val context = LocalContext.current
    BrandForestStatusBar()
    LaunchedEffect(Unit) {
        // bitchat hides the app's screenshot in Recents; the system shows the task's
        // background color instead, forest rather than white.
        if (Build.VERSION.SDK_INT >= Build.VERSION_CODES.TIRAMISU) {
            (context as? Activity)?.setTaskDescription(
                ActivityManager.TaskDescription.Builder()
                    .setBackgroundColor(BrandPalette.Forest.toArgb())
                    .setPrimaryColor(BrandPalette.Forest.toArgb())
                    .build()
            )
        }
    }
    // The room underneath leaves "Plus loin" once home covers it, so that messages heard
    // by antenna meanwhile count as unread.
    // Not while home slides away again, with that very room opening under it.
    val shown = BrandHomeState.isShown
    LaunchedEffect(shown) {
        if (!shown) return@LaunchedEffect
        delay(HOME_COVERS_ROOM_MS)
        MeshmoRoomChat.close()
    }
    var pendingDelete by remember { mutableStateOf<ConversationSummary?>(null) }
    val density = LocalDensity.current
    var bandHeight by remember { mutableStateOf(0.dp) }
    var showInfos by remember { mutableStateOf(false) }
    var showAntenna by remember { mutableStateOf(false) }
    var showScan by remember { mutableStateOf(false) }
    var showRequests by remember { mutableStateOf(false) }
    val requests by MeshmoRequests.all.collectAsStateWithLifecycle()
    // Held here: the list drops the state of a row that leaves the screen.
    var showRooms by remember { mutableStateOf(false) }
    val openRoom = { MeshmoRoomChat.close(); onOpenRoom() }
    // Private groups sit among the conversations, with or without a message yet (BrandGroups.kt).
    val groups = rememberBrandGroups()
    val rows = remember(conversations, groups) { BrandGroupRules.rows(conversations, groups) }

    Box(
        Modifier
            // Above the room's floating header, which sits on its own layer.
            .zIndex(10f)
            .fillMaxSize()
            .background(MaterialTheme.colorScheme.background)
            // Swallow taps so the room underneath never reacts. Not a clickable, which screen
            // readers would announce as one button holding all of home.
            .pointerInput(Unit) { detectTapGestures {} }
    ) {
        LazyColumn(
            contentPadding = PaddingValues(top = bandHeight, bottom = 120.dp),
            modifier = Modifier.fillMaxSize(),
        ) {
            item(key = "notice") { BrandBitchatNoticeCard() }
            item(key = "title") {
                Text(
                    text = stringResource(R.string.brand_home_conversations),
                    style = MaterialTheme.typography.titleLarge,
                    fontWeight = FontWeight.ExtraBold,
                    color = if (dark) brandShades.title else MaterialTheme.colorScheme.onBackground,
                    modifier = Modifier
                        .padding(start = 20.dp, end = 20.dp, top = 8.dp, bottom = 8.dp)
                        .semantics { heading() },
                )
            }
            if (rows.isEmpty()) {
                if (requests.isEmpty()) item(key = "empty") { EmptyConversations() }
            } else {
                itemsIndexed(rows, key = { _, it -> it.id }) { index, row ->
                    val id = row.id
                    val conversation = row.conversation
                    if (row.group != null || conversation == null) {
                        row.group?.let { group ->
                            BrandGroupRow(
                                group = group,
                                conversation = conversation,
                                last = privateMessages[id]?.lastOrNull(),
                                myNickname = nickname,
                                showDivider = index < rows.lastIndex || requests.isNotEmpty(),
                                onClick = { onOpenPrivateChat(id) },
                            )
                        }
                        return@itemsIndexed
                    }
                    val shownAs = BrandAliases.of(viewModel, id, aliases)
                        ?.let { conversation.copy(displayName = it) } ?: conversation
                    ConversationSwipeRow(
                        conversation = shownAs,
                        byAntenna = brandLastDeliveryByAntenna(privateMessages[id].orEmpty(), nickname),
                        showDivider = index < rows.lastIndex || requests.isNotEmpty(),
                        onToggleRead = { scope.launch { viewModel.setConversationRead(id, conversation.unreadCount > 0) } },
                        onTogglePinned = { viewModel.toggleConversationPinned(id) },
                        onToggleMuted = { viewModel.toggleConversationMuted(id) },
                        onDelete = { pendingDelete = shownAs },
                        onOpen = { onOpenPrivateChat(id) },
                    )
                }
            }
            // People I do not know who wrote by antenna, all behind one row (BrandRequests.kt).
            if (requests.isNotEmpty()) {
                item(key = "requests") { BrandRequestsRow(requests, onClick = { showRequests = true }) }
            }
            item(key = "rooms") {
                PublicRoom(
                    viewModel = viewModel,
                    meshCount = connectedPeers.count { it != viewModel.myPeerID },
                    onOpenRoom = onOpenRoom,
                    onShowAntenna = { showAntenna = true },
                    onElsewhere = { showRooms = true },
                )
            }
        }

        // The band stays put; the list scrolls under its torn edge.
        Box(Modifier.onSizeChanged { bandHeight = with(density) { it.height.toDp() } }) {
            HomeBand(
                dark = dark,
                onTripleTapLogo = { viewModel.panicClearAllData() },
                settingsMenu = {
                    IconButton(onClick = { showInfos = true }) {
                        Icon(Icons.Outlined.Info, contentDescription = stringResource(R.string.brand_info_title), tint = BrandPalette.Ivory)
                    }
                    IconButton(onClick = onOpenSettings) {
                        Icon(Icons.Filled.Settings, contentDescription = stringResource(R.string.brand_home_settings), tint = BrandPalette.Ivory)
                    }
                },
            )
        }

        Row(
            verticalAlignment = Alignment.CenterVertically,
            horizontalArrangement = Arrangement.spacedBy(10.dp),
            modifier = Modifier
                .align(Alignment.BottomEnd)
                .windowInsetsPadding(WindowInsets.navigationBars)
                .padding(20.dp),
        ) {
            // Face to face: show my code, scan theirs, and the conversation opens (BrandScan.kt).
            Box(
                contentAlignment = Alignment.Center,
                modifier = Modifier
                    .size(56.dp)
                    .clip(CircleShape)
                    .background(if (dark) brandShades.card else brandShades.page)
                    .border(1.dp, brandShades.accent.copy(alpha = if (dark) 0.35f else 0.25f), CircleShape)
                    .clickable(onClickLabel = stringResource(R.string.brand_scan_title)) { showScan = true }
                    .semantics { contentDescription = context.getString(R.string.brand_scan_title) },
            ) {
                Icon(Icons.Outlined.QrCodeScanner, contentDescription = null,
                    tint = brandShades.accent, modifier = Modifier.size(24.dp))
            }
            ExtendedFloatingActionButton(
                onClick = onWrite,
                containerColor = if (dark) BrandPalette.Apricot else BrandPalette.Forest,
                contentColor = if (dark) BrandPalette.Ink else BrandPalette.Ivory,
                shape = RoundedCornerShape(28.dp),
                icon = { Icon(Icons.Filled.Edit, contentDescription = null, tint = if (dark) BrandPalette.Ink else BrandPalette.Apricot, modifier = Modifier.size(18.dp)) },
                text = { Text(stringResource(R.string.brand_home_write), fontSize = 17.sp, fontWeight = FontWeight.Bold) },
            )
        }
    }

    if (showInfos) BrandInfosSheet(onDismiss = { showInfos = false })
    if (showScan) BrandScanSheet(viewModel, onDismiss = { showScan = false }, onOpen = onOpenPrivateChat)
    if (showRequests) BrandRequestsSheet(viewModel, onDismiss = { showRequests = false }, onOpen = onOpenPrivateChat)
    if (showAntenna) BrandAntennaSheet(viewModel, onDismiss = { showAntenna = false })
    if (showRooms) {
        BrandRoomsSheet(
            viewModel = viewModel,
            onDismiss = { showRooms = false },
            onLocationNotesClick = null,
            elsewhereFirst = true,
            onRoomChosen = { showRooms = false; openRoom() },
        )
    }

    pendingDelete?.let { conversation ->
        DeleteConversationDialog(
            name = conversation.displayName,
            onDismiss = { pendingDelete = null },
            onConfirm = {
                pendingDelete = null
                scope.launch { viewModel.deletePrivateConversation(conversation.conversationID) }
            },
        )
    }
}

/** One conversation of the list with its swipe actions: read on one side; pin, mute and delete on the other. */
@Composable
private fun ConversationSwipeRow(
    conversation: ConversationSummary,
    byAntenna: Boolean,
    showDivider: Boolean,
    onToggleRead: () -> Unit,
    onTogglePinned: () -> Unit,
    onToggleMuted: () -> Unit,
    onDelete: () -> Unit,
    onOpen: () -> Unit,
) {
    PaperSwipeRow(
        startActions = listOf(
            PaperAction(
                label = stringResource(if (conversation.unreadCount > 0) R.string.brand_swipe_read else R.string.brand_swipe_unread),
                icon = Icons.Outlined.MarkEmailUnread,
                note = R.drawable.passmot_billet_abricot_2,
                ink = BrandPalette.Ink,
                onClick = onToggleRead,
            ),
        ),
        endActions = listOf(
            PaperAction(
                label = stringResource(if (conversation.isPinned) R.string.brand_swipe_unpin else R.string.brand_swipe_pin),
                icon = Icons.Outlined.PushPin,
                note = R.drawable.passmot_billet_foret_2,
                ink = BrandPalette.Ivory,
                onClick = onTogglePinned,
            ),
            PaperAction(
                label = stringResource(if (conversation.isMuted) R.string.brand_swipe_unmute else R.string.brand_swipe_mute),
                icon = Icons.Outlined.NotificationsOff,
                note = R.drawable.passmot_billet_abricot_3,
                ink = BrandPalette.Ink,
                onClick = onToggleMuted,
            ),
            PaperAction(
                label = stringResource(R.string.brand_swipe_delete),
                icon = Icons.Outlined.Delete,
                note = R.drawable.passmot_billet_brique_2,
                ink = Color.White,
                onClick = onDelete,
            ),
        ),
        onClick = onOpen,
    ) { onRowClick, rowModifier ->
        ConversationRow(
            modifier = rowModifier,
            name = conversation.displayName,
            preview = conversation.draft?.takeIf { it.isNotBlank() }
                ?: previewText(conversation.latestMessageType, conversation.latestMessagePreview),
            time = conversation.latestMessageAt,
            unread = conversation.unreadCount,
            byAntenna = byAntenna,
            variant = brandNoteVariant(conversation.displayName),
            showDivider = showDivider,
            isPinned = conversation.isPinned,
            isMuted = conversation.isMuted,
            onClick = onRowClick,
        )
    }
}

@Composable
private fun DeleteConversationDialog(name: String, onDismiss: () -> Unit, onConfirm: () -> Unit) {
    AlertDialog(
        onDismissRequest = onDismiss,
        title = { Text(stringResource(R.string.delete_conversation_title)) },
        text = { Text(stringResource(R.string.delete_conversation_message, name)) },
        confirmButton = {
            TextButton(onClick = onConfirm) {
                Text(stringResource(R.string.brand_swipe_delete), color = MaterialTheme.colorScheme.error)
            }
        },
        dismissButton = {
            TextButton(onClick = onDismiss) { Text(stringResource(android.R.string.cancel)) }
        },
    )
}

@Composable
private fun HomeBand(
    dark: Boolean,
    onTripleTapLogo: () -> Unit,
    settingsMenu: @Composable () -> Unit,
) {
    var logoTaps by remember { mutableIntStateOf(0) }
    var lastLogoTap by remember { mutableLongStateOf(0L) }
    Column {
        Column(
            Modifier
                .fillMaxWidth()
                .background(BrandPalette.Forest)
                .windowInsetsPadding(WindowInsets.statusBars)
                .padding(start = 20.dp, end = 12.dp, top = 12.dp, bottom = 10.dp),
        ) {
            Row(verticalAlignment = Alignment.CenterVertically) {
                Icon(
                    imageVector = passmotLogo(onForest = true),
                    contentDescription = stringResource(R.string.app_name),
                    tint = Color.Unspecified,
                    modifier = Modifier
                        .size(width = 42.dp, height = 33.dp)
                        // Three quick taps on the logo wipe everything at once.
                        .clickable(interactionSource = remember { MutableInteractionSource() }, indication = null) {
                            val now = SystemClock.uptimeMillis()
                            logoTaps = if (now - lastLogoTap < LOGO_TAP_WINDOW_MS) logoTaps + 1 else 1
                            lastLogoTap = now
                            if (logoTaps >= LOGO_TAPS_TO_WIPE) {
                                logoTaps = 0
                                onTripleTapLogo()
                            }
                        },
                )
                Text(
                    text = stringResource(R.string.brand_home_title),
                    color = BrandPalette.Ivory,
                    fontSize = 26.sp,
                    fontWeight = FontWeight.ExtraBold,
                    maxLines = 1,
                    overflow = TextOverflow.Ellipsis,
                    modifier = Modifier
                        .weight(1f)
                        .padding(horizontal = 10.dp)
                        .semantics { heading() },
                )
                settingsMenu()
            }
        }
        Box(Modifier.zIndex(1f)) { PaperEdge(dark) }
        BluetoothOffBanner()
    }
}

/** How tall the torn paper edge under a forest band shows. */
val BrandPaperEdgeHeight = 11.dp

/** Torn paper edge under a forest band, repeated across the width. */
@Composable
internal fun PaperEdge(dark: Boolean) {
    val edge = ImageBitmap.imageResource(if (dark) R.drawable.passmot_bandeau_bord_dark else R.drawable.passmot_bandeau_bord)
    Box(
        Modifier
            .fillMaxWidth()
            .height(BrandPaperEdgeHeight)
            // Overlap the band by 1 dp so no hairline shows between them.
            .offset(y = (-1).dp)
            .drawBehind {
                // Scale the tile to the strip height, then repeat it across the width.
                val tileWidth = edge.width * (size.height / edge.height)
                var x = 0f
                while (x < size.width) {
                    drawImage(
                        image = edge,
                        dstOffset = IntOffset(x.roundToInt(), 0),
                        dstSize = IntSize(tileWidth.roundToInt() + 1, size.height.roundToInt()),
                    )
                    x += tileWidth
                }
            }
    )
}

/** The Internet rooms of the place where the phone is, smallest area first. */
private val HomeAreaLevels = listOf(
    GeohashChannelLevel.BLOCK,
    GeohashChannelLevel.NEIGHBORHOOD,
    GeohashChannelLevel.CITY,
    GeohashChannelLevel.PROVINCE,
    GeohashChannelLevel.REGION,
)

/**
 * Public rooms. "Around me" (Bluetooth mesh) and "Farther away" (antenna) are listed like
 * conversations; the Internet rooms of the area are tiles, with "Elsewhere" for the room
 * selector; then a place opened from there and bitchat's bookmarks as favorites.
 */
@Composable
private fun PublicRoom(
    viewModel: ChatViewModel,
    meshCount: Int,
    onOpenRoom: () -> Unit,
    onShowAntenna: () -> Unit,
    onElsewhere: () -> Unit,
) {
    val context = LocalContext.current
    val locationManager = remember(context) { LocationChannelManager.getInstance(context) }
    val bookmarksStore = remember(context) { GeohashBookmarksStore.getInstance(context) }
    val bookmarks by bookmarksStore.bookmarks.collectAsStateWithLifecycle()
    val bookmarkNames by bookmarksStore.bookmarkNames.collectAsStateWithLifecycle()
    val selected by viewModel.selectedLocationChannel.collectAsStateWithLifecycle()
    LaunchedEffect(context) { BrandLocationChoice.load(context) }
    val locationDeclined by BrandLocationChoice.declined.collectAsStateWithLifecycle()
    val counts by viewModel.geohashParticipantCounts.collectAsStateWithLifecycle()
    val meshMessages by viewModel.messages.collectAsStateWithLifecycle()
    val channelMessages by viewModel.channelMessages.collectAsStateWithLifecycle()
    val current = (selected as? ChannelID.Location)?.channel
    val availableChannels by locationManager.availableChannels.collectAsStateWithLifecycle()
    val nearby = HomeAreaLevels.mapNotNull { level -> availableChannels.firstOrNull { it.level == level } }
    val favorites = bookmarks.filterNot { bookmark -> nearby.any { it.geohash == bookmark } }
    // The area tiles follow where the phone is, once the position is allowed.
    LifecycleResumeEffect(locationManager) {
        locationManager.refreshChannels()
        onPauseOrDispose {}
    }
    fun lastOf(geohash: String) = channelMessages[GEO_CHANNEL_PREFIX + geohash]?.lastOrNull { it.sender != UPSTREAM_SYSTEM_SENDER }
    val antenna by MeshmoLxmf.antenna.collectAsStateWithLifecycle()
    val antennaRoomOnline by MeshmoLxmf.roomOnline.collectAsStateWithLifecycle()
    val relayNearby by MeshmoRelay.nearby.collectAsStateWithLifecycle()
    val unread by viewModel.unreadChannelMessages.collectAsStateWithLifecycle()
    val openRoom = { MeshmoRoomChat.close(); onOpenRoom() }

    Column {
        Text(
            text = stringResource(R.string.brand_rooms_section),
            style = MaterialTheme.typography.titleLarge,
            fontWeight = FontWeight.ExtraBold,
            color = if (brandIsDark()) brandShades.title else MaterialTheme.colorScheme.onBackground,
            modifier = Modifier
                .padding(start = 20.dp, end = 20.dp, top = 18.dp, bottom = 8.dp)
                .semantics { heading() },
        )
        RoomRow(
            icon = Icons.Filled.Bluetooth,
            paper = BrandRoomPaper.FOREST,
            title = stringResource(R.string.brand_room_title),
            last = meshMessages.lastOrNull { it.sender != UPSTREAM_SYSTEM_SENDER },
            network = stringResource(R.string.brand_rooms_bluetooth, meshCount),
            networkColor = brandShades.network,
            onClick = { viewModel.selectLocationChannel(ChannelID.Mesh); openRoom() },
        )
        // "Plus loin", the public room carried by our antenna, a nearby Meshmo's (MeshmoRelay)
        // or, in debug builds, the local test interface. With none, the row is greyed and opens
        // the antenna screen.
        val hasAntenna = antenna != null || antennaRoomOnline || relayNearby != null
        val farLast = if (hasAntenna) channelMessages[MeshmoRoomRules.CHANNEL]?.lastOrNull() else null
        val nearbyText = relayNearby?.takeIf { antenna == null && farLast == null }
            ?.let { stringResource(R.string.brand_far_room_nearby, brandRelayDistance(it)) }
        val accent = brandShades.rust
        RoomRow(
            icon = brandAntennaIcon(),
            paper = BrandRoomPaper.APRICOT,
            dimmed = !hasAntenna,
            title = stringResource(R.string.brand_far_room_title),
            last = farLast,
            preview = if (hasAntenna) nearbyText else stringResource(R.string.brand_far_room_no_antenna),
            network = stringResource(R.string.brand_antenna_title),
            networkColor = if (hasAntenna) accent else MaterialTheme.colorScheme.onSurfaceVariant,
            unread = if (hasAntenna) unread[MeshmoRoomRules.CHANNEL] ?: 0 else 0,
            showDivider = false,
            onClick = { if (hasAntenna) { MeshmoRoomChat.open(); onOpenRoom() } else onShowAntenna() },
        )
        AreaTiles(
            nearby = nearby,
            counts = counts,
            currentGeohash = current?.geohash,
            onOpenArea = { area -> if (locationManager.selectNearby(area)) openRoom() },
            onElsewhere = onElsewhere,
            locationDeclined = locationDeclined,
            onDeclineLocation = { BrandLocationChoice.set(context, declined = true) },
        )
        if (current != null && current.geohash !in bookmarks && nearby.none { it.geohash == current.geohash }) {
            RoomRow(
                icon = Icons.Outlined.Public,
                paper = BrandRoomPaper.APRICOT,
                title = "#${current.geohash}",
                last = lastOf(current.geohash),
                network = stringResource(R.string.brand_rooms_internet, counts[current.geohash] ?: 0),
                networkColor = brandShades.rust,
                onClick = openRoom,
            )
        }
        favorites.forEach { bookmark ->
            RoomRow(
                icon = Icons.Filled.Star,
                paper = BrandRoomPaper.FOREST,
                title = bookmarkNames[bookmark] ?: "#$bookmark",
                last = lastOf(bookmark),
                network = stringResource(R.string.brand_rooms_internet, counts[bookmark] ?: 0),
                networkColor = brandShades.rust,
                onClick = { locationManager.selectManual(GeohashChannel(geohashLevel(bookmark), bookmark)); openRoom() },
            )
        }
    }
}

/**
 * The rooms of the street, neighborhood, city, region and country as square tiles, three per
 * line, then "Elsewhere". They need the approximate position: until there is one, a card
 * sends to the room selector, which asks for it, unless the person said "No thanks".
 */
@Composable
private fun AreaTiles(
    nearby: List<GeohashChannel>,
    counts: Map<String, Int>,
    currentGeohash: String?,
    onOpenArea: (GeohashChannel) -> Unit,
    onElsewhere: () -> Unit,
    locationDeclined: Boolean,
    onDeclineLocation: () -> Unit,
) {
    val line = brandShades.line
    Column(
        verticalArrangement = Arrangement.spacedBy(8.dp),
        modifier = Modifier.padding(start = 20.dp, end = 20.dp, top = 10.dp, bottom = 8.dp),
    ) {
        Text(
            text = stringResource(R.string.brand_rooms_sheet_nearby),
            color = MaterialTheme.colorScheme.onSurfaceVariant,
            fontSize = 13.sp,
            fontWeight = FontWeight.Bold,
            modifier = Modifier.semantics { heading() },
        )
        if (nearby.isEmpty() && !locationDeclined) {
            Column(
                verticalArrangement = Arrangement.spacedBy(10.dp),
                modifier = Modifier
                    .fillMaxWidth()
                    .background(MaterialTheme.colorScheme.surfaceVariant, RoundedCornerShape(16.dp))
                    .padding(14.dp),
            ) {
                Text(
                    text = stringResource(R.string.brand_rooms_sheet_location_explainer),
                    color = MaterialTheme.colorScheme.onSurfaceVariant,
                    fontSize = 14.sp,
                )
                Row(horizontalArrangement = Arrangement.spacedBy(24.dp)) {
                    TextButton(onClick = onElsewhere, contentPadding = PaddingValues(0.dp)) {
                        Text(stringResource(R.string.brand_rooms_sheet_enable_location), fontWeight = FontWeight.Bold)
                    }
                    TextButton(onClick = onDeclineLocation, contentPadding = PaddingValues(0.dp)) {
                        Text(
                            stringResource(R.string.brand_location_decline),
                            color = MaterialTheme.colorScheme.onSurfaceVariant,
                            fontWeight = FontWeight.Bold,
                        )
                    }
                }
            }
        }
        // Five areas and "Elsewhere": two lines of three.
        val tiles: List<GeohashChannel?> = nearby + listOf(null)
        tiles.chunked(3).forEach { row ->
            Row(horizontalArrangement = Arrangement.spacedBy(8.dp), modifier = Modifier.fillMaxWidth()) {
                row.forEach { area ->
                    if (area == null) {
                        AreaTile(
                            icon = Icons.Outlined.Place,
                            title = stringResource(R.string.brand_rooms_elsewhere),
                            caption = stringResource(R.string.brand_rooms_elsewhere_hint),
                            border = brandShades.muted,
                            dashed = true,
                            modifier = Modifier.weight(1f),
                            onClick = onElsewhere,
                        )
                    } else {
                        // People are only counted while the room selector is open, as upstream.
                        val count = counts[area.geohash]
                        AreaTile(
                            icon = areaIcon(area.level),
                            title = stringResource(levelName(area.level)),
                            caption = count?.let { pluralStringResource(R.plurals.brand_rooms_people, it, it) }.orEmpty(),
                            border = if (area.geohash == currentGeohash) BrandPalette.Apricot else line,
                            selected = area.geohash == currentGeohash,
                            modifier = Modifier.weight(1f),
                            onClick = { onOpenArea(area) },
                        )
                    }
                }
                repeat(3 - row.size) { Spacer(Modifier.weight(1f)) }
            }
        }
    }
}

@Composable
private fun AreaTile(
    icon: ImageVector,
    title: String,
    caption: String,
    border: Color,
    modifier: Modifier = Modifier,
    selected: Boolean = false,
    dashed: Boolean = false,
    onClick: () -> Unit,
) {
    val shape = RoundedCornerShape(16.dp)
    Column(
        horizontalAlignment = Alignment.CenterHorizontally,
        verticalArrangement = Arrangement.spacedBy(4.dp, Alignment.CenterVertically),
        modifier = modifier
            .heightIn(min = 104.dp)
            .clip(shape)
            .then(
                if (dashed) {
                    Modifier.drawBehind {
                        drawRoundRect(
                            color = border.copy(alpha = 0.5f),
                            cornerRadius = CornerRadius(16.dp.toPx()),
                            style = Stroke(1.dp.toPx(), pathEffect = PathEffect.dashPathEffect(floatArrayOf(4.dp.toPx(), 4.dp.toPx()))),
                        )
                    }
                } else {
                    Modifier
                        .background(MaterialTheme.colorScheme.surfaceVariant, shape)
                        .border(if (selected) 2.dp else 1.dp, border, shape)
                }
            )
            .clickable(onClick = onClick)
            .semantics { this.selected = selected }
            .padding(6.dp),
    ) {
        Box(
            contentAlignment = Alignment.Center,
            modifier = Modifier
                .size(38.dp)
                .background(if (dashed) Color.Transparent else MaterialTheme.colorScheme.background, CircleShape),
        ) {
            Icon(icon, contentDescription = null, tint = MaterialTheme.colorScheme.primary, modifier = Modifier.size(20.dp))
        }
        Text(
            text = title,
            color = MaterialTheme.colorScheme.onBackground,
            fontSize = 14.sp,
            fontWeight = FontWeight.Bold,
            maxLines = 1,
            overflow = TextOverflow.Ellipsis,
        )
        if (caption.isNotEmpty()) {
            Text(
                text = caption,
                color = MaterialTheme.colorScheme.onSurfaceVariant,
                fontSize = 12.sp,
                maxLines = 1,
                overflow = TextOverflow.Ellipsis,
            )
        }
    }
}

private fun areaIcon(level: GeohashChannelLevel): ImageVector = when (level) {
    GeohashChannelLevel.BUILDING, GeohashChannelLevel.BLOCK -> Icons.Outlined.Signpost
    GeohashChannelLevel.NEIGHBORHOOD -> Icons.Outlined.Home
    GeohashChannelLevel.CITY -> Icons.Outlined.LocationCity
    GeohashChannelLevel.PROVINCE -> Icons.Outlined.Map
    GeohashChannelLevel.REGION -> Icons.Outlined.Flag
}

@Composable
private fun RoomRow(
    icon: ImageVector,
    paper: BrandRoomPaper,
    /** A room that cannot be opened yet: its round is faded. */
    dimmed: Boolean = false,
    title: String,
    last: BitchatMessage?,
    network: String,
    networkColor: Color,
    unread: Int = 0,
    /** Shown in place of the last message, for a room that cannot be opened yet. */
    preview: String? = null,
    showDivider: Boolean = true,
    onClick: () -> Unit,
) {
    Column {
        Row(
            verticalAlignment = Alignment.CenterVertically,
            horizontalArrangement = Arrangement.spacedBy(14.dp),
            modifier = Modifier
                .fillMaxWidth()
                .clickable(onClick = onClick)
                .heightIn(min = 72.dp)
                .padding(horizontal = 20.dp, vertical = 12.dp),
        ) {
            // As wide as a person's note, so that every name starts on the same line.
            Box(contentAlignment = Alignment.Center, modifier = Modifier.size(48.dp)) {
                BrandRoomDisc(paper, icon, dimmed = dimmed)
            }
            Column(Modifier.weight(1f)) {
                Text(
                    text = title,
                    color = MaterialTheme.colorScheme.onBackground,
                    fontSize = 16.sp,
                    fontWeight = FontWeight.Bold,
                    maxLines = 1,
                    overflow = TextOverflow.Ellipsis,
                )
                Text(
                    text = preview
                        ?: last?.let { stringResource(R.string.brand_rooms_preview, it.sender, previewText(it.type, it.content)) }
                        ?: stringResource(R.string.brand_rooms_no_message),
                    color = MaterialTheme.colorScheme.onSurfaceVariant,
                    fontSize = 14.sp,
                    maxLines = 1,
                    overflow = TextOverflow.Ellipsis,
                )
            }
            Column(horizontalAlignment = Alignment.End, verticalArrangement = Arrangement.spacedBy(4.dp)) {
                if (last != null) {
                    Text(text = shortTime(last.timestamp.time), color = MaterialTheme.colorScheme.onSurfaceVariant, fontSize = 12.sp)
                }
                Text(text = network, color = networkColor, fontSize = 11.sp, fontWeight = FontWeight.Bold)
                if (unread > 0) UnreadBadge(unread)
            }
        }
        if (showDivider) RowDivider()
    }
}

/** The thin line under a row; it starts under the name, past the picture. */
@Composable
internal fun RowDivider() {
    HorizontalDivider(
        thickness = 1.dp,
        color = brandShades.line,
        modifier = Modifier.padding(start = 82.dp, end = 20.dp),
    )
}

/**
 * What a list shows of a message of [type]. Media messages carry a file reference as content
 * upstream: the kind of message is named instead, and anything else shows [text].
 */
@Composable
private fun previewText(type: BitchatMessageType, text: String): String = when (type) {
    BitchatMessageType.Audio -> stringResource(R.string.brand_preview_voice)
    BitchatMessageType.Image -> stringResource(R.string.brand_preview_photo)
    BitchatMessageType.File -> stringResource(R.string.brand_preview_file)
    else -> text
}

internal fun shortTime(time: Long): String =
    if (DateUtils.isToday(time)) DateFormat.getTimeInstance(DateFormat.SHORT).format(Date(time))
    else DateFormat.getDateInstance(DateFormat.SHORT).format(Date(time))

/** One conversation on plain paper; a thin line separates it from the next. */
@Composable
private fun ConversationRow(
    modifier: Modifier,
    name: String,
    preview: String,
    time: Long,
    unread: Int,
    /** The latest exchange of this conversation went by antenna. */
    byAntenna: Boolean,
    variant: Int,
    showDivider: Boolean,
    isPinned: Boolean,
    isMuted: Boolean,
    onClick: () -> Unit,
) {
    Column {
        Row(
            verticalAlignment = Alignment.CenterVertically,
            horizontalArrangement = Arrangement.spacedBy(14.dp),
            modifier = modifier
                .fillMaxWidth()
                .clickable(onClick = onClick)
                .heightIn(min = 72.dp)
                .padding(horizontal = 20.dp, vertical = 12.dp),
        ) {
            Billet(name = name, variant = variant, size = 48.dp)
            Column(Modifier.weight(1f)) {
                Row(verticalAlignment = Alignment.CenterVertically, horizontalArrangement = Arrangement.spacedBy(4.dp)) {
                    Text(
                        text = name,
                        color = MaterialTheme.colorScheme.onBackground,
                        fontSize = 16.sp,
                        fontWeight = if (unread > 0) FontWeight.ExtraBold else FontWeight.SemiBold,
                        maxLines = 1,
                        overflow = TextOverflow.Ellipsis,
                        modifier = Modifier.weight(1f, fill = false),
                    )
                    if (isPinned) {
                        Icon(Icons.Filled.PushPin, contentDescription = stringResource(R.string.brand_info_symbol_pinned), tint = brandShades.rust, modifier = Modifier.size(13.dp))
                    }
                    if (isMuted) {
                        Icon(Icons.Outlined.NotificationsOff, contentDescription = stringResource(R.string.brand_info_symbol_muted), tint = MaterialTheme.colorScheme.onSurfaceVariant, modifier = Modifier.size(13.dp))
                    }
                }
                Text(
                    text = preview,
                    color = MaterialTheme.colorScheme.onSurfaceVariant,
                    fontSize = 15.sp,
                    maxLines = 1,
                    overflow = TextOverflow.Ellipsis,
                )
            }
            Column(horizontalAlignment = Alignment.End, verticalArrangement = Arrangement.spacedBy(6.dp)) {
                if (time > 0) {
                    Text(
                        text = shortTime(time),
                        color = if (unread > 0) brandShades.rust else MaterialTheme.colorScheme.onSurfaceVariant,
                        fontSize = 12.sp,
                        fontWeight = if (unread > 0) FontWeight.SemiBold else FontWeight.Normal,
                    )
                }
                if (unread > 0) {
                    UnreadBadge(unread)
                } else if (byAntenna) {
                    // Same mark as the "Plus loin" room row.
                    Text(
                        text = stringResource(R.string.brand_antenna_title),
                        color = brandShades.rust,
                        fontSize = 11.sp,
                        fontWeight = FontWeight.Bold,
                    )
                }
            }
        }
        if (showDivider) RowDivider()
    }
}

/** Count of unread messages on an apricot disc, for a conversation or a room. */
@Composable
internal fun UnreadBadge(unread: Int) {
    val spoken = pluralStringResource(R.plurals.brand_unread, unread, unread)
    Box(
        contentAlignment = Alignment.Center,
        modifier = Modifier
            .clearAndSetSemantics { contentDescription = spoken }
            .heightIn(min = 22.dp)
            .widthIn(min = 22.dp)
            .background(BrandPalette.Apricot, CircleShape)
            .padding(horizontal = 6.dp),
    ) {
        Text(unread.toString(), color = BrandPalette.Ink, fontSize = 12.sp, fontWeight = FontWeight.Bold)
    }
}

/** A person's paper note, used by the conversation header too. */
@Composable
internal fun BrandNote(name: String, size: Dp) {
    Billet(
        name = name,
        variant = brandNoteVariant(name),
        size = size,
    )
}

/**
 * Which note a person gets, from the hash of their name: 2 colours by 3 cuts, the same on
 * every screen and on the iPhone client (`BrandNoteView.variant`). Never negative: the
 * absolute value of Int.MIN_VALUE is itself negative, and a nickname can hash to it.
 */
internal fun brandNoteVariant(key: String): Int = abs(key.hashCode()).coerceAtLeast(0)

/** Initial on a small torn paper note, slightly tilted like the notes in the asset pack. */
@Composable
private fun Billet(name: String, variant: Int, size: Dp, modifier: Modifier = Modifier) {
    val forest = variant % 2 == 0
    val cut = variant / 2 % 3 + 1
    val image = when {
        forest && brandPaleNotes() -> "passmot_billet_foret_${cut}_dark"
        forest -> "passmot_billet_foret_$cut"
        else -> "passmot_billet_abricot_$cut"
    }
    val res = remember(image) { BILLETS.getValue(image) }
    Box(contentAlignment = Alignment.Center, modifier = modifier.size(size)) {
        Image(
            painter = painterResource(res),
            contentDescription = null,
            contentScale = ContentScale.Fit,
            modifier = Modifier
                .size(size)
                .rotate(if (variant / 6 % 2 == 0) -4f else 3f),
        )
        val ink = if (forest) BrandPalette.Ivory else BrandPalette.Ink
        if (isDefaultNickname(name)) {
            // Default "anonNNNN" names carry no initial worth showing: a plain silhouette instead.
            Icon(Icons.Filled.Person, contentDescription = null, tint = ink.copy(alpha = 0.8f), modifier = Modifier.size(size * 0.5f))
        } else {
            Text(
                text = name.trim().firstOrNull()?.uppercase() ?: "?",
                color = ink,
                fontSize = (size.value * 0.4f).sp,
                fontWeight = FontWeight.Bold,
            )
        }
    }
}

private val DEFAULT_NICKNAME = Regex("^anon\\d{3,}(#\\w+)?$", RegexOption.IGNORE_CASE)

/** True for the random "anonNNNN" names bitchat assigns, and for names not announced yet. */
internal fun isDefaultNickname(name: String): Boolean =
    name.isBlank() || name.trim() == "?" || DEFAULT_NICKNAME.matches(name.trim())

private val BILLETS = mapOf(
    "passmot_billet_foret_1" to R.drawable.passmot_billet_foret_1,
    "passmot_billet_foret_2" to R.drawable.passmot_billet_foret_2,
    "passmot_billet_foret_3" to R.drawable.passmot_billet_foret_3,
    "passmot_billet_foret_1_dark" to R.drawable.passmot_billet_foret_1_dark,
    "passmot_billet_foret_2_dark" to R.drawable.passmot_billet_foret_2_dark,
    "passmot_billet_foret_3_dark" to R.drawable.passmot_billet_foret_3_dark,
    "passmot_billet_abricot_1" to R.drawable.passmot_billet_abricot_1,
    "passmot_billet_abricot_2" to R.drawable.passmot_billet_abricot_2,
    "passmot_billet_abricot_3" to R.drawable.passmot_billet_abricot_3,
)

@Composable
private fun EmptyConversations() {
    Column(
        horizontalAlignment = Alignment.CenterHorizontally,
        verticalArrangement = Arrangement.spacedBy(12.dp),
        modifier = Modifier
            .fillMaxWidth()
            .padding(horizontal = 32.dp, vertical = 16.dp),
    ) {
        Image(
            painter = painterResource(R.drawable.passmot_illustration_personne_a_portee),
            contentDescription = null,
            contentScale = ContentScale.Fit,
            modifier = Modifier
                .fillMaxWidth()
                .heightIn(max = 170.dp),
        )
        Text(
            text = stringResource(R.string.brand_home_empty),
            style = MaterialTheme.typography.bodyLarge,
            color = MaterialTheme.colorScheme.onSurfaceVariant,
        )
    }
}

/**
 * "No thanks" on the home position card: the card stays hidden. Location can still be turned
 * on in Settings, under Location, which brings the card back.
 */
object BrandLocationChoice {
    private const val PREFS = "meshmo_home"
    private const val DECLINED_KEY = "location_declined"
    private val _declined = MutableStateFlow(false)
    val declined: StateFlow<Boolean> = _declined

    fun load(context: Context) {
        _declined.value = prefs(context).getBoolean(DECLINED_KEY, false)
    }

    fun set(context: Context, declined: Boolean) {
        prefs(context).edit().putBoolean(DECLINED_KEY, declined).apply()
        _declined.value = declined
    }

    private fun prefs(context: Context) = context.applicationContext.getSharedPreferences(PREFS, Context.MODE_PRIVATE)
}
