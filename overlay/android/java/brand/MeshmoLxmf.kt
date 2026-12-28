package com.bitchat.android.brand

import android.app.Application
import android.content.Context
import android.content.Intent
import android.os.SystemClock
import android.util.Log
import androidx.annotation.Keep
import androidx.annotation.VisibleForTesting
import androidx.core.app.NotificationManagerCompat
import com.bitchat.android.BuildConfig
import com.bitchat.android.service.AppShutdownCoordinator
import com.bitchat.android.service.MeshForegroundService
import com.bitchat.android.service.MeshServiceHolder
import com.bitchat.android.services.ContactDirectory
import com.bitchat.android.services.ContactIdentityResolver
import com.chaquo.python.PyObject
import com.chaquo.python.Python
import com.chaquo.python.android.AndroidPlatform
import kotlinx.coroutines.CoroutineScope
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.Job
import kotlinx.coroutines.SupervisorJob
import kotlinx.coroutines.flow.MutableStateFlow
import kotlinx.coroutines.flow.StateFlow
import kotlinx.coroutines.flow.update
import kotlinx.coroutines.launch
import kotlinx.coroutines.withContext
import kotlinx.coroutines.withTimeoutOrNull
import org.json.JSONObject
import java.io.File
import java.util.concurrent.ConcurrentHashMap
import java.util.concurrent.Executors

/**
 * Reticulum/LXMF transport for private messages, running meshmo_lxmf.py through Chaquopy.
 *
 * Kotlin owns secrets and policy: the LXMF identity key and the contact links live in
 * encrypted preferences ([MeshmoLxmfStore]), storage lives in filesDir. Reticulum allows
 * one instance per process, so after [forgetAll] or a failed start the transport stays down
 * until the app process restarts. Linking, changing or forgetting the antenna does not stop it:
 * only the radio's byte stream is swapped ([linkAntenna], [forgetAntenna]).
 */
object MeshmoLxmf {
    private const val TAG = "MeshmoLxmf"
    private const val STORAGE_DIR = "meshmo-lxmf"
    /** Debug builds only: a file holding a port enables a TCP interface on 127.0.0.1. */
    private const val DEBUG_TCP_MARKER = "meshmo-lxmf-debug-tcp-port"
    private const val DEBUG_ANNOUNCE_INTERVAL_SECONDS = 30
    private const val MAX_BUFFERED_INCOMING = 200
    private const val WIPE_TIMEOUT_MS = 15_000L

    enum class Engine { STOPPED, STARTING, RUNNING, FAILED, ENDED }
    enum class Radio { NONE, UNAVAILABLE, CONNECTING, CONFIGURING, ONLINE }

    data class Incoming(val contact: String, val id: String, val text: String, val timeMs: Long)

    /** A verified message of the public antenna room. [publicKey] is 128 hex digits. */
    data class RoomMessage(
        val id: String,
        val publicKey: String,
        val address: String,
        val nickname: String,
        val text: String,
        val timeMs: Long,
    )

    /** Outcome of [postRoom], from the result codes of meshmo_room.py. */
    enum class RoomPost { SENT, TOO_SOON, TOO_LONG, NOT_READY, FAILED }

    /** What a scanned address (QR code or room message) leads to; see [acceptScanned]. */
    sealed interface Scan {
        /** The address's own LXMF-only conversation, to open. */
        data class Open(val conversation: String) : Scan
        /** The address belongs to another conversation: say so, never open it silently. */
        data class LinkedTo(val contact: String) : Scan
        /** This phone's own address, or an address that could not be linked. */
        data object Refused : Scan
    }

    /** The linked radio: its Bluetooth address and the name it advertised. */
    data class Antenna(val address: String, val name: String?)

    /** Figures the radio reported itself; null until it has. */
    data class RadioStats(val batteryPercent: Int? = null, val airtimePercent: Double? = null)

    /** Python must start and build Reticulum on one thread: it installs signal handlers. */
    private val worker = Executors.newSingleThreadExecutor { Thread(it, "MeshmoLxmf") }
    private val scope = CoroutineScope(SupervisorJob() + Dispatchers.Default)
    private var peer: PyObject? = null
    @Volatile private var link: MeshmoRNodeLink? = null
    private var linkWatcher: Job? = null
    /** Whether the running Reticulum was built with the radio interface. */
    private var radioInterface = false
    @Volatile private var debugTcp = false
    /** A nearby Meshmo's antenna carries our traffic (MeshmoRelay). */
    @Volatile private var uplinkActive = false
    @Volatile private var reportedStats = RadioStats()
    @Volatile private var pythonRadio = "none"
    /** Guards [updateRadio] and [publishStats], which the worker, a coroutine and Python threads all call. */
    private val radioLock = Any()
    @Volatile @VisibleForTesting internal var store: MeshmoLxmfStore? = null
    @Volatile @VisibleForTesting internal var links: MeshmoLxmfLinks? = null
    private val wipeLock = Any()
    /** Bumped by [forgetAll]. A start that began before it neither stores an identity nor runs. */
    @Volatile private var wipeGeneration = 0
    /** LXMF addresses whose private messages are dropped. */
    private val blockedAddresses = BlockList("LXMF") { it.blockedAddresses() }
    /** This phone's identity from the launch on: the address exchange needs neither Python nor an antenna. */
    @Volatile private var own: MeshmoLxmfIdentity? = null
    private val pending = ConcurrentHashMap<String, String>()
    /** Public keys blocked in the public antenna room. */
    private val roomBlocked = BlockList("room") { it.blockedRoomAuthors().keys.toSet() }
    private val buffered = ArrayDeque<Incoming>()

