package com.bitchat.android.brand

import android.content.Context
import com.bitchat.android.favorites.FavoritesPersistenceService
import com.bitchat.android.services.ContactDirectory
import com.bitchat.android.services.ContactIdentityResolver
import com.bitchat.android.ui.ChatViewModel
import com.bitchat.android.ui.DataManager

/** One blocked person on the blocked people screen. */
data class BrandBlockedEntry(
    val kind: Kind,
    /** Bluetooth: Noise fingerprint. Area: Nostr public key. Room and antenna: LXMF address. */
    val key: String,
    /** Null when no name is known. */
    val name: String?,
    /** Public key of a blocked room author, whose block also covers [key]'s private messages. */
    val roomKey: String? = null,
) {
    enum class Kind { BLUETOOTH, AREA, ROOM, ANTENNA }

    /** "Bluetooth and rooms" (upstream's lists) or "By antenna" (Meshmo's LXMF lists). */
    val nearby: Boolean get() = kind == Kind.BLUETOOTH || kind == Kind.AREA
}

/** Rules of the blocked people screen. Pure, so they can be unit tested. */
object BrandBlockedRules {
    private val placeholders = setOf("unknown", "anon")

    /** First 8 hex digits of [key], in 2 groups: "a1b2 c3d4". */
    fun shortKey(key: String): String {
        val start = key.take(8).lowercase()
        return if (start.length > 4) start.take(4) + " " + start.drop(4) else start
    }

    /** [name] trimmed, or null when empty or one of upstream's placeholders ("anon", "anon#1a2b", "Unknown"). */
    fun cleanName(name: String?): String? {
        val clean = name?.let(MeshmoRoomRules::cleanNickname)?.takeIf { it.isNotEmpty() } ?: return null
        val base = clean.substringBefore('#').lowercase()
        return if (base in placeholders) null else clean
    }

    /** The name shown in the list; [noName] for a person without one. */
    fun title(entry: BrandBlockedEntry, noName: String, noNameWithAddress: (String) -> String): String = when {
        entry.name != null -> entry.name
        entry.kind == BrandBlockedEntry.Kind.ANTENNA -> noNameWithAddress(shortKey(entry.key))
        else -> noName
    }

    /** The name in "%1$s is unblocked": the short key when there is no name. */
    fun label(entry: BrandBlockedEntry): String = entry.name ?: shortKey(entry.key)

    /**
     * The person's name in an antenna conversation whose header shows [title], or null when
     * the title is only upstream's fallback (the start of the conversation id).
     */
    fun conversationName(title: String): String? =
        cleanName(title)?.takeUnless { it.startsWith(MeshmoLxmfLinkRules.LXMF_CONTACT_PREFIX) }

    /**
     * Every block, one entry per person. A room author's block also blocks the address
     * derived from their key ([addressOf]): that address is not listed twice. An address
     * linked to a conversation ([linked]) is shown as an antenna conversation, otherwise as
     * a room author. Names come from [contactName] (the conversation linked to an address)
     * before the nickname kept with a room block.
     */
    fun merge(
        bluetooth: Map<String, String?>,
        areas: Map<String, String?>,
        roomAuthors: Map<String, String>,
        addresses: Set<String>,
        linked: Set<String>,
        addressOf: (String) -> String?,
        contactName: (String) -> String? = { null },
    ): List<BrandBlockedEntry> {
        val nearby = bluetooth.map { (fingerprint, name) ->
            BrandBlockedEntry(BrandBlockedEntry.Kind.BLUETOOTH, fingerprint, cleanName(name))
        } + areas.map { (key, name) ->
            BrandBlockedEntry(BrandBlockedEntry.Kind.AREA, key, cleanName(name))
        }
        val byAddress = LinkedHashMap<String, BrandBlockedEntry>()
        roomAuthors.forEach { (publicKey, nickname) ->
            val address = addressOf(publicKey) ?: return@forEach
            val kind = if (address in linked) BrandBlockedEntry.Kind.ANTENNA else BrandBlockedEntry.Kind.ROOM
            val name = cleanName(contactName(address)) ?: cleanName(nickname)
            byAddress[address] = BrandBlockedEntry(kind, address, name, roomKey = publicKey)
        }
        addresses.filter { it !in byAddress }.forEach { address ->
            byAddress[address] = BrandBlockedEntry(BrandBlockedEntry.Kind.ANTENNA, address, cleanName(contactName(address)))
        }
        return sorted(nearby) + sorted(byAddress.values)
    }

