package com.bitchat.android.brand

import androidx.compose.foundation.background
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.IntrinsicSize
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.fillMaxHeight
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.height
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.width
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.material.icons.Icons
import androidx.compose.material.icons.outlined.Block
import androidx.compose.material.icons.outlined.ContentCopy
import androidx.compose.material3.ExperimentalMaterial3Api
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
import androidx.compose.ui.draw.clip
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.platform.LocalClipboardManager
import androidx.compose.ui.platform.LocalContext
import androidx.compose.ui.res.stringResource
import androidx.compose.ui.semantics.LiveRegionMode
import androidx.compose.ui.semantics.heading
import androidx.compose.ui.semantics.liveRegion
import androidx.compose.ui.semantics.semantics
import androidx.compose.ui.text.AnnotatedString
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.text.style.TextOverflow
import androidx.compose.ui.unit.dp
import androidx.compose.ui.unit.sp
import androidx.lifecycle.compose.collectAsStateWithLifecycle
import com.bitchat.android.R
import com.bitchat.android.core.ui.component.sheet.BitchatBottomSheet
import com.bitchat.android.model.BitchatMessage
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
class BrandAntennaChat internal constructor(private val peerID: String) {
    val address: String = peerID.removePrefix(MeshmoLxmfLinkRules.LXMF_CONTACT_PREFIX)
    var blocked by mutableStateOf(false)
        internal set
    internal var selected by mutableStateOf<BitchatMessage?>(null)
    internal var busy by mutableStateOf(false)

    /** Long-press on a message: only the other person's messages open the sheet. */
    fun select(message: BitchatMessage) {
        if (message.senderPeerID == peerID) selected = message
    }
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
private fun antennaName(title: String, chat: BrandAntennaChat): String =
    BrandBlockedRules.conversationName(title) ?: BrandBlockedRules.shortKey(chat.address)

/**
 * Actions on a received message of an antenna conversation: copy it, block its author by
 * antenna and in the public room. Shows nothing until a message is long-pressed.
 */
@OptIn(ExperimentalMaterial3Api::class)
@Composable
fun BrandAntennaMessageSheet(chat: BrandAntennaChat?, viewModel: ChatViewModel, title: String) {
    val message = chat?.selected ?: return
    val context = LocalContext.current
    val clipboard = LocalClipboardManager.current
    val scope = rememberCoroutineScope()
    val dark = brandIsDark()
    val name = antennaName(title, chat)
    val dismiss = { chat.selected = null }

    BitchatBottomSheet(onDismissRequest = dismiss) {
        Column(
            Modifier
                .fillMaxWidth()
                .background(if (dark) BrandPalette.Night else BrandPalette.Ivory)
                .padding(top = 8.dp, bottom = 28.dp),
        ) {
            Text(
                text = name,
                fontSize = 20.sp,
                fontWeight = FontWeight.ExtraBold,
                color = if (dark) BrandPalette.Ivory else BrandPalette.Ink,
                maxLines = 1,
                overflow = TextOverflow.Ellipsis,
                modifier = Modifier
                    .padding(horizontal = 20.dp)
                    .semantics { heading() },
            )
            // The message, quoted.
            Row(
                horizontalArrangement = Arrangement.spacedBy(10.dp),
                modifier = Modifier
                    .padding(start = 20.dp, end = 20.dp, top = 8.dp, bottom = 8.dp)
                    .height(IntrinsicSize.Min),
            ) {
                Box(
                    Modifier
                        .width(3.dp)
                        .fillMaxHeight()
                        .clip(RoundedCornerShape(2.dp))
                        .background(BrandPalette.Apricot),
                )
                Text(
                    text = message.content,
                    fontSize = 14.sp,
                    lineHeight = 19.sp,
                    color = SettingsMuted,
                    maxLines = 3,
                    overflow = TextOverflow.Ellipsis,
                )
            }
            FarRoomAction(
                icon = Icons.Outlined.ContentCopy,
                title = stringResource(R.string.brand_far_room_copy),
                dark = dark,
                enabled = !chat.busy,
                onClick = {
                    clipboard.setText(AnnotatedString(message.content))
                    dismiss()
                },
            )
            FarRoomAction(
                icon = Icons.Outlined.Block,
                title = stringResource(R.string.brand_antenna_chat_block, name),
                hint = stringResource(R.string.brand_antenna_chat_block_hint),
                dark = dark,
                enabled = !chat.busy && !chat.blocked,
                danger = true,
                onClick = {
                    chat.busy = true
                    scope.launch {
                        try {
                            val people = BrandBlockedPeople.of(context, viewModel)
                            val blocked = withContext(Dispatchers.IO) {
                                runCatching {
                                    val key = BrandBlockedPeople.publicKeyFor(context, chat.address)
                                    people.blockAntenna(chat.address, key, BrandBlockedRules.conversationName(title))
                                }.getOrDefault(false)
                            }
                            // Their messages already shown in the public room go too.
                            if (blocked) MeshmoRoomChat.removeAuthor(chat.address)
                        } finally {
                            // Closing the sheet cancels this scope, and the flag outlives the sheet.
                            chat.busy = false
                        }
                        dismiss()
                    }
                },
            )
        }
    }
}

/** Replaces the composer of a blocked antenna conversation: who is blocked, and "Unblock". */
@Composable
fun BrandAntennaBlockedBar(chat: BrandAntennaChat, viewModel: ChatViewModel, title: String) {
    val context = LocalContext.current
    val scope = rememberCoroutineScope()
    val dark = brandIsDark()
    Column(Modifier.fillMaxWidth().background(if (dark) BrandPalette.NightCard else Color.White)) {
        Box(Modifier.fillMaxWidth().height(1.dp).background(SettingsLine))
        Row(
            verticalAlignment = Alignment.CenterVertically,
            horizontalArrangement = Arrangement.spacedBy(12.dp),
            modifier = Modifier
                .fillMaxWidth()
                .padding(horizontal = 16.dp, vertical = 10.dp),
        ) {
            Text(
                text = stringResource(R.string.brand_antenna_chat_blocked_bar, antennaName(title, chat)),
                fontSize = 14.sp,
                lineHeight = 19.sp,
                color = if (dark) BrandPalette.Ivory else BrandPalette.Ink,
                modifier = Modifier
                    .weight(1f)
                    .semantics { liveRegion = LiveRegionMode.Polite },
            )
            BrandOutlinedPill(
                text = stringResource(R.string.brand_blocked_unblock),
                enabled = !chat.busy,
                onClick = {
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
                },
            )
        }
    }
}
