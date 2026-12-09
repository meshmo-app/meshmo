package com.bitchat.android.brand

import android.content.Context
import android.os.SystemClock
import android.util.Log
import androidx.annotation.Keep
import com.bitchat.android.BuildConfig
import com.chaquo.python.PyObject
import com.chaquo.python.Python
import com.chaquo.python.android.AndroidPlatform
import kotlinx.coroutines.CoroutineScope
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.Job
import kotlinx.coroutines.SupervisorJob
import kotlinx.coroutines.flow.MutableStateFlow
import kotlinx.coroutines.flow.StateFlow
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
 * one instance per process, so after [stop] or [forgetAll] the transport stays down until
 * the app process restarts. Linking, changing or forgetting the antenna does not stop it:
 * only the radio's byte stream is swapped ([linkAntenna], [forgetAntenna]).
 */
object MeshmoLxmf {
    private const val TAG = "MeshmoLxmf"
    private const val STORAGE_DIR = "meshmo-lxmf"
    /** Debug builds only: a file holding a port enables a TCP interface on 127.0.0.1. */
    const val DEBUG_TCP_MARKER = "meshmo-lxmf-debug-tcp-port"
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
    @Volatile private var reportedStats = RadioStats()
    @Volatile private var pythonRadio = "none"
    @Volatile private var store: MeshmoLxmfStore? = null
    /** This phone's address and Reticulum public key while running, for the address exchange. */
    @Volatile private var ownAddress: MeshmoLxmfAddress? = null
    private val pending = ConcurrentHashMap<String, String>()
    /** Public keys blocked in the public antenna room; null until read from the store. */
    @Volatile private var roomBlocked: Set<String>? = null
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

    /** (contact, message id, delivered). */
    @Volatile var onDelivery: ((String, String, Boolean) -> Unit)? = null
    /** Returns false when the message could not be taken; it is then kept for later. */
    @Volatile private var receiver: ((Incoming) -> Boolean)? = null
    /** Messages of the public antenna room, already verified and not from a blocked author. */
    @Volatile var onRoomMessage: ((RoomMessage) -> Unit)? = null

    data class Options(val debugTcpPort: Int? = null, val rnodeDevice: String? = null) {
        val enabled get() = debugTcpPort != null || rnodeDevice != null
    }

    internal fun store(context: Context): MeshmoLxmfStore =
        store ?: synchronized(this) {
            store ?: MeshmoLxmfStore.encrypted(context.applicationContext).also { store = it }
        }

    private fun storageDir(context: Context) = File(context.applicationContext.filesDir, STORAGE_DIR)

    fun configuredOptions(context: Context): Options {
        val debugPort = if (BuildConfig.DEBUG) {
            File(context.filesDir, DEBUG_TCP_MARKER).takeIf { it.isFile }
                ?.readText()?.trim()?.toIntOrNull()?.takeIf { it in 1024..65535 }
        } else null
        return Options(debugTcpPort = debugPort, rnodeDevice = store(context).rnodeDevice())
    }

    /** Starts only when a radio (or, in debug builds, the TCP interface) is configured. */
    fun startIfConfigured(context: Context) = worker.execute {
        runCatching { configuredOptions(context) }
            .onSuccess { if (it.enabled) startOnWorker(context, it) }
            .onFailure { Log.e(TAG, "Cannot read LXMF settings", it) }
    }

    fun start(context: Context, options: Options) = worker.execute { startOnWorker(context, options) }

    private fun startOnWorker(context: Context, options: Options) {
        try {
            buildOnWorker(context, options)
        } finally {
            refreshRestartNeeded()
        }
    }