    private val _engine = MutableStateFlow(Engine.STOPPED)
    private val _address = MutableStateFlow<String?>(null)
    private val _stampReady = MutableStateFlow(false)
    private val _radio = MutableStateFlow(Radio.NONE)
    private val _antenna = MutableStateFlow<Antenna?>(null)
    private val _radioStats = MutableStateFlow(RadioStats())
    private val _searchingSince = MutableStateFlow<Long?>(null)
    private val _restartNeeded = MutableStateFlow(false)
    private val _roomOnline = MutableStateFlow(false)
    private val _blockGeneration = MutableStateFlow(0)
    val engine: StateFlow<Engine> = _engine
    /** This phone's LXMF address (32 hex digits) while running. */
    val address: StateFlow<String?> = _address
    /** False while the first announce stamp is computed (minutes on a phone). */
    val stampReady: StateFlow<Boolean> = _stampReady
    val radio: StateFlow<Radio> = _radio
    /** The radio chosen on the antenna screen, or null. Filled by [loadAntenna]. */
    val antenna: StateFlow<Antenna?> = _antenna
    val radioStats: StateFlow<RadioStats> = _radioStats
    /** SystemClock.elapsedRealtime() since the linked radio is being looked for, or null. */
    val searchingSince: StateFlow<Long?> = _searchingSince
    /** The chosen radio cannot be used until the app process restarts. */
    val restartNeeded: StateFlow<Boolean> = _restartNeeded
    /** True while a message posted in the public antenna room can reach the air. */
    val roomOnline: StateFlow<Boolean> = _roomOnline
    /** Changes each time an LXMF or room block is added or removed, so screens read them again. */
    val blockGeneration: StateFlow<Int> = _blockGeneration

    /** (contact, message id, delivered). */
    @Volatile var onDelivery: ((String, String, Boolean) -> Unit)? = null
    /** Message id: a propagation node keeps it for its recipient, who has not received it yet. */
    @Volatile var onStored: ((String) -> Unit)? = null
    /** A linked contact was heard over the antenna network. */
    @Volatile var onReachable: ((String) -> Unit)? = null
    /** Our messages can reach the air again. */
    @Volatile var onOnline: (() -> Unit)? = null
    /** Returns false when the message could not be taken; it is then kept for the next receiver. */
    @Volatile private var receiver: ((Incoming) -> Boolean)? = null
    /** Messages of the public antenna room, already verified and not from a blocked author. */
    @Volatile var onRoomMessage: ((RoomMessage) -> Unit)? = null

    /** [relay]: started because a nearby Meshmo lends its antenna (MeshmoRelay), without one of ours. */
    data class Options(val debugTcpPort: Int? = null, val rnodeDevice: String? = null, val relay: Boolean = false) {
        val enabled get() = debugTcpPort != null || rnodeDevice != null || relay
    }

    internal fun store(context: Context): MeshmoLxmfStore =
        store ?: synchronized(this) {
            store ?: MeshmoLxmfStore.encrypted(context.applicationContext).also { store = it }
        }

    internal fun links(context: Context): MeshmoLxmfLinks =
        links ?: synchronized(this) {
            links ?: MeshmoLxmfLinks(store(context)).also { links = it }
        }

    /** Short only for the debug TCP bench: a borrowed antenna is on the air like our own. */
    internal fun announceIntervalSeconds(options: Options): Int =
        if (options.debugTcpPort != null && options.rnodeDevice == null) DEBUG_ANNOUNCE_INTERVAL_SECONDS
        else MeshmoRadioProfile.ANNOUNCE_INTERVAL_SECONDS

    private fun storageDir(context: Context) = File(context.applicationContext.filesDir, STORAGE_DIR)

    fun configuredOptions(context: Context): Options {
        val debugPort = if (BuildConfig.DEBUG) {
            File(context.filesDir, DEBUG_TCP_MARKER).takeIf { it.isFile }
                ?.readText()?.trim()?.toIntOrNull()?.takeIf { it in 1024..65535 }
        } else null
        return Options(debugTcpPort = debugPort, rnodeDevice = store(context).rnodeDevice())
    }

    /**
     * This phone's identity, stored on first use. Throws when it cannot be stored, or when a
     * panic wipe ran meanwhile: no identity is stored after it.
     */
    private fun loadIdentity(app: Context): MeshmoLxmfIdentity {
        val generation = wipeGeneration
        val keys = store(app)
        val stored = keys.identityKey()
        // Without a stored identity, any storage left behind belongs to no one.
        if (stored == null) storageDir(app).deleteRecursively()
        val identity = MeshmoLxmfIdentity(stored ?: MeshmoLxmfIdentity.newKey())
        synchronized(wipeLock) {
            check(generation == wipeGeneration && (stored != null || keys.saveIdentityKey(identity.privateKey))) {
                "LXMF identity not stored"
            }
            own = identity
        }
        return identity
    }

