package com.bitchat.android.brand

import androidx.compose.foundation.background
import androidx.compose.foundation.clickable
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.RowScope
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.height
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.size
import androidx.compose.foundation.shape.CircleShape
import androidx.compose.material.icons.Icons
import androidx.compose.material.icons.automirrored.filled.ArrowBack
import androidx.compose.material.icons.filled.Groups
import androidx.compose.material.icons.filled.KeyboardArrowDown
import androidx.compose.material.icons.filled.Lock
import androidx.compose.material3.Icon
import androidx.compose.material3.IconButton
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.Text
import androidx.compose.runtime.Composable
import androidx.compose.runtime.getValue
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.graphics.vector.ImageVector
import androidx.compose.ui.res.pluralStringResource
import androidx.compose.ui.res.stringResource
import androidx.compose.ui.semantics.heading
import androidx.compose.ui.semantics.semantics
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.text.style.TextOverflow
import androidx.compose.ui.unit.Dp
import androidx.compose.ui.unit.dp
import androidx.compose.ui.unit.sp
import androidx.lifecycle.compose.collectAsStateWithLifecycle
import com.bitchat.android.R
import com.bitchat.android.geohash.ChannelID
import com.bitchat.android.ui.ChatViewModel

/**
 * Public room header in the Meshmo conversation style: back to home, room name, who is in range.
 * The location-channel and people controls come from upstream through [actions].
 */
@Composable
fun BrandRoomHeader(
    viewModel: ChatViewModel,
    height: Dp,
    onBack: () -> Unit,
    /** Opens bitchat's room selector (mesh, areas, saved places). */
    onSelectRoom: () -> Unit,
    actions: @Composable RowScope.() -> Unit,
) {
    val connectedPeers by viewModel.connectedPeers.collectAsStateWithLifecycle()
    val location by viewModel.selectedLocationChannel.collectAsStateWithLifecycle()
    val count = connectedPeers.count { it != viewModel.myPeerID }
    val geohash = (location as? ChannelID.Location)?.channel?.geohash

    HeaderRow(height = height, onBack = onBack, backLabel = stringResource(R.string.brand_header_back_home), actions = actions) {
        HeaderBadge(Icons.Filled.Groups)
        TitleBlock(
            title = geohash?.let { "#$it" } ?: stringResource(R.string.brand_room_title),
            subtitle = when {
                geohash != null -> stringResource(R.string.brand_room_area_subtitle)
                count == 0 -> stringResource(R.string.brand_room_subtitle_none)
                else -> pluralStringResource(R.plurals.brand_room_subtitle, count, count)
            },
            onClick = onSelectRoom,
            onClickLabel = stringResource(R.string.brand_room_select),
        )
    }
}

/**
 * Header of the public antenna room "Plus loin": back to home, the antenna mark, the room
 * name and how it travels. The room has no selector and no people list.
 */
@Composable
fun BrandFarRoomHeader(height: Dp, onBack: () -> Unit) {
    HeaderRow(height = height, onBack = onBack, backLabel = stringResource(R.string.brand_header_back_home), actions = {}) {
        HeaderBadge(brandAntennaIcon())
        Column(Modifier.weight(1f)) {
            Text(
                text = stringResource(R.string.brand_far_room_title),
                fontSize = 16.sp,
                fontWeight = FontWeight.Bold,
                color = MaterialTheme.colorScheme.onBackground,
                maxLines = 1,
                overflow = TextOverflow.Ellipsis,
                modifier = Modifier.semantics { heading() },
            )
            // Through our antenna, or a nearby Meshmo's and how far it is.
            val antenna by MeshmoLxmf.antenna.collectAsStateWithLifecycle()
            val nearby by MeshmoRelay.nearby.collectAsStateWithLifecycle()
            val relayed = nearby?.takeIf { antenna == null }
            Text(
                text = if (relayed != null) stringResource(R.string.brand_far_room_nearby, brandRelayDistance(relayed))
                    else stringResource(R.string.brand_far_room_subtitle),
                fontSize = 12.sp,
                color = MaterialTheme.colorScheme.onSurfaceVariant,
                maxLines = 1,
                overflow = TextOverflow.Ellipsis,
            )
        }
    }
}

/**
 * Private conversation header: back, the person's note, name and connection state.
 * Tapping the note or the name opens [onShowDetails] (security verification), as on iOS.
 */
