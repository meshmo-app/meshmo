package com.bitchat.android.brand

import androidx.compose.foundation.Canvas
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.size
import androidx.compose.material.icons.Icons
import androidx.compose.material.icons.filled.Bluetooth
import androidx.compose.material3.Icon
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.Text
import androidx.compose.runtime.Composable
import androidx.compose.runtime.getValue
import androidx.compose.runtime.remember
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.graphics.Path
import androidx.compose.ui.graphics.StrokeCap
import androidx.compose.ui.graphics.StrokeJoin
import androidx.compose.ui.graphics.drawscope.Stroke
import androidx.compose.ui.platform.LocalContext
import androidx.compose.ui.platform.LocalDensity
import androidx.compose.ui.res.stringResource
import androidx.compose.ui.semantics.clearAndSetSemantics
import androidx.compose.ui.semantics.contentDescription
import androidx.compose.ui.unit.Dp
import androidx.compose.ui.unit.dp
import androidx.compose.ui.unit.sp
import androidx.lifecycle.compose.collectAsStateWithLifecycle
import com.bitchat.android.R
import com.bitchat.android.model.BitchatMessage
import com.bitchat.android.model.DeliveryStatus
import com.bitchat.android.ui.CHAT_TIMESTAMP_PATTERN
import com.bitchat.android.ui.formatTextMessageMetadata
import com.bitchat.android.ui.theme.BASE_FONT_SIZE
import com.bitchat.android.ui.theme.BitchatFontFamily
import java.text.DateFormat
import java.text.SimpleDateFormat
import java.util.Locale
import kotlinx.coroutines.flow.distinctUntilChanged
import kotlinx.coroutines.flow.map

/**
 * What the footer of one of my private messages ends with. One pale check when it is sent, two
 * when it is delivered, two heavier ones in the color of the time when it is read.
 */
internal sealed interface BrandDeliveryMark {
    data object Sending : BrandDeliveryMark
    data class Checks(val count: Int, val bold: Boolean) : BrandDeliveryMark
    data object Failed : BrandDeliveryMark
    data class Members(val reached: Int, val total: Int) : BrandDeliveryMark

    companion object {
        fun of(status: DeliveryStatus): BrandDeliveryMark = when (status) {
            is DeliveryStatus.Sending -> Sending
            is DeliveryStatus.Sent -> Checks(1, bold = false)
            is DeliveryStatus.Delivered -> Checks(2, bold = false)
            is DeliveryStatus.Read -> Checks(2, bold = true)
            is DeliveryStatus.Failed -> Failed
            is DeliveryStatus.PartiallyDelivered -> Members(status.reached, status.total)
        }
    }
}

/**
 * The last line of a bubble, on the right: the time and, for my private messages, the way they
 * went (Bluetooth or antenna) and how far they got. Called from upstream's message bubbles.
 */
@Composable
fun BrandMessageFooter(message: BitchatMessage, isSelf: Boolean, timeFormatter: SimpleDateFormat, modifier: Modifier = Modifier) {
    BrandBubbleTheme(isSelf) {
        val colors = brandBubbleColors(isSelf, MaterialTheme.colorScheme)
        Row(
            horizontalArrangement = Arrangement.spacedBy(5.dp),
            verticalAlignment = Alignment.CenterVertically,
            modifier = modifier,
        ) {
            Text(
                text = formatTextMessageMetadata(message, timeFormatter).text,
                color = colors.meta,
                fontSize = (BASE_FONT_SIZE - 4).sp,
                fontFamily = BitchatFontFamily,
                maxLines = 1,
            )
            if (isSelf && message.isPrivate) BrandDeliveryMarks(message, strong = colors.text, quiet = colors.meta)
        }
    }
}

