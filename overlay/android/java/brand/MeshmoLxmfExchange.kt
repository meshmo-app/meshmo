package com.bitchat.android.brand

import android.content.Context
import android.util.Log
import com.bitchat.android.mesh.BluetoothMeshService
import com.bitchat.android.noise.AuthenticatedNoiseSession
import com.bitchat.android.service.MeshServiceHolder
import com.bitchat.android.services.ContactIdentityResolver
import kotlinx.coroutines.CoroutineScope
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.Job
import kotlinx.coroutines.SupervisorJob
import kotlinx.coroutines.delay
import kotlinx.coroutines.isActive
import kotlinx.coroutines.launch
import java.security.MessageDigest

/** An LXMF delivery address with the Reticulum public key behind it. */
class MeshmoLxmfAddress(destinationHash: ByteArray, publicKey: ByteArray) {
    private val hashBytes = destinationHash.copyOf()
    private val keyBytes = publicKey.copyOf()

    val destinationHash: ByteArray get() = hashBytes.copyOf()
    val publicKey: ByteArray get() = keyBytes.copyOf()
    /** The address as stored in links: 32 lowercase hex digits. */
    val hex: String get() = MeshmoLxmfAddressCodec.hex(hashBytes)

    override fun equals(other: Any?): Boolean =
        other is MeshmoLxmfAddress && hashBytes.contentEquals(other.hashBytes) && keyBytes.contentEquals(other.keyBytes)

    override fun hashCode(): Int = 31 * hashBytes.contentHashCode() + keyBytes.contentHashCode()
}

/** Wire format v1 and QR form of the address exchange (docs/LXMF-ADDRESS-EXCHANGE.md). */
object MeshmoLxmfAddressCodec {
    /** Noise payload type, unknown to BitChat clients, which drop it. */
    const val TYPE: Byte = 0xFA.toByte()
    const val VERSION: Byte = 0x01
    const val HASH_SIZE = 16
    const val KEY_SIZE = 64
    const val SIZE = 2 + HASH_SIZE + KEY_SIZE
    private const val NAME_HASH_SIZE = 10
    private const val QR_PREFIX = "meshmo://lxmf?"
    private val qrHash = Regex("[0-9a-fA-F]{${HASH_SIZE * 2}}")
    private val qrKey = Regex("[0-9a-fA-F]{${KEY_SIZE * 2}}")
    private val deliveryNameHash = sha256("lxmf.delivery".toByteArray()).copyOf(NAME_HASH_SIZE)

    fun encode(address: MeshmoLxmfAddress): ByteArray =
        byteArrayOf(TYPE, VERSION) + address.destinationHash + address.publicKey

    /** Format checks only; see [matches] for the binding between hash and key. */
    fun decode(plaintext: ByteArray): MeshmoLxmfAddress? {
        if (plaintext.size != SIZE || plaintext[0] != TYPE || plaintext[1] != VERSION) return null
        return MeshmoLxmfAddress(plaintext.copyOfRange(2, 2 + HASH_SIZE), plaintext.copyOfRange(2 + HASH_SIZE, SIZE))
    }

    /** Reticulum's lxmf.delivery destination hash for a 64-byte public key. */
    fun deliveryHash(publicKey: ByteArray): ByteArray {
        val identityHash = sha256(publicKey).copyOf(HASH_SIZE)
        return sha256(deliveryNameHash + identityHash).copyOf(HASH_SIZE)
    }

    fun matches(address: MeshmoLxmfAddress): Boolean =
        address.publicKey.size == KEY_SIZE && deliveryHash(address.publicKey).contentEquals(address.destinationHash)

    fun qr(address: MeshmoLxmfAddress): String = QR_PREFIX + "d=" + address.hex + "&k=" + hex(address.publicKey)

    /** Parses meshmo://lxmf?d=<32 hex>&k=<128 hex>; null unless well formed and consistent. */
    fun parseQr(text: String): MeshmoLxmfAddress? {
        if (!text.startsWith(QR_PREFIX)) return null
        val fields = text.removePrefix(QR_PREFIX).split('&').map { it.split('=', limit = 2) }
        if (fields.size != 2 || fields.any { it.size != 2 }) return null
        val values = fields.associate { it[0] to it[1] }
        if (values.keys != setOf("d", "k")) return null
        val d = values.getValue("d")
        val k = values.getValue("k")
        if (!qrHash.matches(d) || !qrKey.matches(k)) return null
        return MeshmoLxmfAddress(unhex(d), unhex(k)).takeIf(::matches)
    }

