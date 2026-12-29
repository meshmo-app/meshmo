package com.bitchat.android.brand

import androidx.compose.foundation.background
import androidx.compose.foundation.border
import androidx.compose.foundation.clickable
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.size
import androidx.compose.foundation.layout.widthIn
import androidx.compose.foundation.shape.CircleShape
import androidx.compose.material.icons.Icons
import androidx.compose.material.icons.filled.Refresh
import androidx.compose.material3.Icon
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.Text
import androidx.compose.runtime.Composable
import androidx.compose.runtime.remember
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.clip
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.layout.Layout
import androidx.compose.ui.res.stringResource
import androidx.compose.ui.semantics.Role
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.unit.dp
import androidx.compose.ui.unit.sp
import com.bitchat.android.R
import com.bitchat.android.model.BitchatMessage
import com.bitchat.android.model.BitchatMessageType
import com.bitchat.android.model.DeliveryStatus
import com.bitchat.android.ui.ChatViewModel
import com.bitchat.android.ui.theme.BitchatFontFamily

private val ButtonSize = 44.dp
private val ButtonGap = 8.dp
/** What a long reason wraps at under a photo, which is up to 300 dp wide. */
private val FailureWidth = 260.dp
private val DangerOnForest = Color(0xFFFF9D94)
private val DangerOnApricot = Color(0xFF8B1912)

/** [BrandOutgoing] of a conversation or a room, null where nothing can be sent. */
@Composable
fun rememberBrandOutgoing(viewModel: ChatViewModel, peerID: String?, channel: String?, name: String, blocked: Boolean = false): BrandOutgoing? =
    remember(viewModel, peerID, channel, name, blocked) {
        if (blocked) null else BrandOutgoing(viewModel, peerID, channel, name)
    }

/** The place of [message] can send it again, and its file is still on the phone. */
@Composable
private fun canResend(message: BitchatMessage): Boolean {
    val outgoing = LocalBrandOutgoing.current ?: return false
    return remember(message, outgoing) { outgoing.canResend(message) && BrandSends.hasFile(message) }
}

/**
 * The row of a bubble: mine at the end, the others' at the start. A message of mine that did not
 * leave has a round button on its left to send it again.
 */
@Composable
fun BrandBubbleBox(message: BitchatMessage, isSelf: Boolean, modifier: Modifier = Modifier, bubble: @Composable () -> Unit) {
    // Its place stays while the message is on its way again, so that the bubble does not move.
    val button: @Composable () -> Unit = { Box(Modifier.size(ButtonSize)) { BrandResendButton(message) } }
    BrandBubbleRow(isSelf, modifier, button.takeIf { isSelf && canResend(message) }, bubble)
}

@Composable
internal fun BrandBubbleRow(isSelf: Boolean, modifier: Modifier, button: (@Composable () -> Unit)?, bubble: @Composable () -> Unit) {
    Layout(
        content = {
            Box(modifier) { bubble() }
            button?.invoke()
        },
        modifier = Modifier.fillMaxWidth(),
    ) { measurables, constraints ->
        val beside = measurables.getOrNull(1)?.measure(constraints.copy(minWidth = 0, minHeight = 0))
        val taken = if (beside == null) 0 else beside.width + ButtonGap.roundToPx()
        val box = measurables[0].measure(
            constraints.copy(minWidth = 0, minHeight = 0, maxWidth = (constraints.maxWidth - taken).coerceAtLeast(0)),
        )
        val height = maxOf(box.height, beside?.height ?: 0)
        layout(constraints.maxWidth, height) {
            val start = if (isSelf) constraints.maxWidth - box.width else 0
            box.placeRelative(start, (height - box.height) / 2)
            beside?.placeRelative(start - taken, (height - beside.height) / 2)
        }
    }
}

/** Sends a failed [message] again. Nothing once it is on its way, nor for any other message. */
@Composable
fun BrandResendButton(message: BitchatMessage, modifier: Modifier = Modifier) {
    val outgoing = LocalBrandOutgoing.current
    if (outgoing == null || !canResend(message) || BrandSends.isResending(message.id)) return
    val label = stringResource(R.string.brand_resend)
    Box(
        contentAlignment = Alignment.Center,
        modifier = modifier
            .size(ButtonSize)
            .clip(CircleShape)
            .background(brandShades.card)
            .border(1.dp, brandShades.line, CircleShape)
            .clickable(onClickLabel = label, role = Role.Button) { outgoing.resend(message) },
    ) {
        Icon(Icons.Filled.Refresh, contentDescription = label, tint = brandShades.accent, modifier = Modifier.size(22.dp))
    }
}

/** Why a message of mine did not leave, inside its bubble and above the time. */
@Composable
fun BrandSendFailureLine(message: BitchatMessage, isSelf: Boolean) {
    if (isSelf) FailureText(message, if (brandShades.onMineDark) DangerOnForest else DangerOnApricot)
}

/** Under a file, which has no bubble: why it did not leave, or how far it got. */
@Composable
fun BrandFileMarks(message: BitchatMessage) {
    Column(horizontalAlignment = Alignment.End, verticalArrangement = Arrangement.spacedBy(2.dp)) {
        FailureText(message, MaterialTheme.colorScheme.error)
        BrandDeliveryMarks(message, strong = MaterialTheme.colorScheme.onSurface, quiet = MaterialTheme.colorScheme.onSurfaceVariant)
    }
}

@Composable
private fun FailureText(message: BitchatMessage, color: Color) {
    val reason = (message.deliveryStatus as? DeliveryStatus.Failed)?.reason ?: return
    if (BrandSends.isResending(message.id)) return
    Text(
        text = stringResource(BrandSendFailure.of(message.type, reason).text),
        color = color,
        fontSize = 14.sp,
        lineHeight = 19.sp,
        fontWeight = FontWeight.Medium,
        fontFamily = BitchatFontFamily,
        modifier = Modifier
            .then(if (message.type == BitchatMessageType.Message) Modifier else Modifier.widthIn(max = FailureWidth))
            .padding(top = 2.dp),
    )
}
