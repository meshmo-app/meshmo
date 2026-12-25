package com.bitchat.android.brand

import android.content.Context
import android.util.Log
import com.bitchat.android.service.MeshServiceHolder
import com.bitchat.android.util.AppConstants
import kotlinx.coroutines.CoroutineScope
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.Job
import kotlinx.coroutines.SupervisorJob
import kotlinx.coroutines.delay
import kotlinx.coroutines.flow.MutableStateFlow
import kotlinx.coroutines.flow.StateFlow
import kotlinx.coroutines.isActive
import kotlinx.coroutines.launch

/**
 * Wire format v1 of antenna sharing (docs/ANTENNA-RELAY.md), identical on iOS
 * (BrandRelayCodec), which also carries the "scanned you" notice of BrandScan.kt. A Noise
 * payload type unknown to BitChat clients, which drop it: [0xFB][version][kind][packet].
 */
object MeshmoRelayCodec {
    const val TYPE: Byte = 0xFB.toByte()
    const val VERSION: Byte = 0x01
    /** Reticulum's network MTU: one packet per Noise message. */
    const val MAX_PACKET = 500

    enum class Kind(val code: Byte, val direction: String?) {
        /** "My antenna is on line and lent": no packet. */
        OFFER(0x01, null),
        /** A Reticulum packet from a neighbor to the antenna phone. */
        TO_ANTENNA(0x02, "to_antenna"),
        /** A Reticulum packet from the antenna phone to a neighbor. */
        FROM_ANTENNA(0x03, "from_antenna"),
        /** "I just scanned your code" (BrandScan.kt): no packet, and no part in verification. */
        SCANNED(0x04, null);

        companion object {
            fun of(code: Byte) = entries.firstOrNull { it.code == code }
            fun ofDirection(direction: String) = entries.firstOrNull { it.direction == direction }
        }
    }

    class Frame(val kind: Kind, packet: ByteArray) {
        private val bytes = packet.copyOf()
        val packet: ByteArray get() = bytes.copyOf()
    }

    fun encode(kind: Kind, packet: ByteArray = ByteArray(0)): ByteArray? {
        val valid = if (kind.direction == null) packet.isEmpty() else packet.size in 1..MAX_PACKET
        return if (valid) byteArrayOf(TYPE, VERSION, kind.code) + packet else null
    }

    /** Null for another version, an unknown kind, or a packet of the wrong size. */
    fun decode(plaintext: ByteArray): Frame? {
        if (plaintext.size < 3 || plaintext[0] != TYPE || plaintext[1] != VERSION) return null
        val kind = Kind.of(plaintext[2]) ?: return null
        val packet = plaintext.copyOfRange(3, plaintext.size)
        return if (encode(kind, packet) != null) Frame(kind, packet) else null
    }
}

/** Which nearby antenna to use, kept apart from Bluetooth for the tests (BrandRelayRules on iOS). */
object MeshmoRelayRules {
    /** An antenna phone repeats its offer this often... */
    const val OFFER_INTERVAL_MS = 10_000L
    /** ...and is forgotten when none came for this long. */
    const val OFFER_LIFETIME_MS = 35_000L
    /** Antenna phones further away on the Bluetooth mesh are ignored. */
    const val MAX_HOPS = 3
    /** The antenna phone asks for a Noise session at most this often per neighbor. */
    const val HANDSHAKE_INTERVAL_MS = 60_000L

    data class Offer(val peerID: String, val hops: Int, val seenMs: Long)

    /** Relays crossed by a packet that left with [initialTtl] and arrived with [ttl]. */
    fun hops(ttl: Int, initialTtl: Int): Int = maxOf(0, initialTtl - ttl)

    /** Phones between us and the antenna, the antenna phone included: what the screens say. */
    fun phonesAway(hops: Int): Int = hops + 1

    /**
     * The closest fresh offer. The one in use is kept while it is as close as the others, so
     * that two antenna phones in range do not take turns.
     */
    fun best(offers: Collection<Offer>, current: String?, nowMs: Long): Offer? {
        val fresh = offers.filter { nowMs - it.seenMs <= OFFER_LIFETIME_MS && it.hops <= MAX_HOPS }
        val closest = fresh.minWithOrNull(compareBy<Offer> { it.hops }.thenByDescending { it.seenMs }) ?: return null
        val kept = fresh.firstOrNull { it.peerID == current }
        return if (kept != null && kept.hops <= closest.hops) kept else closest
    }
}

