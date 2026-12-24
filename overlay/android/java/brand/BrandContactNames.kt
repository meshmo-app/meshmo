package com.bitchat.android.brand

import com.bitchat.android.favorites.FavoritesPersistenceService
import com.bitchat.android.model.BitchatMessage
import com.bitchat.android.services.AppStateStore
import com.bitchat.android.services.ContactDirectory
import com.bitchat.android.services.ContactIdentityResolver

/**
 * The name saved with a favorite. When the star is tapped while the person is out of range,
 * bitchat may only have their technical ID at hand; saved as a name, it then replaces the one
 * the conversation was showing.
 */
object BrandContactNames {
    private const val UNKNOWN = "Unknown"
    private val hexID = Regex("^([0-9a-fA-F]{16}|[0-9a-fA-F]{64})$")

    /** [name], unless it is this contact’s ID or a label shown in place of a name bitchat does not know. */
    fun usable(name: String?, noiseKey: ByteArray): String? = name?.trim()?.takeUnless {
        it.isEmpty() || it.equals(UNKNOWN, ignoreCase = true) || it.startsWith("anon#") ||
            it.startsWith("nostr_") || ContactIdentityResolver.isContactConversationId(it.lowercase()) ||
            (hexID.matches(it) && isContactID(it, noiseKey))
    }

    private fun isContactID(name: String, noiseKey: ByteArray): Boolean =
        if (name.length == 16) {
            name.equals(ContactIdentityResolver.peerIdForNoiseKey(noiseKey), ignoreCase = true)
        } else {
            name.equals(ContactIdentityResolver.noiseKeyHex(noiseKey), ignoreCase = true) ||
                name.equals(ContactIdentityResolver.fingerprintHex(noiseKey), ignoreCase = true)
        }

    /**
     * [name] when it is one, else the best name known here for the person with this key.
     * "Unknown" when nobody ever gave one: every screen of bitchat already looks further then.
     */
    fun toSave(name: String?, noiseKey: ByteArray): String =
        usable(name, noiseKey) ?: runCatching { known(noiseKey) }.getOrNull() ?: UNKNOWN

    /** Gives their name back to the relationships saved under an ID or "Unknown" by an earlier version. */
    fun repairSaved() {
        runCatching {
            val favorites = FavoritesPersistenceService.shared
            favorites.getAllRelationships().forEach { saved ->
                if (usable(saved.peerNickname, saved.peerNoisePublicKey) != null) return@forEach
                val name = toSave(null, saved.peerNoisePublicKey)
                if (name != saved.peerNickname) {
                    favorites.updateFavoriteStatus(saved.peerNoisePublicKey, name, saved.isFavorite)
                }
            }
        }
    }

    private fun known(noiseKey: ByteArray): String? {
        val conversationID = ContactIdentityResolver.contactConversationIdForNoiseKey(noiseKey)
        return usable(ContactDirectory.resolve(conversationID).displayName, noiseKey)
            ?: usable(
                AppStateStore.privateConversationDisplayNames.value.entries
                    .firstOrNull { it.key.equals(conversationID, ignoreCase = true) }?.value,
                noiseKey,
            )
            ?: AppStateStore.privateMessages.value.entries
                .firstOrNull { it.key.equals(conversationID, ignoreCase = true) }
                ?.let { lastSender(it.value, noiseKey, conversationID) }
    }

    /** The name on their last message, told from mine by the ID of its sender. */
    private fun lastSender(messages: List<BitchatMessage>, noiseKey: ByteArray, conversationID: String): String? {
        val shortID = ContactIdentityResolver.peerIdForNoiseKey(noiseKey)
        for (message in messages.asReversed()) {
            val sender = message.senderPeerID ?: continue
            if (message.sender == "system") continue
            if (sender.equals(shortID, ignoreCase = true) ||
                ContactDirectory.canonicalConversationId(sender).equals(conversationID, ignoreCase = true)
            ) {
                usable(message.sender, noiseKey)?.let { return it }
            }
        }
        return null
    }
}