    private fun buildOnWorker(context: Context, options: Options) {
        if (_engine.value != Engine.STOPPED && _engine.value != Engine.FAILED) return
        _engine.value = Engine.STARTING
        val app = context.applicationContext
        try {
            val keys = store(app)
            val key = keys.identityKey()
            val dir = storageDir(app)
            // Without a stored identity, any storage left behind belongs to no one.
            if (key == null && dir.exists()) dir.deleteRecursively()
            if (!Python.isStarted()) Python.start(AndroidPlatform(app))
            val radioLink = options.rnodeDevice?.let { MeshmoRNodeLink(app, it) }
            val json = JSONObject()
                .put("debug", BuildConfig.DEBUG)
                .put("announce_interval",
                    if (radioLink != null) MeshmoRadioProfile.ANNOUNCE_INTERVAL_SECONDS else DEBUG_ANNOUNCE_INTERVAL_SECONDS)
            if (BuildConfig.DEBUG && options.debugTcpPort != null) json.put("debug_tcp_port", options.debugTcpPort)
            if (radioLink != null) json.put("rnode", JSONObject(MeshmoRadioProfile.asConfig()))
            val module = Python.getInstance().getModule("meshmo_lxmf")
            val instance = module.callAttr("Peer", dir.path, key, json.toString(), Callback(), radioLink)
            if (key == null) {
                val created = instance.callAttr("identity_key").toJava(ByteArray::class.java)
                if (!keys.saveIdentityKey(created)) {
                    instance.callAttr("shutdown")
                    radioLink?.shutdown()
                    _engine.value = Engine.ENDED
                    Log.e(TAG, "Could not store the LXMF identity")
                    return
                }
            }
            peer = instance
            radioInterface = radioLink != null
            debugTcp = BuildConfig.DEBUG && options.debugTcpPort != null
            link = radioLink
            linkWatcher = radioLink?.let { l -> scope.launch { l.state.collect { updateRadio() } } }
            val address = requireNotNull(instance.get("address")).toString()
            val publicKey = instance.callAttr("public_key").toJava(ByteArray::class.java)
            ownAddress = MeshmoLxmfAddress(hexBytes(address), publicKey)
                .takeIf { it.hex == address && MeshmoLxmfAddressCodec.matches(it) }
            _address.value = address
            // Addresses scanned from a QR code: Reticulum may have lost their keys with the process.
            keys.scannedKeys().forEach { (scanned, publicKey) ->
                runCatching { instance.callAttr("accept_exchange", hexBytes(scanned), publicKey) }
                    .onFailure { Log.w(TAG, "Scanned address not restored", it) }
            }
            _engine.value = Engine.RUNNING
            updateRadio()
        } catch (e: Throwable) {
            Log.e(TAG, "LXMF startup failed", e)
            // Reticulum may be half-initialised: it cannot be built again in this process.
            _engine.value = if (Python.isStarted()) Engine.ENDED else Engine.FAILED
        }
    }

    private fun updateRadio() {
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
        _roomOnline.value = _engine.value == Engine.RUNNING && (radio == Radio.ONLINE || debugTcp)
        publishStats()
    }