    /**
     * Prepares this phone's address, so that two Meshmo exchange theirs over Bluetooth before
     * either has an antenna. The transport itself starts only when a radio (or, in debug
     * builds, the TCP interface) is configured.
     */
    fun startIfConfigured(context: Context) = worker.execute {
        runCatching { loadIdentity(context.applicationContext) }
            .onFailure { Log.e(TAG, "LXMF address not ready", it) }
        runCatching { configuredOptions(context) }
            .onSuccess {
                if (it.enabled) {
                    MeshmoRelay.cancelRetry()
                    startOnWorker(context, it)
                }
            }
            .onFailure { Log.e(TAG, "Cannot read LXMF settings", it) }
    }

    /** Starts without a radio of ours, the first time a nearby Meshmo lends its antenna. */
    fun startForRelay(context: Context, allowed: () -> Boolean, failed: () -> Unit) = worker.execute {
        if (!allowed() || !canStart()) return@execute
        val options = try {
            configuredOptions(context)
        } catch (error: Exception) {
            Log.e(TAG, "Cannot read LXMF settings", error)
            if (allowed() && canStart() && !Python.isStarted()) {
                _engine.value = Engine.FAILED
                failed()
            }
            return@execute
        }
        if (!allowed()) return@execute
        startOnWorker(context, options.copy(relay = true))
        if (_engine.value == Engine.FAILED) failed()
    }

    /** Antenna sharing (MeshmoRelay): lend our antenna, or stop. */
    fun setSharing(enabled: Boolean) {
        val running = peer ?: return
        runCatching { running.callAttr("set_sharing", enabled) }.onFailure { Log.w(TAG, "Sharing", it) }
    }

    /** Antenna sharing: a Reticulum packet received over Bluetooth, "to_antenna" or "from_antenna". */
    fun tunnelIn(kind: String, peerID: String, packet: ByteArray) {
        val running = peer ?: return
        runCatching { running.callAttr("tunnel_in", kind, peerID, packet) }.onFailure { Log.w(TAG, "Tunnel", it) }
    }

    /** Antenna sharing: use the antenna of [peerID], or none. */
    fun setUplink(peerID: String?) {
        uplinkActive = peerID != null && peer != null
        peer?.let { running ->
            runCatching { running.callAttr("set_uplink", peerID) }.onFailure { Log.w(TAG, "Uplink", it) }
        }
        updateRadio()
    }

    private fun startOnWorker(context: Context, options: Options) {
        try {
            buildOnWorker(context, options)
        } finally {
            refreshRestartNeeded()
        }
    }

    private fun canStart() = _engine.value == Engine.STOPPED || _engine.value == Engine.FAILED

    private fun buildOnWorker(context: Context, options: Options) {
        if (!canStart()) return
        _engine.value = Engine.STARTING
        val app = context.applicationContext
        val generation = wipeGeneration
        var radioLink: MeshmoRNodeLink? = null
        var instance: PyObject? = null
        try {
            val keys = store(app)
            links(app)
            // Read once here, off the main thread; received messages are checked against it.
            blockedAddresses.get(keys)
            val key = loadIdentity(app).privateKey
            if (!Python.isStarted()) Python.start(AndroidPlatform(app))
            radioLink = options.rnodeDevice?.let { MeshmoRNodeLink(app, it) }
            val json = JSONObject()
                .put("debug", BuildConfig.DEBUG)
                .put("announce_interval", announceIntervalSeconds(options))
            if (BuildConfig.DEBUG && options.debugTcpPort != null) json.put("debug_tcp_port", options.debugTcpPort)
            if (radioLink != null) json.put("rnode", JSONObject(MeshmoRadioProfile.asConfig()))
            val module = Python.getInstance().getModule("meshmo_lxmf")
            instance = module.callAttr("Peer", storageDir(app).path, key, json.toString(), Callback(app), radioLink)
            val running = synchronized(wipeLock) {
                (generation == wipeGeneration).also { if (it) peer = instance }
            }
            if (!running) {
                abandonStart(instance, radioLink)
                _engine.value = Engine.ENDED
                return
            }
            radioInterface = radioLink != null
            debugTcp = BuildConfig.DEBUG && options.debugTcpPort != null
            link = radioLink
            linkWatcher = radioLink?.let { l -> scope.launch { l.state.collect { updateRadio() } } }
            _address.value = requireNotNull(instance.get("address")).toString()
            // Linked addresses: Reticulum may have lost their keys with the process, or never had
            // them when the exchange came before it started. Without the key, a message from the
            // address is dropped although its sender saw it delivered.
            links(app).keys().forEach { (linked, linkedKey) ->
                runCatching { instance.callAttr("accept_exchange", MeshmoLxmfAddressCodec.unhex(linked), linkedKey) }
                    .onFailure { Log.w(TAG, "Linked address not restored", it) }
            }
            _engine.value = Engine.RUNNING
            updateRadio()
            MeshmoRelay.runtimeReady()
        } catch (e: Throwable) {
            Log.e(TAG, "LXMF startup failed", e)
            // Nothing may keep running: the radio link and Reticulum's traffic stop here.
            abandonStart(instance, radioLink)
            // Reticulum may be half-initialised: it cannot be built again in this process.
            _engine.value = if (Python.isStarted()) Engine.ENDED else Engine.FAILED
        }
    }