@Composable
fun BrandConversationHeader(
    title: String,
    sessionState: String?,
    isConnected: Boolean,
    overInternet: Boolean,
    height: Dp,
    onBack: () -> Unit,
    onShowDetails: (() -> Unit)? = null,
    /** The latest delivery of this conversation went by antenna (LXMF, end-to-end encrypted). */
    byAntenna: Boolean = false,
    /** The person of this antenna conversation is blocked. */
    blocked: Boolean = false,
    actions: @Composable RowScope.() -> Unit,
) {
    val status = stringResource(
        when {
            blocked -> R.string.brand_antenna_chat_blocked
            byAntenna -> R.string.brand_dm_status_antenna
            else -> when (brandPrivateStatus(sessionState, isConnected, overInternet)) {
                BrandPrivateStatus.INTERNET -> R.string.brand_dm_status_internet
                BrandPrivateStatus.SECURED -> R.string.brand_dm_status_encrypted_in_range
                BrandPrivateStatus.ENCRYPTED_OFFLINE -> R.string.brand_dm_status_encrypted_offline
                BrandPrivateStatus.CONNECTING -> R.string.brand_dm_status_connecting
                BrandPrivateStatus.NEARBY -> R.string.brand_dm_status_in_range
                BrandPrivateStatus.OFFLINE -> R.string.brand_dm_status_out_of_range
            }
        }
    )
    HeaderRow(height = height, onBack = onBack, backLabel = stringResource(R.string.brand_header_back), actions = actions) {
        val detailsLabel = stringResource(R.string.verify_title)
        Row(
            verticalAlignment = Alignment.CenterVertically,
            horizontalArrangement = Arrangement.spacedBy(8.dp),
            modifier = Modifier
                .weight(1f)
                .then(
                    if (onShowDetails != null) {
                        Modifier.clickable(onClickLabel = detailsLabel, onClick = onShowDetails)
                    } else {
                        Modifier
                    }
                ),
        ) {
            BrandNote(name = title, size = 38.dp)
            Column(Modifier.weight(1f)) {
                Text(
                    text = title,
                    fontSize = 16.sp,
                    fontWeight = FontWeight.Bold,
                    color = MaterialTheme.colorScheme.onBackground,
                    maxLines = 1,
                    overflow = TextOverflow.Ellipsis,
                    modifier = Modifier.semantics { heading() },
                )
                Row(verticalAlignment = Alignment.CenterVertically, horizontalArrangement = Arrangement.spacedBy(4.dp)) {
                    if (!blocked && (sessionState == NOISE_SESSION_ESTABLISHED || byAntenna)) {
                        Icon(Icons.Filled.Lock, contentDescription = null, tint = BrandPalette.Rust, modifier = Modifier.size(12.dp))
                    }
                    Text(
                        text = status,
                        fontSize = 12.sp,
                        color = MaterialTheme.colorScheme.onSurfaceVariant,
                        maxLines = 1,
                        overflow = TextOverflow.Ellipsis,
                    )
                }
            }
        }
    }
}

/**
 * Private group header: back, the group mark, its name and how it is protected. Tapping the
 * name opens [onShowGroup], the group's page.
 */
@Composable
fun BrandGroupHeader(
    name: String,
    height: Dp,
    onBack: () -> Unit,
    onShowGroup: () -> Unit,
    actions: @Composable RowScope.() -> Unit,
) {
    HeaderRow(height = height, onBack = onBack, backLabel = stringResource(R.string.brand_header_back), actions = actions) {
        Row(
            verticalAlignment = Alignment.CenterVertically,
            horizontalArrangement = Arrangement.spacedBy(8.dp),
            modifier = Modifier
                .weight(1f)
                .clickable(onClickLabel = stringResource(R.string.brand_group_manage), onClick = onShowGroup),
        ) {
            BrandGroupMark(38.dp)
            Column(Modifier.weight(1f)) {
                Text(
                    text = name,
                    fontSize = 16.sp,
                    fontWeight = FontWeight.Bold,
                    color = MaterialTheme.colorScheme.onBackground,
                    maxLines = 1,
                    overflow = TextOverflow.Ellipsis,
                    modifier = Modifier.semantics { heading() },
                )
                Row(verticalAlignment = Alignment.CenterVertically, horizontalArrangement = Arrangement.spacedBy(4.dp)) {
                    Icon(Icons.Filled.Lock, contentDescription = null, tint = BrandPalette.Rust, modifier = Modifier.size(12.dp))
                    Text(
                        text = stringResource(R.string.brand_group_status),
                        fontSize = 12.sp,
                        color = MaterialTheme.colorScheme.onSurfaceVariant,
                        maxLines = 1,
                        overflow = TextOverflow.Ellipsis,
                    )
                }
            }
        }
    }
}

/** The round apricot mark of a room, left of its name. */
@Composable
private fun HeaderBadge(icon: ImageVector) {
    Box(
        contentAlignment = Alignment.Center,
        modifier = Modifier
            .size(38.dp)
            .background(BrandPalette.Apricot, CircleShape),
    ) {
        Icon(icon, contentDescription = null, tint = BrandPalette.Ink, modifier = Modifier.size(22.dp))
    }
}

@Composable
private fun HeaderRow(
    height: Dp,
    onBack: () -> Unit,
    backLabel: String,
    actions: @Composable RowScope.() -> Unit,
    content: @Composable RowScope.() -> Unit,
) {
    Row(
        verticalAlignment = Alignment.CenterVertically,
        horizontalArrangement = Arrangement.spacedBy(8.dp),
        modifier = Modifier
            .fillMaxWidth()
            .height(height)
            .padding(end = 4.dp),
    ) {
        IconButton(onClick = onBack) {
            Icon(Icons.AutoMirrored.Filled.ArrowBack, contentDescription = backLabel, tint = MaterialTheme.colorScheme.primary)
        }
        content()
        Row(verticalAlignment = Alignment.CenterVertically, content = actions)
    }
}

@Composable
private fun RowScope.TitleBlock(title: String, subtitle: String, onClick: () -> Unit, onClickLabel: String) {
    Column(
        Modifier
            .weight(1f)
            .clickable(onClickLabel = onClickLabel, onClick = onClick),
    ) {
        Row(verticalAlignment = Alignment.CenterVertically, horizontalArrangement = Arrangement.spacedBy(4.dp)) {
            Text(
                text = title,
                fontSize = 16.sp,
                fontWeight = FontWeight.Bold,
                color = MaterialTheme.colorScheme.onBackground,
                maxLines = 1,
                overflow = TextOverflow.Ellipsis,
                modifier = Modifier
                    .weight(1f, fill = false)
                    .semantics { heading() },
            )
            Icon(Icons.Filled.KeyboardArrowDown, contentDescription = null, tint = MaterialTheme.colorScheme.primary, modifier = Modifier.size(16.dp))
        }
        Text(
            text = subtitle,
            fontSize = 12.sp,
            color = MaterialTheme.colorScheme.onSurfaceVariant,
            maxLines = 1,
            overflow = TextOverflow.Ellipsis,
        )
    }
}