/** Access under the relay lock. Losing an offer invalidates the ticket, never the outage. */
internal class RelayAttempts {
    class Ticket(val peer: String, val first: Boolean)
    private val attempted = mutableSetOf<String>()
    private var current: Ticket? = null

    fun select(peer: String, manual: Boolean = false): Ticket? {
        if (!manual && peer in attempted) return null
        if (manual) attempted.add(peer)
        return Ticket(peer, !manual).also { current = it }
    }

    fun valid(ticket: Ticket, target: String?) = current === ticket && ticket.peer == target

    fun failed(ticket: Ticket): Ticket? {
        if (current !== ticket || !ticket.first) return null
        attempted.add(ticket.peer)
        return Ticket(ticket.peer, false).also { current = it }
    }

    fun cancel() { current = null }
    fun reset() { cancel(); attempted.clear() }

    companion object { const val DELAY_MS = 10_000L }
}

/**
 * Antenna sharing over the BitChat Bluetooth mesh (docs/ANTENNA-RELAY.md).
 *
 * With its antenna on line and sharing on, a phone offers it to the Meshmo phones it has a
 * Noise session with. A phone without an antenna on line picks the closest offer, starts
 * Reticulum if needed, and its Reticulum packets travel inside the Noise session to the
 * antenna phone, whose Reticulum sends them on the radio. Private messages stay end-to-end
 * encrypted by LXMF.
 */
object MeshmoRelay {
    private const val TAG = "MeshmoRelay"
    /** Before MeshmoLxmfChat or start() sets a block list. */
    private val NOBODY: (String) -> Boolean = { false }
    private const val PREFS = "meshmo_antenna"
    private const val SHARING_KEY = "share"
    // bitchat's saved block list (DataManager), as MeshmoGroups reads it.
    private const val BLOCK_PREFS = "bitchat_prefs"
    private const val BLOCK_KEY = "blocked_users"

    /** The antenna phone we use. */
    data class Nearby(val peerID: String, val hops: Int) {
        val phonesAway: Int get() = MeshmoRelayRules.phonesAway(hops)
    }

    private val _nearby = MutableStateFlow<Nearby?>(null)
    /** Null when no antenna is near, or when our own antenna is on line. */
    val nearby: StateFlow<Nearby?> = _nearby
    private val _sharing = MutableStateFlow(true)
    /** Lend our antenna to the Meshmo phones around. On by default. */
    val sharing: StateFlow<Boolean> = _sharing

    /**
     * Set by MeshmoLxmfChat: bitchat's live block list while a chat view model lives, else the
     * list as bitchat saved it.
     */
    @Volatile var isBlocked: (String) -> Boolean = NOBODY

    /** The block list as bitchat saved it, by fingerprint. Read only. */
    fun savedBlockList(context: Context): (String) -> Boolean = { peerID ->
        MeshServiceHolder.meshService?.getPeerFingerprint(peerID)?.let { isSavedAsBlocked(context, it) } == true
    }

    fun isSavedAsBlocked(context: Context, fingerprint: String): Boolean =
        context.getSharedPreferences(BLOCK_PREFS, Context.MODE_PRIVATE)
            .getStringSet(BLOCK_KEY, emptySet()).orEmpty().contains(fingerprint)

    private val scope = CoroutineScope(SupervisorJob() + Dispatchers.Default)
    private val lock = Any()
    private val attempts = RelayAttempts()
    private var retry: Job? = null
    private var poller: Job? = null
    private var radioWatcher: Job? = null
    private var app: Context? = null
    private val offers = HashMap<String, MeshmoRelayRules.Offer>()
    private val handshakesAsked = HashMap<String, Long>()
    private var lending = false
    private var uplink: String? = null
    @Volatile private var wiped = false

    /** Starts with the address exchange, on the Bluetooth service. */
    @Synchronized
    fun start(context: Context) {
        val appContext = context.applicationContext
        app = appContext
        if (isBlocked === NOBODY) isBlocked = savedBlockList(appContext)
        _sharing.value = appContext.getSharedPreferences(PREFS, Context.MODE_PRIVATE).getBoolean(SHARING_KEY, true)
        if (poller?.isActive == true) return
        wiped = false
        poller = scope.launch {
            while (isActive) {
                runCatching { tick() }.onFailure { Log.w(TAG, "Antenna sharing tick failed", it) }
                delay(MeshmoRelayRules.OFFER_INTERVAL_MS)
            }
        }
        radioWatcher?.cancel()
        radioWatcher = scope.launch { MeshmoLxmf.radio.collect { update() } }
    }

