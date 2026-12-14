package com.bitchat.android.brand

import android.os.SystemClock
import androidx.compose.foundation.background
import androidx.compose.foundation.clickable
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.heightIn
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.size
import androidx.compose.material.icons.Icons
import androidx.compose.material.icons.outlined.Block
import androidx.compose.material.icons.outlined.ContentCopy
import androidx.compose.material3.ExperimentalMaterial3Api
import androidx.compose.material3.Icon
import androidx.compose.material3.Text
import androidx.compose.runtime.Composable
import androidx.compose.runtime.LaunchedEffect
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableLongStateOf
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.rememberCoroutineScope
import androidx.compose.runtime.setValue
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.graphics.vector.ImageVector
import androidx.compose.ui.platform.LocalClipboardManager
import androidx.compose.ui.platform.LocalContext
import androidx.compose.ui.res.stringResource
import androidx.compose.ui.semantics.LiveRegionMode
import androidx.compose.ui.semantics.Role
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
import kotlinx.coroutines.delay
import kotlinx.coroutines.launch

private const val NOTICE_MS = 5_000L
/** How often the countdown of the wait between 2 messages is read again. */
private const val WAIT_TICK_MS = 250L

/** Seconds left of the 30 s wait between 2 room messages, counted down while on screen. */
@Composable
private fun rememberRoomWaitSeconds(): Int {
    val last by MeshmoRoomChat.lastSendAt.collectAsStateWithLifecycle()
    var now by remember { mutableLongStateOf(SystemClock.elapsedRealtime()) }
    LaunchedEffect(last) {
        while (true) {
            now = SystemClock.elapsedRealtime()
            if (MeshmoRoomRules.waitSeconds(last?.let { now - it }) == 0) break
            delay(WAIT_TICK_MS)
        }
    }
    return MeshmoRoomRules.waitSeconds(last?.let { now - it })
}

/**
 * What the composer may do with [text] in the public antenna room, before any attempt to
 * send, and the seconds left of the wait between 2 messages.
 */
@Composable
private fun farRoomGate(text: String): Pair<MeshmoRoomRules.Gate, Int> {
    val online by MeshmoLxmf.roomOnline.collectAsStateWithLifecycle()
    val addressReady by MeshmoLxmf.stampReady.collectAsStateWithLifecycle()
    val wait = rememberRoomWaitSeconds()
    // The gate only asks whether the wait is over: any time inside the spacing stands for "not yet".
    val sinceLastSend = if (wait > 0) 0L else null
    return MeshmoRoomRules.gate(text.trim(), online, addressReady, sinceLastSend) to wait
}

/**
 * The line above the composer of the public antenna room "Plus loin": who can read the room,
 * or why a message cannot leave. Draws nothing for any other [channel].
 */
@Composable
fun BrandFarRoomNotice(channel: String?, text: String) {
    if (!MeshmoRoomRules.isRoom(channel)) return
    val (gate, wait) = farRoomGate(text)
    val notice by MeshmoRoomChat.notice.collectAsStateWithLifecycle()
    LaunchedEffect(notice) {
        if (notice != null) {
            delay(NOTICE_MS)
            MeshmoRoomChat.clearNotice()
        }
    }
    val warning = when {
        gate == MeshmoRoomRules.Gate.OFFLINE -> stringResource(R.string.brand_far_room_offline)
        gate == MeshmoRoomRules.Gate.PREPARING -> stringResource(R.string.brand_antenna_address_preparing)
        gate == MeshmoRoomRules.Gate.TOO_LONG -> stringResource(R.string.brand_far_room_too_long)
        // Sending stays off during the wait, and this line says until when.
        wait > 0 -> stringResource(R.string.brand_far_room_wait_countdown, wait)
        notice == MeshmoRoomChat.Notice.COMMAND -> stringResource(R.string.brand_far_room_no_commands)
        notice == MeshmoRoomChat.Notice.WAIT -> stringResource(R.string.brand_far_room_wait)
        notice == MeshmoRoomChat.Notice.FAILED -> stringResource(R.string.brand_far_room_failed)
        else -> null
    }
    Text(
        text = warning ?: stringResource(R.string.brand_far_room_reminder),
        // Rust on light paper, apricot on dark only.
        color = if (warning != null) SettingsRust else SettingsMuted,
        fontSize = 13.sp,
        lineHeight = 17.sp,
        fontWeight = if (warning != null) FontWeight.SemiBold else FontWeight.Normal,
        modifier = Modifier
            .fillMaxWidth()
            .padding(start = 16.dp, end = 16.dp, top = 8.dp)
            .semantics { if (warning != null) liveRegion = LiveRegionMode.Polite },
    )
}

/** False while the send button must stay off in the public antenna room; true anywhere else. */
@Composable
fun brandFarRoomCanSend(channel: String?, text: String): Boolean {
    if (!MeshmoRoomRules.isRoom(channel)) return true
    val (gate, wait) = farRoomGate(text)
    return wait == 0 && !MeshmoRoomRules.blocksComposer(gate)
}

/**
 * Actions on a message of the public antenna room: copy it, write privately to its author by
 * antenna, block the author. Returns false, and shows nothing, for a message of any other
 * room, which keeps bitchat's own sheet.
 */
