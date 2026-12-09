package com.bitchat.android.brand

import android.content.Context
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
 * the app process restarts.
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

    /** Python must start and build Reticulum on one thread: it installs signal handlers. */
    private val worker = Executors.newSingleThreadExecutor { Thread(it, "MeshmoLxmf") }
    private val scope = CoroutineScope(SupervisorJob() + Dispatchers.Default)
    private var peer: PyObject? = null
    private var link: MeshmoRNodeLink? = null
    private var linkWatcher: Job? = null
    @Volatile private var pythonRadio = "none"
    @Volatile private var store: MeshmoLxmfStore? = null
    /** This phone's address and Reticulum public key while running, for the address exchange. */
    @Volatile private var ownAddress: MeshmoLxmfAddress? = null
    private val pending = ConcurrentHashMap<String, String>()
    private val buffered = ArrayDeque<Incoming>()

    private val _engine = MutableStateFlow(Engine.STOPPED)
    private val _address = MutableStateFlow<String?>(null)
    private val _stampReady = MutableStateFlow(false)
    private val _radio = MutableStateFlow(Radio.NONE)
    val engine: StateFlow<Engine> = _engine
    /** This phone's LXMF address (32 hex digits) while running. */
    val address: StateFlow<String?> = _address
    /** False while the first announce stamp is computed (minutes on a phone). */
    val stampReady: StateFlow<Boolean> = _stampReady
    val radio: StateFlow<Radio> = _radio

    /** (contact, message id, delivered). */
    @Volatile var onDelivery: ((String, String, Boolean) -> Unit)? = null
    /** Returns false when the message could not be taken; it is then kept for later. */
    @Volatile private var receiver: ((Incoming) -> Boolean)? = null

    data class Options(val debugTcpPort: Int? = null, val rnodeDevice: String? = null) {
        val enabled get() = debugTcpPort != null || rnodeDevice != null
    }

    private fun store(context: Context): MeshmoLxmfStore =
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
            link = radioLink
            linkWatcher = radioLink?.let { l -> scope.launch { l.state.collect { updateRadio() } } }
            val address = requireNotNull(instance.get("address")).toString()
            val publicKey = instance.callAttr("public_key").toJava(ByteArray::class.java)
            ownAddress = MeshmoLxmfAddress(hexBytes(address), publicKey)
                .takeIf { it.hex == address && MeshmoLxmfAddressCodec.matches(it) }
            _address.value = address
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
        _radio.value = when {
            link == null -> Radio.NONE
            pythonRadio == "online" -> Radio.ONLINE
            state == MeshmoRNodeLink.State.NO_PERMISSION || state == MeshmoRNodeLink.State.BLUETOOTH_OFF -> Radio.UNAVAILABLE
            state == MeshmoRNodeLink.State.READY -> Radio.CONFIGURING
            else -> Radio.CONNECTING
        }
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

    fun setRNodeDevice(context: Context, bluetoothAddress: String?): Boolean =
        store(context).setRNodeDevice(bluetoothAddress)

    /**
     * Sends a private message over LXMF when [contact] is linked to an address. Returns true
     * when the conversation is LXMF-only and must not go through the BitChat router.
     */
    fun dispatch(context: Context, contact: String, text: String, messageId: String): Boolean {
        val lxmfOnly = MeshmoLxmfLinkRules.isLxmfOnlyContact(contact)
        val destination = runCatching { store(context).address(contact) }.getOrNull()
        if (destination == null) {
            if (lxmfOnly) onDelivery?.invoke(contact, messageId, false)
            return lxmfOnly
        }
        pending[messageId] = contact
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
        _radio.value = Radio.NONE
    }

    /**
     * Panic wipe: stops the transport, then erases the identity, links, radio choice and
     * Reticulum/LXMF storage. Returns true only when all of it is gone.
     */
    suspend fun forgetAll(context: Context): Boolean = withContext(Dispatchers.IO) {
        val app = context.applicationContext
        synchronized(buffered) { buffered.clear() }
        MeshmoLxmfExchange.forget()
        withTimeoutOrNull(WIPE_TIMEOUT_MS) {
            val done = java.util.concurrent.CompletableFuture<Unit>()
            worker.execute { runCatching { shutdownOnWorker() }; done.complete(Unit) }
            while (!done.isDone) kotlinx.coroutines.delay(50)
        }
        val prefsCleared = runCatching { store(app).clear() }.getOrDefault(false)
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

        @Keep fun status(stampReady: Boolean, radio: String) {
            _stampReady.value = stampReady
            pythonRadio = radio
            updateRadio()
        }
    }
}