    fun hex(bytes: ByteArray): String = bytes.joinToString("") { "%02x".format(it.toInt() and 0xff) }

    private fun unhex(text: String): ByteArray =
        ByteArray(text.length / 2) { text.substring(it * 2, it * 2 + 2).toInt(16).toByte() }

    private fun sha256(data: ByteArray): ByteArray = MessageDigest.getInstance("SHA-256").digest(data)
}

/**
 * Sends our address at most once per Noise generation and per peer. A received exchange
 * is answered through the same rule, so a peer that already has our address for this
 * generation gets nothing more.
 */
class MeshmoLxmfExchanger(private val capacity: Int = 512) {
    /** The Noise transport, narrowed for tests. */
    interface Link {
        fun session(peerID: String): AuthenticatedNoiseSession?
        fun send(plaintext: ByteArray, peerID: String, session: AuthenticatedNoiseSession): Boolean
    }

    private val sent = LinkedHashSet<String>()

    @Synchronized
    private fun claim(peerID: String, session: AuthenticatedNoiseSession): Boolean {
        val key = peerID + ":" + MeshmoLxmfAddressCodec.hex(session.sessionToken)
        if (!sent.add(key)) return false
        if (sent.size > capacity) sent.remove(sent.first())
        return true
    }

    /** Returns true when the address left for [peerID] now. */
    fun offer(link: Link, peerID: String, own: MeshmoLxmfAddress?): Boolean {
        if (own == null) return false
        val session = link.session(peerID) ?: return false
        if (!claim(peerID, session)) return false
        return link.send(MeshmoLxmfAddressCodec.encode(own), peerID, session)
    }

    @Synchronized
    fun clear() = sent.clear()
}

/** Address exchange inside BitChat Noise sessions. Never sent or accepted over Nostr. */
object MeshmoLxmfExchange {
    private const val TAG = "MeshmoLxmfExchange"
    private const val POLL_MS = 2_000L

    private val exchanger = MeshmoLxmfExchanger()
    private val scope = CoroutineScope(SupervisorJob() + Dispatchers.Default)
    private var poller: Job? = null

    private class BleLink(private val mesh: BluetoothMeshService) : MeshmoLxmfExchanger.Link {
        override fun session(peerID: String) = mesh.authenticatedNoiseSession(peerID)
        override fun send(plaintext: ByteArray, peerID: String, session: AuthenticatedNoiseSession) =
            mesh.sendNoisePlaintextForSession(plaintext, peerID, session)
    }

    /** Called by MessageHandler on decrypted Noise plaintext, before NoisePayload decoding. */
    fun isExchange(plaintext: ByteArray): Boolean =
        plaintext.isNotEmpty() && plaintext[0] == MeshmoLxmfAddressCodec.TYPE

    /** Offers our address to each peer with an established BLE Noise session, once per generation. */
    @Synchronized
    fun start() {
        if (poller?.isActive == true) return
        poller = scope.launch {
            while (isActive) {
                runCatching { offerToAll() }.onFailure { Log.w(TAG, "Address offer failed", it) }
                delay(POLL_MS)
            }
        }
    }

    private fun offerToAll() {
        val own = MeshmoLxmf.exchangeAddress() ?: return
        val mesh = MeshServiceHolder.meshService ?: return
        val link = BleLink(mesh)
        mesh.getPeerNicknames().keys.forEach { exchanger.offer(link, it, own) }
    }

    /**
     * A peer's address, authenticated by the Noise session that decrypted it: links it to
     * that peer's contact conversation, then answers once for our current generation.
     */
    fun received(context: Context, peerID: String, plaintext: ByteArray, session: AuthenticatedNoiseSession) {
        val address = MeshmoLxmfAddressCodec.decode(plaintext)
        if (address == null || !MeshmoLxmfAddressCodec.matches(address)) {
            Log.w(TAG, "Dropping malformed LXMF address from ${peerID.take(8)}")
            return
        }
        val contact = ContactIdentityResolver.contactConversationIdForNoiseKey(session.remoteStaticKey)
        MeshmoLxmf.acceptExchange(context, contact, address) { valid ->
            if (!valid) return@acceptExchange
            val mesh = MeshServiceHolder.meshService ?: return@acceptExchange
            exchanger.offer(BleLink(mesh), peerID, MeshmoLxmf.exchangeAddress())
        }
    }

    /** Panic wipe: forget which sessions carried the address. */
    fun forget() = exchanger.clear()
}
