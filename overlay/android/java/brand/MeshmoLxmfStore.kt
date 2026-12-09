package com.bitchat.android.brand

import android.content.Context
import android.content.SharedPreferences
import android.util.Base64
import androidx.security.crypto.EncryptedSharedPreferences
import androidx.security.crypto.MasterKey
import com.bitchat.android.services.ContactIdentityResolver

/** Rules for linking a conversation to an LXMF address. Pure, so they can be unit tested. */
object MeshmoLxmfLinkRules {
    private val addressRegex = Regex("[0-9a-f]{32}")
    const val LXMF_CONTACT_PREFIX = "lxmf_"

    fun isAddress(value: String): Boolean = addressRegex.matches(value)

    /** A conversation reachable only through LXMF. */
    fun isLxmfOnlyContact(contact: String): Boolean =
        contact.startsWith(LXMF_CONTACT_PREFIX) && isAddress(contact.removePrefix(LXMF_CONTACT_PREFIX))

    /**
     * The address must be well formed, the conversation must be either its own LXMF-only
     * conversation or a verified BitChat contact, and no other conversation may already
     * use the address.
     */
    fun canBind(contact: String, address: String, links: Map<String, String>): Boolean {
        if (!isAddress(address)) return false
        if (contact != LXMF_CONTACT_PREFIX + address &&
            !ContactIdentityResolver.isContactConversationId(contact)
        ) return false
        return links.none { (other, linked) -> other != contact && linked == address }
    }
}

/**
 * LXMF secrets and links, in encrypted preferences like the app's other identity keys
 * (see SecureIdentityStateManager).
 */
class MeshmoLxmfStore internal constructor(private val prefs: SharedPreferences) {
    companion object {
        private const val PREFS_NAME = "meshmo_lxmf"
        private const val KEY_IDENTITY = "identity"
        private const val KEY_RNODE = "rnode_device"
        private const val KEY_RNODE_NAME = "rnode_name"
        private const val LINK_PREFIX = "link."
        private const val ROUTE_PREFIX = "route."
        private const val SCANNED_PREFIX = "scanned."
        private const val ROOM_BLOCK_PREFIX = "roomblock."
        private const val MAX_RNODE_NAME = 40
        private val bluetoothAddress = Regex("([0-9A-F]{2}:){5}[0-9A-F]{2}")

        fun encrypted(context: Context): MeshmoLxmfStore {
            val masterKey = MasterKey.Builder(context, MasterKey.DEFAULT_MASTER_KEY_ALIAS)
                .setKeyScheme(MasterKey.KeyScheme.AES256_GCM)
                .build()
            return MeshmoLxmfStore(
                EncryptedSharedPreferences.create(
                    context,
                    PREFS_NAME,
                    masterKey,
                    EncryptedSharedPreferences.PrefKeyEncryptionScheme.AES256_SIV,
                    EncryptedSharedPreferences.PrefValueEncryptionScheme.AES256_GCM
                )
            )
        }

        fun isBluetoothAddress(value: String): Boolean = bluetoothAddress.matches(value)
    }

    fun identityKey(): ByteArray? =
        prefs.getString(KEY_IDENTITY, null)?.let { Base64.decode(it, Base64.NO_WRAP) }

    fun saveIdentityKey(key: ByteArray): Boolean =
        prefs.edit().putString(KEY_IDENTITY, Base64.encodeToString(key, Base64.NO_WRAP)).commit()

    @Synchronized
    fun links(): Map<String, String> =
        prefs.all.mapNotNull { (key, value) ->
            if (key.startsWith(LINK_PREFIX) && value is String) key.removePrefix(LINK_PREFIX) to value else null
        }.toMap()

    @Synchronized
    fun bind(contact: String, address: String): Boolean {
        if (!MeshmoLxmfLinkRules.canBind(contact, address, links())) return false
        return prefs.edit().putString(LINK_PREFIX + contact, address).commit()
    }

    fun address(contact: String): String? = prefs.getString(LINK_PREFIX + contact, null)

    @Synchronized
    fun contact(address: String): String? = links().entries.firstOrNull { it.value == address }?.key

    /** The bonded RNode to use, or null for none. Set by the antenna screen. */
    fun rnodeDevice(): String? = prefs.getString(KEY_RNODE, null)

    /** The name the RNode advertised when it was linked, for display only. */
    fun rnodeName(): String? = prefs.getString(KEY_RNODE_NAME, null)

    fun setRNodeDevice(address: String?, name: String? = null): Boolean {
        if (address != null && !isBluetoothAddress(address)) return false
        val shown = name?.filter { !it.isISOControl() }?.trim()?.take(MAX_RNODE_NAME)?.takeIf { it.isNotEmpty() }
        return prefs.edit().apply {
            if (address == null) remove(KEY_RNODE) else putString(KEY_RNODE, address)
            if (address == null || shown == null) remove(KEY_RNODE_NAME) else putString(KEY_RNODE_NAME, shown)
        }.commit()
    }

    /** Public key behind an address scanned from a QR code, kept so it survives a restart. */
    fun saveScannedKey(address: String, publicKey: ByteArray): Boolean {
        if (!MeshmoLxmfLinkRules.isAddress(address)) return false
        return prefs.edit().putString(SCANNED_PREFIX + address, Base64.encodeToString(publicKey, Base64.NO_WRAP)).commit()
    }

    /** Scanned addresses still linked to a conversation, with their public keys. */
    @Synchronized
    fun scannedKeys(): Map<String, ByteArray> {
        val linked = links().values.toSet()
        return prefs.all.mapNotNull { (key, value) ->
            val address = key.removePrefix(SCANNED_PREFIX)
            if (!key.startsWith(SCANNED_PREFIX) || value !is String || address !in linked) null
            else runCatching { address to Base64.decode(value, Base64.NO_WRAP) }.getOrNull()
        }.toMap()
    }

    /**
     * Blocks an author of the public antenna room, known by their public key (128 hex
     * digits). [nickname] is kept for display only.
     */
    fun blockRoomAuthor(publicKey: String, nickname: String): Boolean {
        if (!MeshmoRoomRules.isPublicKey(publicKey)) return false
        return prefs.edit().putString(ROOM_BLOCK_PREFIX + publicKey, nickname).commit()
    }

    fun unblockRoomAuthor(publicKey: String): Boolean =
        prefs.edit().remove(ROOM_BLOCK_PREFIX + publicKey).commit()

    /** Blocked authors of the public antenna room: public key to the nickname seen when blocking. */
    @Synchronized
    fun blockedRoomAuthors(): Map<String, String> =
        prefs.all.mapNotNull { (key, value) ->
            if (key.startsWith(ROOM_BLOCK_PREFIX) && value is String) key.removePrefix(ROOM_BLOCK_PREFIX) to value else null
        }.toMap()

    /** Delivery routes by message id, as written by [MeshmoRoutes]. */
    @Synchronized
    fun routes(): Map<String, String> =
        prefs.all.mapNotNull { (key, value) ->
            if (key.startsWith(ROUTE_PREFIX) && value is String) key.removePrefix(ROUTE_PREFIX) to value else null
        }.toMap()

    /** Stores [added] and drops [removed], in one write. */
    @Synchronized
    fun updateRoutes(added: Map<String, String>, removed: Collection<String>) {
        if (added.isEmpty() && removed.isEmpty()) return
        prefs.edit().apply {
            removed.forEach { remove(ROUTE_PREFIX + it) }
            added.forEach { (id, value) -> putString(ROUTE_PREFIX + id, value) }
        }.apply()
    }

    fun clear(): Boolean = prefs.edit().clear().commit()
}