    /** Releases what a start that did not finish had opened. */
    private fun abandonStart(instance: PyObject?, radioLink: MeshmoRNodeLink?) {
        runCatching { instance?.callAttr("shutdown") }.onFailure { Log.w(TAG, "LXMF shutdown", it) }
        radioLink?.shutdown()
        if (instance != null && peer === instance) peer = null
        if (radioLink != null && link === radioLink) link = null
        linkWatcher?.cancel()
        linkWatcher = null
        _address.value = null
        radioInterface = false
        debugTcp = false
    }

    private fun updateRadio(): Unit = synchronized(radioLock) {
        val state = link?.state?.value
        val radio = when {
            link == null -> Radio.NONE
            pythonRadio == "online" && state == MeshmoRNodeLink.State.READY -> Radio.ONLINE
            state == MeshmoRNodeLink.State.NO_PERMISSION || state == MeshmoRNodeLink.State.BLUETOOTH_OFF -> Radio.UNAVAILABLE
            state == MeshmoRNodeLink.State.READY -> Radio.CONFIGURING
            else -> Radio.CONNECTING
        }
        _radio.value = radio
        when (radio) {
            Radio.CONNECTING, Radio.CONFIGURING ->
                if (_searchingSince.value == null) _searchingSince.value = SystemClock.elapsedRealtime()
            else -> _searchingSince.value = null
        }
        val wasOnline = _roomOnline.value
        _roomOnline.value = _engine.value == Engine.RUNNING && (radio == Radio.ONLINE || debugTcp || uplinkActive)
        if (_roomOnline.value && !wasOnline) onOnline?.invoke()
        publishStats()
    }

    private fun publishStats(): Unit = synchronized(radioLock) {
        _radioStats.value = if (_radio.value == Radio.ONLINE) reportedStats else RadioStats()
    }

    private fun refreshRestartNeeded() {
        _restartNeeded.value = _antenna.value != null && when (_engine.value) {
            Engine.ENDED -> true
            Engine.RUNNING -> !radioInterface
            else -> false
        }
    }

    /** Reads the antenna choice into [antenna]. Encrypted preferences are slow: off the main thread. */
    fun loadAntenna(context: Context) {
        // The debug demo keeps its fictional antenna (showDemoAntenna).
        if (BrandDemo.active) return
        worker.execute { readAntennaOnWorker(context.applicationContext) }
    }

    /**
     * Debug demo only ([BrandDemo]): shows a linked antenna with its address ready. Nothing
     * starts and no radio link exists, so [canSend] stays false and [postRoom] refuses.
     */
    internal fun showDemoAntenna(antenna: Antenna, stats: RadioStats, address: String) {
        if (!BrandDemo.active) return
        _antenna.value = antenna
        _radioStats.value = stats
        _address.value = address
        _stampReady.value = true
        _engine.value = Engine.RUNNING
        _radio.value = Radio.ONLINE
        _roomOnline.value = true
    }

    private fun readAntennaOnWorker(app: Context): Antenna? {
        val chosen = runCatching {
            val keys = store(app)
            keys.rnodeDevice()?.let { Antenna(it, keys.rnodeName()) }
        }.onFailure { Log.e(TAG, "Cannot read the antenna choice", it) }.getOrNull()
        _antenna.value = chosen
        refreshRestartNeeded()
        return chosen
    }

    /**
     * Uses the bonded radio at [bluetoothAddress] from now on. Starts the transport when it
     * is down, or hands the running one its new byte stream. [done] receives false when the
     * choice could not be stored.
     */
    fun linkAntenna(context: Context, bluetoothAddress: String, name: String?, done: (Boolean) -> Unit = {}) {
        MeshmoRelay.cancelRetry()
        val app = context.applicationContext
        worker.execute {
            val stored = runCatching { setRNodeDevice(app, bluetoothAddress, name) }.getOrDefault(false)
            // Answer before the transport starts: its first start takes several seconds.
            if (stored) readAntennaOnWorker(app)
            done(stored)
            if (stored) applyAntennaOnWorker(app)
        }
    }

    /**
     * Clears the radio choice and drops its Bluetooth link. Conversations, links and the
     * LXMF identity stay; private messages go through BitChat alone until a radio is linked.
     */
    fun forgetAntenna(context: Context, done: (Boolean) -> Unit = {}) {
        MeshmoRelay.cancelRetry()
        val app = context.applicationContext
        worker.execute {
            val cleared = runCatching { setRNodeDevice(app, null) }.getOrDefault(false)
            if (cleared) applyAntennaOnWorker(app)
            done(cleared)
        }
    }

    private fun applyAntennaOnWorker(app: Context) {
        val chosen = readAntennaOnWorker(app)
        when (_engine.value) {
            Engine.STOPPED, Engine.FAILED ->
                runCatching { configuredOptions(app) }.onSuccess { if (it.enabled) startOnWorker(app, it) }
            Engine.RUNNING -> if (radioInterface) swapLinkOnWorker(app, chosen?.address)
            // ENDED: Reticulum cannot be built again in this process; see restartNeeded.
            else -> Unit
        }
        readAntennaOnWorker(app)
    }

