package com.bitchat.android.brand

import androidx.compose.animation.AnimatedVisibility
import androidx.compose.animation.core.FastOutSlowInEasing
import androidx.compose.animation.core.tween
import androidx.compose.animation.fadeIn
import androidx.compose.animation.fadeOut
import androidx.compose.animation.slideInVertically
import androidx.compose.animation.slideOutVertically
import androidx.compose.foundation.BorderStroke
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.defaultMinSize
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.size
import androidx.compose.foundation.shape.CircleShape
import androidx.compose.material.icons.Icons
import androidx.compose.material.icons.filled.ArrowDownward
import androidx.compose.material3.Icon
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.Surface
import androidx.compose.material3.Text
import androidx.compose.runtime.Composable
import androidx.compose.runtime.LaunchedEffect
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableIntStateOf
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.rememberUpdatedState
import androidx.compose.runtime.setValue
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.res.pluralStringResource
import androidx.compose.ui.res.stringResource
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.unit.dp
import com.bitchat.android.R
import com.bitchat.android.model.BitchatMessage
import com.bitchat.android.ui.isFromSelf
import com.bitchat.android.ui.theme.BitchatMotion

/** The button back to the latest message, with how many arrived below while reading higher up. */
@Composable
fun BrandJumpToLatest(scrolledUp: Boolean, newCount: Int, onClick: () -> Unit, modifier: Modifier = Modifier) {
    val visible = scrolledUp || newCount > 0
    // The count stays as it was while the button fades out.
    var shownCount by remember { mutableIntStateOf(0) }
    LaunchedEffect(visible, newCount) { if (visible) shownCount = newCount }
    AnimatedVisibility(
        visible = visible,
        enter = slideInVertically(tween(BitchatMotion.STANDARD_MS, easing = FastOutSlowInEasing)) { it / 2 } +
            fadeIn(tween(BitchatMotion.STANDARD_MS)),
        exit = slideOutVertically(tween(BitchatMotion.QUICK_MS, easing = FastOutSlowInEasing)) { it / 2 } +
            fadeOut(tween(BitchatMotion.QUICK_MS)),
        modifier = modifier,
    ) {
        val colorScheme = MaterialTheme.colorScheme
        Surface(
            onClick = onClick,
            shape = CircleShape,
            color = colorScheme.surfaceContainer,
            contentColor = colorScheme.primary,
            shadowElevation = 6.dp,
            border = BorderStroke(1.dp, colorScheme.primary),
        ) {
            Row(
                modifier = Modifier
                    .defaultMinSize(minWidth = 48.dp, minHeight = 48.dp)
                    .padding(horizontal = if (shownCount > 0) 16.dp else 0.dp),
                horizontalArrangement = Arrangement.spacedBy(8.dp, Alignment.CenterHorizontally),
                verticalAlignment = Alignment.CenterVertically,
            ) {
                Icon(
                    imageVector = Icons.Filled.ArrowDownward,
                    contentDescription = stringResource(R.string.cd_scroll_to_bottom),
                    modifier = Modifier.size(22.dp),
                )
                if (shownCount > 0) {
                    Text(
                        text = pluralStringResource(R.plurals.brand_new_messages_below, shownCount, shownCount),
                        style = MaterialTheme.typography.labelLarge,
                        fontWeight = FontWeight.SemiBold,
                    )
                }
            }
        }
    }
}

/** Reports how many messages arrived since the reader of [conversationKey] left the bottom. */
@Composable
fun BrandNewBelow(
    messages: List<BitchatMessage>,
    conversationKey: Any?,
    atBottom: Boolean,
    nickname: String,
    myPeerID: String,
    onChanged: (Int) -> Unit,
) {
    val report by rememberUpdatedState(onChanged)
    var seen by remember(conversationKey) { mutableStateOf(emptySet<String>()) }
    LaunchedEffect(conversationKey, atBottom, messages.size, messages.lastOrNull()?.id) {
        if (atBottom) seen = messages.mapTo(HashSet(messages.size)) { it.id }
        report(if (atBottom) 0 else newBelow(messages, seen, nickname, myPeerID))
    }
}

/** Messages from other people that are not in [seen]. */
internal fun newBelow(messages: List<BitchatMessage>, seen: Set<String>, nickname: String, myPeerID: String): Int =
    messages.count { it.id !in seen && it.sender != "system" && !it.isFromSelf(nickname, myPeerID) }
