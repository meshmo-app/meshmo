package com.bitchat.android.brand

import androidx.compose.foundation.background
import androidx.compose.foundation.border
import androidx.compose.foundation.clickable
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.heightIn
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.size
import androidx.compose.foundation.shape.CircleShape
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.material.icons.Icons
import androidx.compose.material.icons.filled.Star
import androidx.compose.material.icons.outlined.StarOutline
import androidx.compose.material3.Icon
import androidx.compose.material3.IconButton
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.Text
import androidx.compose.runtime.Composable
import androidx.compose.runtime.getValue
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.res.stringResource
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.text.style.TextOverflow
import androidx.compose.ui.unit.dp
import androidx.compose.ui.unit.sp
import androidx.lifecycle.compose.collectAsStateWithLifecycle
import com.bitchat.android.R
import com.bitchat.android.ui.ChatViewModel

/**
 * People in range, in the Meshmo style: note, name, how they are reached and a write button.
 * Favorites keep their star; blocking stays on the message actions.
 */
@Composable
fun BrandPeopleSection(
    modifier: Modifier,
    peers: List<String>,
    peerNicknames: Map<String, String>,
    viewModel: ChatViewModel,
    onWrite: (String) -> Unit,
) {
    val peerDirect by viewModel.peerDirect.collectAsStateWithLifecycle()
    val aliases = rememberBrandAliases()
    val favorites by viewModel.favoritePeers.collectAsStateWithLifecycle()
    val unread by viewModel.unreadPrivateMessages.collectAsStateWithLifecycle()

    Column(modifier = modifier.fillMaxWidth()) {
        Text(
            text = stringResource(R.string.brand_people_section).uppercase(),
            fontSize = 13.sp,
            fontWeight = FontWeight.SemiBold,
            color = MaterialTheme.colorScheme.onSurfaceVariant,
            modifier = Modifier.padding(horizontal = 16.dp, vertical = 6.dp),
        )
        if (peers.isEmpty()) {
            Text(
                text = stringResource(R.string.brand_home_nobody),
                style = MaterialTheme.typography.bodyLarge,
                color = MaterialTheme.colorScheme.onSurfaceVariant,
                modifier = Modifier.padding(horizontal = 16.dp, vertical = 8.dp),
            )
        }
        peers.forEach { peerID ->
            val name = BrandAliases.of(viewModel, peerID, aliases) ?: peerNicknames[peerID] ?: peerID.take(8)
            val direct = peerDirect[peerID] == true
            // favoritePeers holds fingerprints; the view model resolves a peer to it.
            val isFavorite = favorites.isNotEmpty() && viewModel.isFavorite(peerID)
            Row(
                verticalAlignment = Alignment.CenterVertically,
                horizontalArrangement = Arrangement.spacedBy(12.dp),
                modifier = Modifier
                    .fillMaxWidth()
                    .clickable { onWrite(peerID) }
                    .heightIn(min = 64.dp)
                    .padding(horizontal = 16.dp, vertical = 8.dp),
            ) {
                BrandNote(name = name, size = 44.dp)
                Column(Modifier.weight(1f)) {
                    Text(
                        text = name,
                        fontSize = 16.sp,
                        fontWeight = if (peerID in unread) FontWeight.ExtraBold else FontWeight.SemiBold,
                        color = MaterialTheme.colorScheme.onBackground,
                        maxLines = 1,
                        overflow = TextOverflow.Ellipsis,
                    )
                    Row(verticalAlignment = Alignment.CenterVertically, horizontalArrangement = Arrangement.spacedBy(6.dp)) {
                        Box(
                            Modifier
                                .size(8.dp)
                                .background(if (direct) Color(0xFF2E8B57) else BrandPalette.Stone, CircleShape)
                        )
                        Text(
                            text = stringResource(if (direct) R.string.brand_people_direct else R.string.brand_people_relayed),
                            fontSize = 13.sp,
                            color = MaterialTheme.colorScheme.onSurfaceVariant,
                        )
                    }
                }
                IconButton(onClick = { viewModel.toggleFavorite(peerID) }) {
                    Icon(
                        imageVector = if (isFavorite) Icons.Filled.Star else Icons.Outlined.StarOutline,
                        contentDescription = stringResource(if (isFavorite) R.string.cd_remove_favorite else R.string.cd_add_favorite),
                        tint = if (isFavorite) MaterialTheme.colorScheme.tertiary else MaterialTheme.colorScheme.onSurfaceVariant,
                    )
                }
                Text(
                    text = stringResource(R.string.brand_home_write),
                    color = MaterialTheme.colorScheme.primary,
                    fontSize = 14.sp,
                    fontWeight = FontWeight.SemiBold,
                    modifier = Modifier
                        .border(1.5.dp, MaterialTheme.colorScheme.primary, RoundedCornerShape(50))
                        .clickable { onWrite(peerID) }
                        .padding(horizontal = 14.dp, vertical = 8.dp),
                )
            }
        }
    }
}