    /** Replaces the byte stream of the running radio interface; null leaves it unlinked. */
    private fun swapLinkOnWorker(app: Context, device: String?) {
        val running = peer ?: return
        linkWatcher?.cancel()
        linkWatcher = null
        val next = device?.let { MeshmoRNodeLink(app, it) }
        val previous = link
        link = next
        // The Python side opens the new stream once the old one is gone.
        val accepted = runCatching { running.callAttr("set_rnode_link", next)?.toBoolean() == true }
            .onFailure { Log.w(TAG, "Radio link swap failed", it) }.getOrDefault(false)
        previous?.shutdown()
        if (!accepted) {
            next?.shutdown()
            link = null
        } else if (next != null) {
            linkWatcher = scope.launch { next.state.collect { updateRadio() } }
        }
        // pythonRadio is left alone: Python reports only changes, and "online" counts
        // only once the new link itself is ready.
        reportedStats = RadioStats()
        updateRadio()
    }

    /** This phone's address to send in the exchange, or null until its identity is read. */
    fun exchangeAddress(): MeshmoLxmfAddress? = own?.address

    /** Our signed exchange v2 for the Noise session between [ownNoiseKey] and [remoteNoiseKey]. */
    fun exchangePayload(ownNoiseKey: ByteArray, remoteNoiseKey: ByteArray): ByteArray? =
        runCatching { own?.exchangePayload(ownNoiseKey, remoteNoiseKey) }
            .onFailure { Log.w(TAG, "LXMF exchange not signed", it) }
            .getOrNull()

    /** Stores the addresses received before their contact became a favorite or had a conversation. */
    internal fun persistKeptLinks() = worker.execute {
        runCatching { links?.persistKept(MeshmoLxmfRetention::kept) }.onFailure { Log.w(TAG, "Links not stored", it) }
    }

    /**
     * Exchange [payload], already checked by MeshmoLxmfExchange against [senderNoiseKey] (the
     * session's remote static key) and [ownNoiseKey]. While running, Reticulum checks it again
     * and remembers the identity, so the peer is reachable before any announce. Then the
     * address is linked to [contact] if the link rules allow it, stored only when [keep].
     * [done] receives whether the exchange itself was valid.
     */
    fun acceptExchange(
        context: Context,
        contact: String,
        payload: ByteArray,
        senderNoiseKey: ByteArray,
        ownNoiseKey: ByteArray,
        keep: Boolean,
        done: (Boolean) -> Unit,
    ) = worker.execute {
        val exchange = MeshmoLxmfAddressCodec.decode(payload)
        val running = peer
        val checked = when {
            exchange == null -> null
            running == null -> exchange.address.hex.takeIf {
                MeshmoLxmfAddressCodec.verify(exchange, senderNoiseKey, ownNoiseKey)
            }
            else -> runCatching {
                running.callAttr("accept_signed_exchange", payload, senderNoiseKey, ownNoiseKey)?.toString()
            }.onFailure { Log.w(TAG, "LXMF address check failed", it) }.getOrNull()
        }
        if (exchange == null || checked == null || checked != exchange.address.hex) {
            done(false)
            return@execute
        }
        val bound = runCatching { links(context).bindExchange(contact, checked, keep, exchange.address.publicKey) }.getOrDefault(MeshmoLxmfLinks.Bound.REFUSED)
        if (bound == MeshmoLxmfLinks.Bound.REFUSED) Log.w(TAG, "LXMF address not linked: rejected by the link rules")
        else joinRequest(context, checked, contact)
        done(true)
    }

    /** Stores the radio choice only; [linkAntenna] and [forgetAntenna] also apply it. */
    private fun setRNodeDevice(context: Context, bluetoothAddress: String?, name: String? = null): Boolean =
        store(context).setRNodeDevice(bluetoothAddress, name)

    /** True while a private message can leave over LXMF: transport up, with a radio, a nearby antenna or debug TCP. */
    private fun canSend(): Boolean = when (_engine.value) {
        Engine.RUNNING -> link != null || debugTcp || uplinkActive
        // Only a configured transport starts; the worker sends once startup is over.
        Engine.STARTING -> true
        else -> false
    }

    /** The QR form of this phone's address, or null until its identity is read. */
    fun ownQr(): String? = exchangeAddress()?.let(MeshmoLxmfAddressCodec::qr)

    /**
     * Address read from a QR code or taken from a room message. Opens its own LXMF-only
     * conversation, linked now if needed. An address already linked to a Bluetooth contact
     * gives [Scan.LinkedTo]: the person is told, never redirected in silence. What the address
     * already sent as a request joins the conversation, unless [joinRequest] is false: the
     * caller then moves it. Blocking: call off the main thread.
     */
    fun acceptScanned(context: Context, address: MeshmoLxmfAddress, joinRequest: Boolean = true): Scan {
        if (!MeshmoLxmfAddressCodec.matches(address) || address == exchangeAddress()) return Scan.Refused
        val keys = store(context)
        val book = links(context)
        val conversation = MeshmoLxmfLinkRules.LXMF_CONTACT_PREFIX + address.hex
        val linked = book.contact(address.hex)
        when {
            linked == conversation -> Unit
            linked != null -> return Scan.LinkedTo(linked)
            !book.bindScanned(address.hex) -> return Scan.Refused
        }
        keys.saveKey(address.hex, address.publicKey)
        // Reticulum learns the key behind the address, so a message can leave before any announce.
        worker.execute {
            runCatching { peer?.callAttr("accept_exchange", address.destinationHash, address.publicKey) }
                .onFailure { Log.w(TAG, "Scanned address not remembered", it) }
        }
        if (joinRequest) joinRequest(context, address.hex, conversation)
        return Scan.Open(conversation)
    }

