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
        private const val LINK_PREFIX = "link."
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

    /** The bonded RNode to use, or null for none. Set by the future radio settings UI. */
    fun rnodeDevice(): String? = prefs.getString(KEY_RNODE, null)

    fun setRNodeDevice(address: String?): Boolean {
        if (address != null && !isBluetoothAddress(address)) return false
        return prefs.edit().apply {
            if (address == null) remove(KEY_RNODE) else putString(KEY_RNODE, address)
        }.commit()
    }

    fun clear(): Boolean = prefs.edit().clear().commit()
}