    /** Named people first, by name, then the others by key, so the list stays put between visits. */
    private fun sorted(entries: Collection<BrandBlockedEntry>): List<BrandBlockedEntry> =
        entries.sortedWith(compareBy<BrandBlockedEntry>({ it.name == null }, { it.name?.lowercase() }, { it.key }))
}

/** Meshmo's LXMF and room block lists, behind an interface for the tests. */
interface BrandLxmfBlocks {
    fun roomAuthors(): Map<String, String>
    fun addresses(): Set<String>
    /** Addresses linked to a conversation. */
    fun linked(): Set<String>
    fun addressOf(publicKey: String): String?
    fun blockRoomAuthor(publicKey: String, nickname: String): Boolean
    fun unblockRoomAuthor(publicKey: String): Boolean
    fun blockAddress(address: String): Boolean
    fun unblockAddress(address: String): Boolean
}

/** The app's lists, through [MeshmoLxmf] so its in-memory copies stay in step. Blocking calls. */
class BrandAppLxmfBlocks(context: Context) : BrandLxmfBlocks {
    private val app = context.applicationContext
    override fun roomAuthors() = MeshmoLxmf.store(app).blockedRoomAuthors()
    override fun addresses() = MeshmoLxmf.store(app).blockedAddresses()
    override fun linked() = MeshmoLxmf.links(app).all().values.toSet()
    override fun addressOf(publicKey: String) =
        if (MeshmoRoomRules.isPublicKey(publicKey)) MeshmoLxmf.roomAuthorAddress(publicKey) else null
    override fun blockRoomAuthor(publicKey: String, nickname: String) = MeshmoLxmf.blockRoomAuthor(app, publicKey, nickname)
    override fun unblockRoomAuthor(publicKey: String) = MeshmoLxmf.unblockRoomAuthor(app, publicKey)
    override fun blockAddress(address: String) = MeshmoLxmf.blockAddress(app, address)
    override fun unblockAddress(address: String) = MeshmoLxmf.unblockAddress(app, address)
}

/**
 * Lists and lifts every block: upstream's Bluetooth and area lists through [upstream] (the
 * chat's own [DataManager], so its in-memory copy stays in step), Meshmo's through [lxmf].
 * How blocking works does not change: each block is removed, or put back, with the call that
 * already manages it.
 */