    /** [address] is linked to [contact] now: a request waiting from it goes to that conversation. Blocking. */
    private fun joinRequest(context: Context, address: String, contact: String) {
        val request = runCatching { MeshmoRequests.take(store(context), address) }
            .onFailure { Log.w(TAG, "Request not joined", it) }.getOrNull() ?: return
        if (MeshmoLxmfLinkRules.isLxmfOnlyContact(contact) && BrandAliases.nameOf(contact) == null) {
            BrandAliases.set(context, contact, MeshmoRequestRules.conversationName(request))
        }
        request.messages.forEach { deliverIncoming(Incoming(contact, it.id, it.text, it.timeMs)) }
    }

    /** Name to show for a conversation, as in [Scan.LinkedTo]. */
    fun conversationName(contact: String): String =
        BrandAliases.nameOf(contact) ?: runCatching { ContactDirectory.resolve(contact).displayName }.getOrNull()?.takeIf { it.isNotBlank() }
            ?: ContactIdentityResolver.fingerprintFromContactConversationId(contact)?.take(8)
            ?: contact.removePrefix(MeshmoLxmfLinkRules.LXMF_CONTACT_PREFIX).take(8)

    /**
     * Sends a private message over LXMF when [contact] is linked to an address. Returns true
     * when the conversation is LXMF-only and must not go through the BitChat router.
     */
    fun dispatch(context: Context, contact: String, text: String, messageId: String): Boolean {
        val lxmfOnly = MeshmoLxmfLinkRules.isLxmfOnlyContact(contact)
        // Without a radio nothing is queued: the message goes through BitChat alone.
        val book = if (canSend()) runCatching { links(context) }.getOrNull() else null
        val destination = book?.let { runCatching { it.address(contact) }.getOrNull() }
        if (book == null || destination == null || isAddressBlocked(destination)) {
            if (lxmfOnly) onDelivery?.invoke(contact, messageId, false)
            return lxmfOnly
        }
        pending[messageId] = contact
        MeshmoRoutes.antennaQueued(messageId)
        worker.execute {
            // A private conversation exists now: an address kept in memory may be stored.
            // Here rather than on the caller's thread, which is the main one: this writes
            // encrypted preferences. The send below uses [destination], not the stored link.
            runCatching { book.persist(contact) }
            val running = peer
            if (running == null) {
                reportDelivery(messageId, false)
                return@execute
            }
            runCatching { running.callAttr("send", destination, text, messageId) }
                .onFailure {
                    Log.w(TAG, "LXMF send rejected: ${it.message}")
                    reportDelivery(messageId, false)
                }
        }
        return lxmfOnly
    }

    /** True while LXMF works on the message [id]. */
    fun isPending(id: String): Boolean = pending.containsKey(id)

    /** Tells [onDelivery] how the message [id] ended, once: later reports for it are ignored. */
    private fun reportDelivery(id: String, delivered: Boolean) {
        val contact = pending.remove(id) ?: return
        onDelivery?.invoke(contact, id, delivered)
    }

    /**
     * Posts [text] in the public antenna room under [nickname]. [messageId] is a UUID.
     * [done] runs on the transport thread.
     */
    fun postRoom(text: String, nickname: String, messageId: String, done: (RoomPost) -> Unit) = worker.execute {
        val running = peer
        val result = if (running == null || !_roomOnline.value) RoomPost.NOT_READY else runCatching {
            when (running.callAttr("room_post", text, nickname, messageId)?.toString()) {
                "sent" -> RoomPost.SENT
                "too_soon" -> RoomPost.TOO_SOON
                "too_long" -> RoomPost.TOO_LONG
                "not_ready" -> RoomPost.NOT_READY
                else -> RoomPost.FAILED
            }
        }.onFailure { Log.w(TAG, "Room post rejected: ${it.message}") }.getOrDefault(RoomPost.FAILED)
        done(result)
    }

    /**
     * A block list read once from the store, then kept in memory. [get] gives null while the
     * store cannot be read, so callers can refuse rather than let a blocked person through.
     * Reading blocks: the first [get] is made off the main thread.
     */
    private class BlockList(private val name: String, private val read: (MeshmoLxmfStore) -> Set<String>) {
        @Volatile private var cached: Set<String>? = null

        fun get(keys: MeshmoLxmfStore?): Set<String>? =
            cached ?: synchronized(this) {
                cached ?: keys?.let {
                    runCatching { read(it) }
                        .onFailure { e -> Log.e(TAG, "Cannot read the $name block list", e) }
                        .getOrNull()
                }?.also { cached = it }
            }

        /** Applies [change] after the store was written; [known] is the list as [get] gave it before. */
        fun update(known: Set<String>, change: (Set<String>) -> Set<String>) =
            synchronized(this) { cached = change(cached ?: known) }

        /** Panic wipe: the stored list goes with the preferences, start again from an empty one. */
        fun clear() {
            cached = emptySet()
        }
    }