/** The way one of my private messages went, then how far it got. Screen readers get it in words. */
@Composable
fun BrandDeliveryMarks(message: BitchatMessage, strong: Color, quiet: Color) {
    val receiptsOn by BrandReadReceipts.flow(LocalContext.current).collectAsStateWithLifecycle()
    val id = message.id
    val status = if (BrandSends.isResending(id)) DeliveryStatus.Sending
        else BrandReadReceipts.shown(message.deliveryStatus ?: return, receiptsOn)
    // Said in words above the time (BrandSendFailureLine).
    if (status is DeliveryStatus.Failed) return
    val record by remember(id) { MeshmoRoutes.records.map { it[id] }.distinctUntilChanged() }
        .collectAsStateWithLifecycle(initialValue = MeshmoRoutes.records.value[id])
    val route = MeshmoRouteRules.label(message.acknowledged(), record)
    val spoken = listOfNotNull(spokenStatus(status), route?.let { stringResource(it.words) }).joinToString(", ")
    val size = with(LocalDensity.current) { 11.sp.toDp() }

    Row(
        horizontalArrangement = Arrangement.spacedBy(4.dp),
        verticalAlignment = Alignment.CenterVertically,
        modifier = Modifier.clearAndSetSemantics { contentDescription = spoken },
    ) {
        route?.let {
            val icon = if (it == MeshmoRouteLabel.DELIVERED_BLUETOOTH) Icons.Filled.Bluetooth else brandAntennaIcon()
            Icon(icon, contentDescription = null, tint = quiet, modifier = Modifier.size(size * 1.2f))
        }
        when (val mark = BrandDeliveryMark.of(status)) {
            BrandDeliveryMark.Sending -> SendingCircle(quiet, size)
            is BrandDeliveryMark.Checks -> Checks(mark.count, mark.bold, if (mark.bold) quiet else strong.copy(alpha = 0.5f), size)
            BrandDeliveryMark.Failed -> Unit
            is BrandDeliveryMark.Members -> {
                Checks(1, bold = false, quiet, size)
                Text("${mark.reached}/${mark.total}", color = quiet, fontSize = 10.sp, maxLines = 1)
            }
        }
    }
}

private val MeshmoRouteLabel.words: Int
    get() = when (this) {
        MeshmoRouteLabel.DELIVERED_BLUETOOTH -> R.string.brand_route_bluetooth
        MeshmoRouteLabel.DELIVERED_ANTENNA -> R.string.brand_route_antenna
        MeshmoRouteLabel.ANTENNA_PENDING -> R.string.brand_route_antenna_pending
    }

@Composable
private fun spokenStatus(status: DeliveryStatus): String = when (status) {
    is DeliveryStatus.Sending -> stringResource(R.string.brand_delivery_sending)
    is DeliveryStatus.Sent -> stringResource(R.string.brand_delivery_sent)
    is DeliveryStatus.Delivered -> stringResource(R.string.brand_delivery_delivered)
    is DeliveryStatus.Read -> stringResource(R.string.brand_delivery_read)
    is DeliveryStatus.Failed -> stringResource(R.string.brand_delivery_failed)
    is DeliveryStatus.PartiallyDelivered -> stringResource(R.string.brand_delivery_members, status.reached, status.total)
}

@Composable
private fun SendingCircle(color: Color, size: Dp) = Canvas(Modifier.size(size)) {
    val line = this.size.minDimension * 0.1f
    drawCircle(color, radius = this.size.minDimension / 2 - line, style = Stroke(line))
}

/** [count] checks side by side, the second one tucked against the first. */
@Composable
private fun Checks(count: Int, bold: Boolean, color: Color, size: Dp) {
    val step = 0.55f
    Canvas(Modifier.size(width = size * (1f + step * (count - 1)), height = size)) {
        val side = this.size.height
        val stroke = Stroke(side * if (bold) 0.125f else 0.09f, cap = StrokeCap.Round, join = StrokeJoin.Round)
        repeat(count) { index ->
            val x = side * step * index
            val check = Path().apply {
                moveTo(x + side * 0.14f, side * 0.56f)
                lineTo(x + side * 0.38f, side * 0.82f)
                lineTo(x + side * 0.86f, side * 0.2f)
            }
            drawPath(check, color, style = stroke)
        }
    }
}

/** Hours as set on the phone, 12 or 24, like [shortTime] on home. */
internal fun brandTimeFormat(): SimpleDateFormat =
    DateFormat.getTimeInstance(DateFormat.SHORT) as? SimpleDateFormat
        ?: SimpleDateFormat(CHAT_TIMESTAMP_PATTERN, Locale.getDefault())