class BrandBlockedPeople(
    private val upstream: DataManager,
    private val lxmf: BrandLxmfBlocks,
    private val bluetoothName: (String) -> String? = { null },
    private val areaName: (String) -> String? = { null },
    private val contactName: (String) -> String? = { null },
) {
    /** A copy of upstream's two block lists: Noise fingerprints and Nostr public keys. */
    class Nearby(val bluetooth: Set<String>, val areas: Set<String>)

    /**
     * Upstream changes its lists on the main thread, without a lock: copy them there, then
     * call [list] off the main thread.
     */
    fun nearby(): Nearby = Nearby(upstream.blockedUsers.toSet(), upstream.geohashBlockedUsers.toSet())

    /** Every block. Meshmo's own lists are read here, which blocks. */
    fun list(nearby: Nearby = nearby()): List<BrandBlockedEntry> {
        val roomAuthors = runCatching { lxmf.roomAuthors() }.getOrDefault(emptyMap())
        val addresses = runCatching { lxmf.addresses() }.getOrDefault(emptySet())
        val linked = runCatching { lxmf.linked() }.getOrDefault(emptySet())
        return BrandBlockedRules.merge(
            bluetooth = nearby.bluetooth.associateWith { runCatching { bluetoothName(it) }.getOrNull() },
            areas = nearby.areas.associateWith { runCatching { areaName(it) }.getOrNull() },
            roomAuthors = roomAuthors,
            addresses = addresses,
            linked = linked,
            addressOf = lxmf::addressOf,
            contactName = { runCatching { contactName(it) }.getOrNull() },
        )
    }

    fun unblock(entry: BrandBlockedEntry): Boolean = when {
        entry.kind == BrandBlockedEntry.Kind.BLUETOOTH -> { upstream.removeBlockedUser(entry.key); true }
        entry.kind == BrandBlockedEntry.Kind.AREA -> { upstream.removeGeohashBlockedUser(entry.key); true }
        entry.roomKey != null -> lxmf.unblockRoomAuthor(entry.roomKey)
        else -> lxmf.unblockAddress(entry.key)
    }

    /** Puts back the block [unblock] removed (Undo). */
    fun reblock(entry: BrandBlockedEntry): Boolean = when {
        entry.kind == BrandBlockedEntry.Kind.BLUETOOTH -> { upstream.addBlockedUser(entry.key); true }
        entry.kind == BrandBlockedEntry.Kind.AREA -> { upstream.addGeohashBlockedUser(entry.key); true }
        entry.roomKey != null -> lxmf.blockRoomAuthor(entry.roomKey, entry.name.orEmpty())
        else -> lxmf.blockAddress(entry.key)
    }

    /**
     * Blocks the person behind an antenna conversation's [address]: their room author key
     * when it is known ([publicKey]), which covers the address too, otherwise the address.
     */
    fun blockAntenna(address: String, publicKey: String?, name: String?): Boolean =
        if (publicKey != null && lxmf.addressOf(publicKey) == address) {
            lxmf.blockRoomAuthor(publicKey, name.orEmpty())
        } else {
            lxmf.blockAddress(address)
        }

    /** Lifts every block that covers the antenna conversation's [address]. */
    fun unblockAntenna(address: String): Boolean {
        val authors = lxmf.roomAuthors().keys.filter { lxmf.addressOf(it) == address }
        var done = authors.all { lxmf.unblockRoomAuthor(it) }
        if (address in lxmf.addresses()) done = lxmf.unblockAddress(address) && done
        return done
    }

    companion object {
        /** The app's lists and names, for [viewModel]'s chat. */
        fun of(context: Context, viewModel: ChatViewModel): BrandBlockedPeople = BrandBlockedPeople(
            upstream = viewModel.brandBlockLists,
            lxmf = BrandAppLxmfBlocks(context),
            bluetoothName = { fingerprint ->
                ContactIdentityResolver.contactConversationIdForFingerprint(fingerprint)
                    ?.let { ContactDirectory.resolve(it).displayName }
            },
            areaName = { key ->
                viewModel.geohashViewModel.displayNameForNostrPubkeyUI(key).takeIf { BrandBlockedRules.cleanName(it) != null }
                    ?: FavoritesPersistenceService.shared.findNoiseKey(key)
                        ?.let { FavoritesPersistenceService.shared.getFavoriteStatus(it)?.peerNickname }
            },
            contactName = { address ->
                val contact = MeshmoLxmf.links(context).contact(address)
                contact?.let(BrandAliases::nameOf)
                    ?: contact?.takeIf { ContactIdentityResolver.isContactConversationId(it) }
                        ?.let { ContactDirectory.resolve(it).displayName }
            },
        )

        /** Public key behind an antenna conversation's [address]: scanned, or heard in the room. */
        fun publicKeyFor(context: Context, address: String): String? =
            runCatching { MeshmoLxmf.store(context).linkedKeys()[address] }.getOrNull()
                ?.let(MeshmoLxmfAddressCodec::hex)
                ?: MeshmoRoomChat.publicKeyOf(address)
    }
}