    /**
     * Blocks the author behind [publicKey] in the public antenna room, and their private LXMF
     * messages (the address derived from the same key), as a block of a Bluetooth person
     * covers their private messages. Blocking.
     */
    fun blockRoomAuthor(context: Context, publicKey: String, nickname: String): Boolean {
        val keys = store(context)
        val known = roomBlocked.get(keys) ?: return false
        if (!keys.blockRoomAuthor(publicKey, nickname)) return false
        roomBlocked.update(known) { it + publicKey }
        return blockAddress(context, roomAuthorAddress(publicKey))
    }

    /** Drops private LXMF messages from [address] from now on, in any conversation. Blocking. */
    fun blockAddress(context: Context, address: String): Boolean {
        val keys = store(context)
        val known = blockedAddresses.get(keys) ?: return false
        if (!keys.blockAddress(address)) return false
        blockedAddresses.update(known) { it + address }
        _blockGeneration.update { it + 1 }
        runCatching { MeshmoRequests.take(keys, address) }.onFailure { Log.w(TAG, "Request not removed", it) }
        return true
    }

    /**
     * Undoes [blockRoomAuthor]: the author's room messages and their private LXMF messages
     * (the address derived from the same key) come through again. Blocking.
     */
    fun unblockRoomAuthor(context: Context, publicKey: String): Boolean {
        val keys = store(context)
        val known = roomBlocked.get(keys) ?: return false
        if (!keys.unblockRoomAuthor(publicKey)) return false
        roomBlocked.update(known) { it - publicKey }
        if (!MeshmoRoomRules.isPublicKey(publicKey)) return true
        return unblockAddress(context, roomAuthorAddress(publicKey))
    }

    /** Undoes [blockAddress]. Blocking. */
    fun unblockAddress(context: Context, address: String): Boolean {
        val keys = store(context)
        val known = blockedAddresses.get(keys) ?: return false
        if (!keys.unblockAddress(address)) return false
        blockedAddresses.update(known) { it - address }
        _blockGeneration.update { it + 1 }
        return true
    }

    /** True when private messages from [address] are blocked; false while the list cannot be read. Blocking. */
    fun isBlocked(context: Context, address: String): Boolean =
        runCatching { blockedAddresses.get(store(context))?.contains(address) == true }.getOrDefault(false)

    /** The LXMF address derived from a room author's [publicKey] (128 hex digits). */
    fun roomAuthorAddress(publicKey: String): String =
        MeshmoLxmfAddressCodec.hex(MeshmoLxmfAddressCodec.deliveryHash(MeshmoLxmfAddressCodec.unhex(publicKey)))

    /** True for a blocked address, and while the block list cannot be read (nothing is shown). */
    private fun isAddressBlocked(address: String): Boolean = blockedAddresses.get(store)?.contains(address) != false

    /** Sets the conversation sink and hands it any messages that arrived without one. */
    fun setReceiver(handler: ((Incoming) -> Boolean)?) {
        receiver = handler
        if (handler == null) return
        val backlog = synchronized(buffered) { buffered.toList().also { buffered.clear() } }
        backlog.forEach(::deliverIncoming)
    }

    private fun deliverIncoming(message: Incoming) {
        if (receiver?.invoke(message) == true) return
        synchronized(buffered) {
            if (buffered.size >= MAX_BUFFERED_INCOMING) buffered.removeFirst()
            buffered.addLast(message)
        }
    }

    /** Stops the transport. It can start again only in a new process. */
    private fun shutdownOnWorker() {
        val running = peer
        peer = null
        runCatching { running?.callAttr("shutdown") }.onFailure { Log.w(TAG, "LXMF shutdown", it) }
        link?.shutdown()
        link = null
        linkWatcher?.cancel()
        linkWatcher = null
        pending.clear()
        if (running != null) _engine.value = Engine.ENDED
        _address.value = null
        own = null
        _stampReady.value = false
        pythonRadio = "none"
        reportedStats = RadioStats()
        radioInterface = false
        debugTcp = false
        uplinkActive = false
        updateRadio()
        refreshRestartNeeded()
    }

    /**
     * Panic wipe: erases the identity, links, radio choice and Reticulum/LXMF storage, stops
     * the transport, then erases again what Reticulum wrote while stopping. A start already
     * under way stores nothing afterwards (wipe generation). Returns true only when the stop
     * finished and all of it is gone. Reticulum's own threads cannot be stopped: call
     * [endProcessAfterWipe] once the rest of the wipe is done.
     */
    suspend fun forgetAll(context: Context): Boolean = withContext(Dispatchers.IO) {
        val app = context.applicationContext
        synchronized(wipeLock) {
            wipeGeneration += 1
            own = null
        }
        synchronized(buffered) { buffered.clear() }
        MeshmoLxmfExchange.forget()
        MeshmoRelay.wipe()
        MeshmoRoutes.forget()
        BrandAliases.wipe(app)
        BrandNotifications.forget()
        BrandNotificationPrivacy.reset(app)
        links?.forgetMemory()
        // The block lists go with the preferences below; start again from empty ones.
        roomBlocked.clear()
        blockedAddresses.clear()
        _blockGeneration.update { it + 1 }
        MeshmoRoomChat.forget()
        MeshmoRequests.forget()
        // First pass now, in case the stop below never returns.
        eraseStorage(app)
        val stopped = withTimeoutOrNull(WIPE_TIMEOUT_MS) {
            val done = java.util.concurrent.CompletableFuture<Unit>()
            worker.execute { runCatching { shutdownOnWorker() }; done.complete(Unit) }
            while (!done.isDone) kotlinx.coroutines.delay(50)
        } != null
        if (!stopped) Log.e(TAG, "LXMF did not stop within the wipe timeout")
        // Second pass: the router and Reticulum persist their state while they stop, and a
        // message may have come as a request until then.
        MeshmoRequests.forget()
        val erased = eraseStorage(app)
        _antenna.value = null
        _restartNeeded.value = false
        stopped && erased
    }

