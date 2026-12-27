package com.bitchat.android.brand

import android.content.Context
import android.content.SharedPreferences
import android.util.Base64
import androidx.annotation.VisibleForTesting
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
 * Links between conversations and LXMF addresses (docs/LXMF-ADDRESS-EXCHANGE.md, reception 6).
 * Addresses received by exchange stay in memory; only those [MeshmoLxmfRetention] keeps are
 * written to [store], and at most [maxStored] contact links in all. Scanned addresses (QR code
 * or room message) are always written: the person chose them.
 */
class MeshmoLxmfLinks(
    private val store: MeshmoLxmfStore,
    private val maxStored: Int = MAX_STORED,
    private val maxMemory: Int = MAX_MEMORY,
) {
    companion object {
        const val MAX_STORED = 200
        const val MAX_MEMORY = 1000
    }

    enum class Bound { STORED, MEMORY, REFUSED }

    /** Contact to address, for links received in this process and not stored. */
    private val memory = LinkedHashMap<String, String>()
    /** Public keys of the addresses in [memory]. */
    private val memoryKeys = HashMap<String, ByteArray>()

    @Synchronized
    fun all(): Map<String, String> = memory + store.links()

    @Synchronized
    fun address(contact: String): String? = store.address(contact) ?: memory[contact]

    /** The public key behind each linked address, as far as it is known. */
    @Synchronized
    fun keys(): Map<String, ByteArray> = store.linkedKeys() + memoryKeys

    private fun forget(contact: String) {
        memory.remove(contact)?.let(memoryKeys::remove)
    }

    @Synchronized
    fun contact(address: String): String? = all().entries.firstOrNull { it.value == address }?.key

    /** True when [contact]'s link exists only in memory. */
    @VisibleForTesting
    @Synchronized
    fun inMemory(contact: String): Boolean = contact in memory

    private fun storedContacts(): Int = store.links().keys.count { ContactIdentityResolver.isContactConversationId(it) }

    /** An address proven by exchange for [contact]; [keep] says whether it may be stored. */
    @Synchronized
    fun bindExchange(contact: String, address: String, keep: Boolean, publicKey: ByteArray? = null): Bound {
        if (!MeshmoLxmfLinkRules.canBind(contact, address, all())) return Bound.REFUSED
        val storable = store.address(contact) != null || (keep && storedContacts() < maxStored)
        if (storable && store.bind(contact, address, memory)) {
            forget(contact)
            if (publicKey != null) store.saveKey(address, publicKey)
            return Bound.STORED
        }
        forget(contact)
        memory[contact] = address
        if (publicKey != null) memoryKeys[address] = publicKey
        while (memory.size > maxMemory) forget(memory.keys.first())
        return Bound.MEMORY
    }

    /** Stores a link kept in memory once a conversation exists. False when it stays in memory. */
    @Synchronized
    fun persist(contact: String): Boolean {
        val address = memory[contact] ?: return store.address(contact) != null
        if (storedContacts() >= maxStored) return false
        if (!store.bind(contact, address, memory)) return false
        memoryKeys[address]?.let { store.saveKey(address, it) }
        forget(contact)
        return true
    }

    /** [persist] for every link in memory whose contact is in [kept], read only when there is one. */
    fun persistKept(kept: () -> Set<String>) {
        val waiting = synchronized(this) { memory.keys.toSet() }
        if (waiting.isNotEmpty()) (waiting intersect kept()).forEach(::persist)
    }

    /** Links a scanned address to its own LXMF-only conversation. */
    @Synchronized
    fun bindScanned(address: String): Boolean =
        store.bind(MeshmoLxmfLinkRules.LXMF_CONTACT_PREFIX + address, address, memory)

    @Synchronized
    fun forgetMemory() {
        memory.clear()
        memoryKeys.clear()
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
        private const val ADDRESS_BLOCK_PREFIX = "lxmfblock."
        private const val REQUEST_PREFIX = "request."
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

    /** The text entries whose key starts with [prefix], by the rest of their key. */
    private fun stringsUnder(prefix: String): Map<String, String> =
        prefs.all.mapNotNull { (key, value) ->
            if (key.startsWith(prefix) && value is String) key.removePrefix(prefix) to value else null
        }.toMap()

    @Synchronized
    fun links(): Map<String, String> = stringsUnder(LINK_PREFIX)

    /** Links [contact] to [address]; [known] are links held elsewhere (in memory) that also count. */
    @Synchronized
    fun bind(contact: String, address: String, known: Map<String, String> = emptyMap()): Boolean {
        if (!MeshmoLxmfLinkRules.canBind(contact, address, known + links())) return false
        return prefs.edit().putString(LINK_PREFIX + contact, address).commit()
    }

    fun address(contact: String): String? = prefs.getString(LINK_PREFIX + contact, null)

    @VisibleForTesting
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

    /** Public key behind a linked address (QR code, room message or exchange), kept so it survives a restart. */
    fun saveKey(address: String, publicKey: ByteArray): Boolean {
        if (!MeshmoLxmfLinkRules.isAddress(address)) return false
        return prefs.edit().putString(SCANNED_PREFIX + address, Base64.encodeToString(publicKey, Base64.NO_WRAP)).commit()
    }

    /** Addresses still linked to a conversation, with their public keys. */
    @Synchronized
    fun linkedKeys(): Map<String, ByteArray> {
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
    fun blockedRoomAuthors(): Map<String, String> = stringsUnder(ROOM_BLOCK_PREFIX)

    /** Blocks private LXMF messages from [address] (32 hex digits), whatever conversation it has. */
    fun blockAddress(address: String): Boolean {
        if (!MeshmoLxmfLinkRules.isAddress(address)) return false
        return prefs.edit().putBoolean(ADDRESS_BLOCK_PREFIX + address, true).commit()
    }

    fun unblockAddress(address: String): Boolean =
        prefs.edit().remove(ADDRESS_BLOCK_PREFIX + address).commit()

    /** LXMF addresses whose private messages are dropped on arrival. */
    @Synchronized
    fun blockedAddresses(): Set<String> =
        prefs.all.keys.filter { it.startsWith(ADDRESS_BLOCK_PREFIX) }.map { it.removePrefix(ADDRESS_BLOCK_PREFIX) }.toSet()

    /** Delivery routes by message id, as written by [MeshmoRoutes]. */
    @Synchronized
    fun routes(): Map<String, String> = stringsUnder(ROUTE_PREFIX)

    /** Stores [added] and drops [removed], in one write. */
    @Synchronized
    fun updateRoutes(added: Map<String, String>, removed: Collection<String>) {
        if (added.isEmpty() && removed.isEmpty()) return
        prefs.edit().apply {
            removed.forEach { remove(ROUTE_PREFIX + it) }
            added.forEach { (id, value) -> putString(ROUTE_PREFIX + id, value) }
        }.apply()
    }

    /** Message requests by LXMF address, as written by [MeshmoRequests]. */
    @Synchronized
    fun requests(): Map<String, String> = stringsUnder(REQUEST_PREFIX)

    /** Stores [changed] and drops [removed], in one write. */
    @Synchronized
    fun updateRequests(changed: Map<String, String>, removed: Collection<String>): Boolean =
        prefs.edit().apply {
            removed.forEach { remove(REQUEST_PREFIX + it) }
            changed.forEach { (address, value) -> putString(REQUEST_PREFIX + address, value) }
        }.commit()

    fun clear(): Boolean = prefs.edit().clear().commit()
}
