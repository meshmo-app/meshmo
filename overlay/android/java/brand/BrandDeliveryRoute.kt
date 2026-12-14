package com.bitchat.android.brand

import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.size
import androidx.compose.material3.Icon
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.Text
import androidx.compose.runtime.Composable
import androidx.compose.runtime.getValue
import androidx.compose.runtime.remember
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.res.stringResource
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.unit.dp
import androidx.compose.ui.unit.sp
import androidx.lifecycle.compose.collectAsStateWithLifecycle
import com.bitchat.android.R
import com.bitchat.android.model.BitchatMessage
import com.bitchat.android.model.DeliveryStatus
import kotlinx.coroutines.flow.distinctUntilChanged
import kotlinx.coroutines.flow.map

private fun BitchatMessage.acknowledged(): Boolean =
    deliveryStatus is DeliveryStatus.Delivered || deliveryStatus is DeliveryStatus.Read

/**
 * The small line under one of my private messages that says which way it went: Bluetooth,
 * the antenna, or still on its way by antenna. Nothing is drawn while the route is unknown.
 * Called from upstream's MessageItem.
 */
@Composable
fun BrandDeliveryRoute(message: BitchatMessage, currentUserNickname: String) {
    if (!message.isPrivate || message.sender != currentUserNickname) return
    val id = message.id
    val record by remember(id) { MeshmoRoutes.records.map { it[id] }.distinctUntilChanged() }
        .collectAsStateWithLifecycle(initialValue = MeshmoRoutes.records.value[id])
    val label = MeshmoRouteRules.label(message.acknowledged(), record) ?: return
    val antenna = label == MeshmoRouteLabel.DELIVERED_ANTENNA
    // Apricot is never text on a light background: rust there, apricot on graphite.
    val color = if (antenna) SettingsRust else MaterialTheme.colorScheme.onSurfaceVariant
    Row(
        horizontalArrangement = Arrangement.spacedBy(4.dp, Alignment.End),
        verticalAlignment = Alignment.CenterVertically,
        modifier = Modifier.fillMaxWidth().padding(top = 2.dp, end = 4.dp),
    ) {
        if (antenna) Icon(brandAntennaIcon(), contentDescription = null, tint = color, modifier = Modifier.size(13.dp))
        Text(
            text = stringResource(
                when (label) {
                    MeshmoRouteLabel.DELIVERED_BLUETOOTH -> R.string.brand_route_bluetooth
                    MeshmoRouteLabel.DELIVERED_ANTENNA -> R.string.brand_route_antenna
                    MeshmoRouteLabel.ANTENNA_PENDING -> R.string.brand_route_antenna_pending
                }
            ),
            fontSize = 12.sp,
            fontWeight = if (antenna) FontWeight.Bold else FontWeight.Normal,
            color = color,
            maxLines = 1,
        )
    }
}

/**
 * Whether the latest completed exchange of a private conversation went by antenna, for the
 * header subtitle. Called from upstream's PrivateChatSheet with the conversation's messages.
 */
@Composable
fun brandLastDeliveryByAntenna(messages: List<BitchatMessage>, nickname: String): Boolean {
    val records by MeshmoRoutes.records.collectAsStateWithLifecycle()
    return remember(messages, nickname, records) {
        MeshmoRouteRules.lastDeliveryByAntenna(
            messages.asReversed().asSequence().map { message ->
                if (message.sender == UPSTREAM_SYSTEM_SENDER) null
                else MeshmoRouteRules.usedAntenna(message.sender == nickname, message.acknowledged(), records[message.id])
            }
        )
    }
}