    private fun eraseStorage(app: Context): Boolean {
        val prefsCleared = runCatching { store(app).clear() }.getOrDefault(false)
        val dir = storageDir(app)
        dir.deleteRecursively()
        File(app.filesDir, DEBUG_TCP_MARKER).delete()
        return prefsCleared && !dir.exists()
    }

    /**
     * After a panic wipe, when Reticulum ran in this process: its jobs thread cannot be
     * stopped and would keep the old identity in memory, so the process ends the way the
     * app's own Quit does (AppShutdownCoordinator). When Python never started the app goes on
     * with a new identity, and antenna sharing with it.
     */
    fun endProcessAfterWipe(context: Context) {
        val app = context.applicationContext as? Application ?: return
        if (!Python.isStarted()) {
            startIfConfigured(app)
            MeshmoRelay.start(app)
            return
        }
        Log.w(TAG, "Ending the process after the panic wipe")
        AppShutdownCoordinator.requestFullShutdownAndKill(
            app = app,
            mesh = MeshServiceHolder.unifiedMeshService,
            notificationManager = NotificationManagerCompat.from(app),
            stopForeground = {},
            stopService = { runCatching { app.stopService(Intent(app, MeshForegroundService::class.java)) } },
        )
    }

    /** Called from Python threads. Method names are part of the meshmo_lxmf.py contract. */
    @Keep
    class Callback(private val app: Context) {
        @Keep fun pending(id: String): Boolean = MeshmoLxmf.pending.containsKey(id)

        @Keep fun delivery(id: String, delivered: Boolean) = reportDelivery(id, delivered)

        /** The recipient did not answer and a propagation node keeps the message (meshmo_mailbox.py). */
        @Keep fun stored(id: String) {
            if (MeshmoLxmf.pending.remove(id) != null) onStored?.invoke(id)
        }

        /** The person behind [address] was just heard. */
        @Keep fun reachable(address: String) {
            links?.contact(address)?.let { onReachable?.invoke(it) }
        }

        /** [publicKey]: the sender's, as 128 hex digits. */
        @Keep fun received(source: String, id: String, text: String, time: Long, publicKey: String) {
            // Blocked addresses stop here, and nothing is shown while the list cannot be read.
            if (isAddressBlocked(source)) return
            val book = links ?: return
            // Only linked addresses reach a conversation; anyone else asks first.
            val contact = book.contact(source) ?: return requested(book, source, id, text, time, publicKey)
            // A private conversation exists now: an address kept in memory may be stored.
            runCatching { book.persist(contact) }
            deliverIncoming(Incoming(contact, id, text, time))
        }

        /** Accepting needs the key behind the address: without it, or with another one, nothing is kept. */
        private fun requested(book: MeshmoLxmfLinks, source: String, id: String, text: String, time: Long, publicKey: String) {
            if (!MeshmoRoomRules.isPublicKey(publicKey) || roomAuthorAddress(publicKey) != source) return
            val isNew = runCatching { MeshmoRequests.received(store(app), source, publicKey, MeshmoRequest.Message(id, text, time)) }
                .onFailure { Log.e(TAG, "Request not kept", it) }.getOrDefault(false)
            // The address may have been linked meanwhile.
            val contact = book.contact(source)
            if (contact != null) joinRequest(app, source, contact) else if (isNew) BrandNotifications.newRequest(app)
        }

        /**
         * A message of the public antenna room, verified by meshmo_room.py. The address is
         * derived again here, and blocked authors stop here.
         */
        @Keep fun roomMessage(id: String, publicKey: String, address: String, nickname: String, text: String, time: Long) {
            if (!MeshmoRoomRules.isPublicKey(publicKey)) return
            if (roomAuthorAddress(publicKey) != address) return
            // Without a readable block list nothing is shown.
            if (roomBlocked.get(store)?.contains(publicKey) != false) return
            // An address blocked from its antenna conversation, before its key was known.
            if (isAddressBlocked(address)) return
            onRoomMessage?.invoke(RoomMessage(id, publicKey, address, nickname, text, time))
        }

        @Keep fun status(stampReady: Boolean, radio: String) {
            _stampReady.value = stampReady
            pythonRadio = radio
            updateRadio()
        }

        /** Antenna sharing: a Reticulum packet for [peerID] to carry over Bluetooth. */
        @Keep fun tunnelOut(kind: String, peerID: String, packet: ByteArray) = MeshmoRelay.send(kind, peerID, packet)

        /** Battery and long-window airtime percent; -1 for a value the radio has not reported. */
        @Keep fun radioStats(battery: Int, airtime: Double) {
            reportedStats = RadioStats(MeshmoAntennaRules.battery(battery), MeshmoAntennaRules.airtime(airtime))
            publishStats()
        }
    }
}