    private fun publishStats() {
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
    fun loadAntenna(context: Context) = worker.execute { readAntennaOnWorker(context.applicationContext) }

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

    fun bind(context: Context, contact: String, address: String): Boolean = store(context).bind(contact, address)

    /** This phone's address to send in the exchange, or null while the transport is down. */
    fun exchangeAddress(): MeshmoLxmfAddress? = ownAddress.takeIf { _engine.value == Engine.RUNNING }

    /**
     * Address received inside the Noise session of [contact]. While running, Reticulum checks
     * it again and remembers the identity, so the peer is reachable before any announce.
     * Then the address is linked to [contact] if the link rules allow it. [done] receives
     * whether the exchange itself was valid.
     */
    fun acceptExchange(context: Context, contact: String, address: MeshmoLxmfAddress, done: (Boolean) -> Unit) =
        worker.execute {
            val running = peer
            val checked = if (running == null) address.hex.takeIf { MeshmoLxmfAddressCodec.matches(address) }
            else runCatching {
                running.callAttr("accept_exchange", address.destinationHash, address.publicKey)?.toString()
            }.onFailure { Log.w(TAG, "LXMF address check failed", it) }.getOrNull()
            if (checked == null || checked != address.hex) {
                done(false)
                return@execute
            }
            val linked = runCatching { bind(context, contact, checked) }.getOrDefault(false)
            if (!linked) Log.w(TAG, "LXMF address not linked: rejected by the link rules")
            done(true)
        }

    private fun hexBytes(text: String): ByteArray =
        ByteArray(text.length / 2) { text.substring(it * 2, it * 2 + 2).toInt(16).toByte() }

    /** Stores the radio choice only; [linkAntenna] and [forgetAntenna] also apply it. */
    fun setRNodeDevice(context: Context, bluetoothAddress: String?, name: String? = null): Boolean =
        store(context).setRNodeDevice(bluetoothAddress, name)

    /** True while a private message can leave over LXMF: transport up, with a radio (or debug TCP). */
    private fun canSend(): Boolean = when (_engine.value) {
        Engine.RUNNING -> link != null || debugTcp
        // Only a configured transport starts; the worker sends once startup is over.
        Engine.STARTING -> true
        else -> false
    }

    /** The QR form of this phone's address, or null while the transport is down. */
    fun ownQr(): String? = exchangeAddress()?.let(MeshmoLxmfAddressCodec::qr)

    /**
     * Address read from a QR code. Returns the conversation to open: the contact already
     * linked to it, or its own LXMF-only conversation, linked now. Null when the address is
     * this phone's or could not be linked. Blocking: call off the main thread.
     */
    fun acceptScanned(context: Context, address: MeshmoLxmfAddress): String? {
        if (!MeshmoLxmfAddressCodec.matches(address) || address.hex == _address.value) return null
        val keys = store(context)
        val contact = keys.contact(address.hex) ?: (MeshmoLxmfLinkRules.LXMF_CONTACT_PREFIX + address.hex)
            .takeIf { keys.bind(it, address.hex) } ?: return null
        keys.saveScannedKey(address.hex, address.publicKey)
        // Reticulum learns the key behind the address, so a message can leave before any announce.
        worker.execute {
            runCatching { peer?.callAttr("accept_exchange", address.destinationHash, address.publicKey) }
                .onFailure { Log.w(TAG, "Scanned address not remembered", it) }
        }
        return contact
    }

    /**
     * Sends a private message over LXMF when [contact] is linked to an address. Returns true
     * when the conversation is LXMF-only and must not go through the BitChat router.
     */
    fun dispatch(context: Context, contact: String, text: String, messageId: String): Boolean {
        val lxmfOnly = MeshmoLxmfLinkRules.isLxmfOnlyContact(contact)
        // Without a radio nothing is queued: the message goes through BitChat alone.
        val destination = if (canSend()) runCatching { store(context).address(contact) }.getOrNull() else null
        if (destination == null) {
            if (lxmfOnly) onDelivery?.invoke(contact, messageId, false)
            return lxmfOnly
        }
        pending[messageId] = contact
        MeshmoRoutes.antennaQueued(messageId)
        worker.execute {
            val running = peer
            if (running == null) {
                Callback().delivery(messageId, false)
                return@execute
            }
            runCatching { running.callAttr("send", destination, text, messageId) }
                .onFailure {
                    Log.w(TAG, "LXMF send rejected: ${it.message}")
                    Callback().delivery(messageId, false)
                }
        }
        return lxmfOnly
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
     * Blocked authors of the public antenna room, read once from the store. Null while the
     * store cannot be read. Blocking: call off the main thread.
     */
    private fun blockedRoomAuthors(keys: MeshmoLxmfStore?): Set<String>? =
        roomBlocked ?: synchronized(this) {
            roomBlocked ?: keys?.let {
                runCatching { it.blockedRoomAuthors().keys.toSet() }
                    .onFailure { e -> Log.e(TAG, "Cannot read the room block list", e) }
                    .getOrNull()
            }?.also { roomBlocked = it }
        }

    /** Blocks the author behind [publicKey] in the public antenna room. Blocking. */
    fun blockRoomAuthor(context: Context, publicKey: String, nickname: String): Boolean {
        val keys = store(context)
        val known = blockedRoomAuthors(keys) ?: return false
        if (!keys.blockRoomAuthor(publicKey, nickname)) return false
        synchronized(this) { roomBlocked = (roomBlocked ?: known) + publicKey }
        return true
    }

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
    fun stop() = worker.execute { shutdownOnWorker() }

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
        ownAddress = null
        _stampReady.value = false
        pythonRadio = "none"
        reportedStats = RadioStats()
        radioInterface = false
        debugTcp = false
        updateRadio()
        refreshRestartNeeded()
    }

    /**
     * Panic wipe: stops the transport, then erases the identity, links, radio choice and
     * Reticulum/LXMF storage. Returns true only when all of it is gone.
     */
    suspend fun forgetAll(context: Context): Boolean = withContext(Dispatchers.IO) {
        val app = context.applicationContext
        synchronized(buffered) { buffered.clear() }
        MeshmoLxmfExchange.forget()
        MeshmoRoutes.forget()
        // The block list goes with the preferences below; start again from an empty one.
        roomBlocked = emptySet()
        MeshmoRoomChat.forget()
        withTimeoutOrNull(WIPE_TIMEOUT_MS) {
            val done = java.util.concurrent.CompletableFuture<Unit>()
            worker.execute { runCatching { shutdownOnWorker() }; done.complete(Unit) }
            while (!done.isDone) kotlinx.coroutines.delay(50)
        }
        val prefsCleared = runCatching { store(app).clear() }.getOrDefault(false)
        _antenna.value = null
        _restartNeeded.value = false
        val dir = storageDir(app)
        dir.deleteRecursively()
        File(app.filesDir, DEBUG_TCP_MARKER).delete()
        prefsCleared && !dir.exists()
    }

    /** Called from Python threads. Method names are part of the meshmo_lxmf.py contract. */
    @Keep
    class Callback {
        @Keep fun pending(id: String): Boolean = MeshmoLxmf.pending.containsKey(id)

        @Keep fun delivery(id: String, delivered: Boolean) {
            val contact = MeshmoLxmf.pending.remove(id) ?: return
            onDelivery?.invoke(contact, id, delivered)
        }

        @Keep fun received(source: String, id: String, text: String, time: Long) {
            // Only linked addresses reach a conversation; anything else is dropped.
            val contact = store?.contact(source) ?: return
            deliverIncoming(Incoming(contact, id, text, time))
        }

        /**
         * A message of the public antenna room, verified by meshmo_room.py. The address is
         * derived again here, and blocked authors stop here.
         */
        @Keep fun roomMessage(id: String, publicKey: String, address: String, nickname: String, text: String, time: Long) {
            if (!MeshmoRoomRules.isPublicKey(publicKey)) return
            if (MeshmoLxmfAddressCodec.hex(MeshmoLxmfAddressCodec.deliveryHash(hexBytes(publicKey))) != address) return
            // Without a readable block list nothing is shown.
            if (blockedRoomAuthors(store)?.contains(publicKey) != false) return
            onRoomMessage?.invoke(RoomMessage(id, publicKey, address, nickname, text, time))
        }

        @Keep fun status(stampReady: Boolean, radio: String) {
            _stampReady.value = stampReady
            pythonRadio = radio
            updateRadio()
        }

        /** Battery and long-window airtime percent; -1 for a value the radio has not reported. */
        @Keep fun radioStats(battery: Int, airtime: Double) {
            reportedStats = RadioStats(MeshmoAntennaRules.battery(battery), MeshmoAntennaRules.airtime(airtime))
            publishStats()
        }
    }
}