@OptIn(ExperimentalMaterial3Api::class)
@Composable
fun brandFarRoomUserSheet(message: BitchatMessage?, viewModel: ChatViewModel, onDismiss: () -> Unit): Boolean {
    if (message == null || !MeshmoRoomRules.isRoom(message.channel)) return false
    val context = LocalContext.current
    val clipboard = LocalClipboardManager.current
    val scope = rememberCoroutineScope()
    val dark = brandIsDark()
    var busy by remember { mutableStateOf(false) }
    // Name of the contact that already has the author's address, once "Write privately" found one.
    var linkedTo by remember(message) { mutableStateOf<String?>(null) }
    // Own messages and authors whose key is no longer known can only be copied.
    val canAct = remember(message) { MeshmoRoomChat.hasAuthor(message) }

    BitchatBottomSheet(onDismissRequest = onDismiss) {
        Column(
            Modifier
                .fillMaxWidth()
                .background(if (dark) BrandPalette.Night else BrandPalette.Ivory)
                .padding(top = 8.dp, bottom = 28.dp),
        ) {
            Text(
                text = message.sender,
                fontSize = 20.sp,
                fontWeight = FontWeight.ExtraBold,
                color = if (dark) BrandPalette.Ivory else BrandPalette.Ink,
                maxLines = 1,
                overflow = TextOverflow.Ellipsis,
                modifier = Modifier
                    .padding(horizontal = 20.dp)
                    .semantics { heading() },
            )
            Text(
                text = message.content,
                fontSize = 14.sp,
                lineHeight = 19.sp,
                color = SettingsMuted,
                maxLines = 2,
                overflow = TextOverflow.Ellipsis,
                modifier = Modifier.padding(start = 20.dp, end = 20.dp, top = 4.dp, bottom = 8.dp),
            )
            FarRoomAction(
                icon = Icons.Outlined.ContentCopy,
                title = stringResource(R.string.brand_far_room_copy),
                dark = dark,
                enabled = !busy,
                onClick = {
                    clipboard.setText(AnnotatedString(message.content))
                    onDismiss()
                },
            )
            if (canAct) {
                FarRoomAction(
                    icon = brandAntennaIcon(),
                    title = stringResource(R.string.brand_far_room_write_private),
                    hint = stringResource(R.string.brand_far_room_write_private_hint),
                    dark = dark,
                    enabled = !busy,
                    onClick = {
                        busy = true
                        scope.launch {
                            when (val scan = MeshmoRoomChat.privateConversation(context, message)) {
                                is MeshmoLxmf.Scan.Open -> {
                                    viewModel.showPrivateChatSheet(scan.conversation)
                                    onDismiss()
                                }
                                // Never opened in silence: the sheet says who has this address.
                                is MeshmoLxmf.Scan.LinkedTo -> {
                                    linkedTo = MeshmoLxmf.conversationName(scan.contact)
                                    busy = false
                                }
                                MeshmoLxmf.Scan.Refused -> onDismiss()
                            }
                        }
                    },
                )
                linkedTo?.let { name ->
                    Text(
                        text = stringResource(R.string.brand_lxmf_address_linked, name),
                        fontSize = 13.sp,
                        lineHeight = 17.sp,
                        fontWeight = FontWeight.SemiBold,
                        color = SettingsRust,
                        modifier = Modifier
                            .padding(start = 58.dp, end = 20.dp, bottom = 8.dp)
                            .semantics { liveRegion = LiveRegionMode.Polite },
                    )
                }
                FarRoomAction(
                    icon = Icons.Outlined.Block,
                    title = stringResource(R.string.brand_far_room_block),
                    hint = stringResource(R.string.brand_far_room_block_hint),
                    dark = dark,
                    enabled = !busy,
                    danger = true,
                    onClick = {
                        busy = true
                        scope.launch {
                            MeshmoRoomChat.block(context, message)
                            onDismiss()
                        }
                    },
                )
            }
        }
    }
    return true
}

@Composable
internal fun FarRoomAction(
    icon: ImageVector,
    title: String,
    dark: Boolean,
    enabled: Boolean,
    onClick: () -> Unit,
    hint: String? = null,
    danger: Boolean = false,
) {
    val ink = when {
        danger -> SettingsDanger
        dark -> BrandPalette.Ivory
        else -> BrandPalette.Ink
    }
    Row(
        verticalAlignment = Alignment.CenterVertically,
        horizontalArrangement = Arrangement.spacedBy(16.dp),
        modifier = Modifier
            .fillMaxWidth()
            .clickable(enabled = enabled, role = Role.Button, onClick = onClick)
            .heightIn(min = 56.dp)
            .padding(horizontal = 20.dp, vertical = 8.dp),
    ) {
        Icon(icon, contentDescription = null, tint = ink, modifier = Modifier.size(22.dp))
        Column(Modifier.weight(1f)) {
            Text(text = title, fontSize = 16.sp, fontWeight = FontWeight.SemiBold, color = ink)
            if (hint != null) Text(text = hint, fontSize = 13.sp, lineHeight = 17.sp, color = SettingsMuted)
        }
    }
}