    fun setSharing(context: Context, enabled: Boolean) {
        context.applicationContext.getSharedPreferences(PREFS, Context.MODE_PRIVATE).edit()
            .putBoolean(SHARING_KEY, enabled).apply()
        _sharing.value = enabled
        update()
    }

    // Received over Bluetooth

    /** Called by MessageHandler on decrypted Noise plaintext, before NoisePayload decoding. */
    fun isRelay(plaintext: ByteArray): Boolean = plaintext.isNotEmpty() && plaintext[0] == MeshmoRelayCodec.TYPE

    /** A decrypted relay payload from [peerID]; [ttl] is what was left of its BitChat TTL. */
    fun received(peerID: String, plaintext: ByteArray, ttl: Int) {
        if (wiped || isBlocked(peerID)) return
        val frame = MeshmoRelayCodec.decode(plaintext) ?: return
        val hops = MeshmoRelayRules.hops(ttl, AppConstants.MESSAGE_TTL_HOPS.toInt())
        when (frame.kind) {
            MeshmoRelayCodec.Kind.OFFER -> {
                synchronized(lock) { offers[peerID] = MeshmoRelayRules.Offer(peerID, hops, System.currentTimeMillis()) }
                choose()
            }
            MeshmoRelayCodec.Kind.TO_ANTENNA ->
                if (synchronized(lock) { lending }) MeshmoLxmf.tunnelIn("to_antenna", peerID, frame.packet)
            MeshmoRelayCodec.Kind.FROM_ANTENNA ->
                if (synchronized(lock) { uplink == peerID }) MeshmoLxmf.tunnelIn("from_antenna", peerID, frame.packet)
            MeshmoRelayCodec.Kind.SCANNED -> BrandScanSignal.received(peerID)
        }
    }

    // Sent over Bluetooth

    /** A Reticulum packet Python wants carried to [peerID] (meshmo_lxmf.py, tunnelOut). */
    fun send(direction: String, peerID: String, packet: ByteArray) {
        val kind = MeshmoRelayCodec.Kind.ofDirection(direction) ?: return
        val plaintext = MeshmoRelayCodec.encode(kind, packet) ?: return
        sendNoise(plaintext, peerID)
    }

    /** Tells [peerID] we scanned its code; false while no Noise session is open with it. */
    fun sendScanned(peerID: String): Boolean {
        if (wiped || isBlocked(peerID)) return false
        val plaintext = MeshmoRelayCodec.encode(MeshmoRelayCodec.Kind.SCANNED) ?: return false
        return sendNoise(plaintext, peerID)
    }

    private fun sendNoise(plaintext: ByteArray, peerID: String): Boolean {
        val mesh = MeshServiceHolder.meshService ?: return false
        val session = mesh.authenticatedNoiseSession(peerID) ?: return false
        return mesh.sendNoisePlaintextForSession(plaintext, peerID, session)
    }

    // State

    /** Called by MeshmoLxmf once Python runs: it knows nothing of the previous state. */
    fun runtimeReady() {
        val (lend, peer) = synchronized(lock) {
            cancelRetryLocked()
            attempts.reset()
            lending to uplink
        }
        MeshmoLxmf.setSharing(lend)
        MeshmoLxmf.setUplink(peer)
    }

    /** Our own antenna went on or off line, or sharing changed. */
    fun update() {
        val lend = _sharing.value && MeshmoLxmf.radio.value == MeshmoLxmf.Radio.ONLINE && !wiped
        val changed = synchronized(lock) { (lend != lending).also { lending = lend } }
        if (changed) {
            MeshmoLxmf.setSharing(lend)
            if (lend) offerToAll()
        }
        choose()
    }

    /** Panic wipe: forget everything, lend nothing, use nothing until [start]. */
    @Synchronized
    fun wipe() {
        wiped = true
        synchronized(lock) {
            cancelRetryLocked()
            attempts.reset()
            offers.clear()
            handshakesAsked.clear()
            lending = false
            uplink = null
        }
        _nearby.value = null
        poller?.cancel()
        poller = null
    }

