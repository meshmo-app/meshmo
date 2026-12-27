package com.bitchat.android.brand

import android.os.SystemClock
import androidx.compose.foundation.clickable
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.heightIn
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.size
import androidx.compose.material3.Icon
import androidx.compose.material3.Text
import androidx.compose.runtime.Composable
import androidx.compose.runtime.LaunchedEffect
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableLongStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.setValue
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.graphics.vector.ImageVector
import androidx.compose.ui.res.stringResource
import androidx.compose.ui.semantics.LiveRegionMode
import androidx.compose.ui.semantics.Role
import androidx.compose.ui.semantics.liveRegion
import androidx.compose.ui.semantics.semantics
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.unit.dp
import androidx.compose.ui.unit.sp
import androidx.lifecycle.compose.collectAsStateWithLifecycle
import com.bitchat.android.R
import kotlinx.coroutines.delay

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

@Composable
internal fun FarRoomAction(
    icon: ImageVector,
    title: String,
    enabled: Boolean,
    onClick: () -> Unit,
    hint: String? = null,
    danger: Boolean = false,
) {
    val ink = when {
        danger -> SettingsDanger
        else -> brandShades.text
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
