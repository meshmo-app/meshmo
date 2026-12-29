package com.bitchat.android.brand

import androidx.compose.foundation.background
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.height
import androidx.compose.foundation.layout.padding
import androidx.compose.material.icons.outlined.Block
import androidx.compose.material3.Text
import androidx.compose.runtime.Composable
import androidx.compose.runtime.LaunchedEffect
import androidx.compose.runtime.Stable
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.rememberCoroutineScope
import androidx.compose.runtime.setValue
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.platform.LocalContext
import androidx.compose.ui.res.stringResource
import androidx.compose.ui.semantics.LiveRegionMode
import androidx.compose.ui.semantics.liveRegion
import androidx.compose.ui.semantics.semantics
import androidx.compose.ui.unit.dp
import androidx.compose.ui.unit.sp
import androidx.lifecycle.compose.collectAsStateWithLifecycle
import com.bitchat.android.R
import com.bitchat.android.ui.ChatViewModel
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.launch
import kotlinx.coroutines.withContext

/**
 * Block state of an antenna conversation (LXMF only: opened from a scanned code or from
 * "Write privately" in the public antenna room). Conversations with a Bluetooth person keep
 * upstream's block and never get one of these.
 */
@Stable
class BrandAntennaChat internal constructor(peerID: String) {
    val address: String = peerID.removePrefix(MeshmoLxmfLinkRules.LXMF_CONTACT_PREFIX)
    var blocked by mutableStateOf(false)
        internal set
    internal var busy by mutableStateOf(false)
}

/** The block state of [peerID]'s conversation, or null when it is not an antenna-only one. */
@Composable
fun rememberBrandAntennaChat(peerID: String): BrandAntennaChat? {
    if (!MeshmoLxmfLinkRules.isLxmfOnlyContact(peerID)) return null
    val context = LocalContext.current
    val chat = remember(peerID) { BrandAntennaChat(peerID) }
    val generation by MeshmoLxmf.blockGeneration.collectAsStateWithLifecycle()
    LaunchedEffect(chat, generation) {
        chat.blocked = withContext(Dispatchers.IO) { MeshmoLxmf.isBlocked(context, chat.address) }
    }
    return chat
}

/** Name of the person in the conversation titled [title]; the short address without one. */
internal fun brandAntennaName(title: String, chat: BrandAntennaChat): String =
    BrandBlockedRules.conversationName(title) ?: BrandBlockedRules.shortKey(chat.address)

/** Replaces the composer of a blocked antenna conversation: who is blocked, and "Unblock". */
@Composable
fun BrandAntennaBlockedBar(chat: BrandAntennaChat, viewModel: ChatViewModel, title: String) {
    val context = LocalContext.current
    val scope = rememberCoroutineScope()
    BrandBlockedBar(brandAntennaName(title, chat), enabled = !chat.busy) {
        chat.busy = true
        scope.launch {
            try {
                withContext(Dispatchers.IO) {
                    runCatching { BrandBlockedPeople.of(context, viewModel).unblockAntenna(chat.address) }
                }
            } finally {
                // The bar leaves the screen once unblocked, which cancels this scope.
                chat.busy = false
            }
        }
    }
}

/** Where the composer would be: [name] is blocked, and "Unblock". */
@Composable
internal fun BrandBlockedBar(name: String, enabled: Boolean = true, onUnblock: () -> Unit) {
    Column(Modifier.fillMaxWidth().background(brandShades.card)) {
        Box(Modifier.fillMaxWidth().height(1.dp).background(SettingsLine))
        Row(
            verticalAlignment = Alignment.CenterVertically,
            horizontalArrangement = Arrangement.spacedBy(12.dp),
            modifier = Modifier
                .fillMaxWidth()
                .padding(horizontal = 16.dp, vertical = 10.dp),
        ) {
            Text(
                text = stringResource(R.string.brand_antenna_chat_blocked_bar, name),
                fontSize = 14.sp,
                lineHeight = 19.sp,
                color = brandShades.text,
                modifier = Modifier
                    .weight(1f)
                    .semantics { liveRegion = LiveRegionMode.Polite },
            )
            BrandOutlinedPill(
                text = stringResource(R.string.brand_blocked_unblock),
                enabled = enabled,
                onClick = onUnblock,
            )
        }
    }
}