    private fun tick() {
        if (wiped) return
        update()
        if (synchronized(lock) { lending }) offerToAll()
        val now = System.currentTimeMillis()
        synchronized(lock) { offers.values.removeAll { now - it.seenMs > MeshmoRelayRules.OFFER_LIFETIME_MS } }
        choose()
    }

    /**
     * Offers our antenna to every peer with a Noise session, and asks peers in direct range
     * without one for a session.
     */
    private fun offerToAll() {
        val mesh = MeshServiceHolder.meshService ?: return
        val offer = MeshmoRelayCodec.encode(MeshmoRelayCodec.Kind.OFFER) ?: return
        val now = System.currentTimeMillis()
        mesh.getPeerNicknames().keys.filterNot(isBlocked).forEach { peerID ->
            val session = mesh.authenticatedNoiseSession(peerID)
            if (session != null) {
                mesh.sendNoisePlaintextForSession(offer, peerID, session)
            } else if (mesh.getPeerInfo(peerID)?.isDirectConnection == true) {
                val ask = synchronized(lock) {
                    (now - (handshakesAsked[peerID] ?: 0L) >= MeshmoRelayRules.HANDSHAKE_INTERVAL_MS)
                        .also { if (it) handshakesAsked[peerID] = now }
                }
                if (ask) mesh.initiateNoiseHandshake(peerID)
            }
        }
    }

    private fun cancelRetryLocked() {
        retry?.cancel()
        retry = null
        attempts.cancel()
    }

    fun cancelRetry() = synchronized(lock) { cancelRetryLocked() }

    fun retryManually(peer: String) = requestStart(peer, manual = true)

    private fun target(): String? {
        if (wiped || MeshmoLxmf.radio.value == MeshmoLxmf.Radio.ONLINE) return null
        return MeshmoRelayRules.best(offers.values, uplink, System.currentTimeMillis())
            ?.peerID?.takeIf { it == uplink && !isBlocked(it) }
    }

    private fun requestStart(peer: String, manual: Boolean) = synchronized(lock) {
        val context = app ?: return@synchronized
        if (target() != peer) return@synchronized
        if (manual) {
            if (MeshmoLxmf.engine.value != MeshmoLxmf.Engine.FAILED) return@synchronized
            cancelRetryLocked()
        }
        attempts.select(peer, manual)?.let { enqueue(context, it) }
    }

    // Recheck on the serial worker, even if a timer has already enqueued the attempt.
    private fun enqueue(context: Context, ticket: RelayAttempts.Ticket) {
        MeshmoLxmf.startForRelay(context, allowed = {
            synchronized(lock) { attempts.valid(ticket, target()) }
        }, failed = {
            synchronized(lock) {
                val next = attempts.failed(ticket) ?: return@synchronized
                retry = scope.launch {
                    delay(RelayAttempts.DELAY_MS)
                    enqueue(context, next)
                }
            }
        })
    }

    /** Picks the antenna phone to use, if any, and tells Python. */
    private fun choose() {
        val ownOnline = MeshmoLxmf.radio.value == MeshmoLxmf.Radio.ONLINE
        val (best, changed) = synchronized(lock) {
            val best = if (ownOnline || wiped) null
                else MeshmoRelayRules.best(offers.values, uplink, System.currentTimeMillis())
            val changed = best?.peerID != uplink
            if (changed) cancelRetryLocked()
            uplink = best?.peerID
            best to changed
        }
        val chosen = best?.let { Nearby(it.peerID, it.hops) }
        if (_nearby.value != chosen) _nearby.value = chosen
        if (!changed) return
        val context = app
        if (best != null && context != null &&
            (MeshmoLxmf.engine.value == MeshmoLxmf.Engine.STOPPED || MeshmoLxmf.engine.value == MeshmoLxmf.Engine.FAILED)) {
            // Reticulum starts the first time a nearby antenna is found; runtimeReady() then
            // hands it the antenna phone.
            requestStart(best.peerID, manual = false)
            return
        }
        MeshmoLxmf.setUplink(best?.peerID)
        Log.i(TAG, if (best == null) "No nearby antenna" else "Using a nearby antenna")
    }
}
