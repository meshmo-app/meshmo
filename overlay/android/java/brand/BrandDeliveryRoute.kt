package com.bitchat.android.brand

import androidx.compose.runtime.Composable
import androidx.compose.runtime.getValue
import androidx.compose.runtime.remember
import androidx.lifecycle.compose.collectAsStateWithLifecycle
import com.bitchat.android.model.BitchatMessage
import com.bitchat.android.model.DeliveryStatus
import kotlinx.coroutines.flow.map

internal fun BitchatMessage.acknowledged(): Boolean =
    deliveryStatus is DeliveryStatus.Delivered || deliveryStatus is DeliveryStatus.Read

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
