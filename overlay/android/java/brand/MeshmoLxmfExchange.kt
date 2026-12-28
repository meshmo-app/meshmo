package com.bitchat.android.brand

import android.content.Context
import android.util.Log
import com.bitchat.android.mesh.BluetoothMeshService
import com.bitchat.android.noise.AuthenticatedNoiseSession
import com.bitchat.android.favorites.FavoritesPersistenceService
import com.bitchat.android.service.MeshServiceHolder
import com.bitchat.android.services.AppStateStore
import com.bitchat.android.services.ContactDirectory
import com.bitchat.android.services.ContactIdentityResolver
import kotlinx.coroutines.CoroutineScope
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.Job
import kotlinx.coroutines.SupervisorJob
import kotlinx.coroutines.delay
import kotlinx.coroutines.isActive
import kotlinx.coroutines.launch
import org.bouncycastle.crypto.params.Ed25519PrivateKeyParameters
import org.bouncycastle.crypto.params.Ed25519PublicKeyParameters
import org.bouncycastle.crypto.params.X25519PrivateKeyParameters
import org.bouncycastle.crypto.signers.Ed25519Signer
import java.security.MessageDigest
import java.security.SecureRandom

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

/**
 * Wire format v2 and QR form of the address exchange (docs/LXMF-ADDRESS-EXCHANGE.md).
 * Version 1 (82 bytes, unsigned) is never sent and is ignored on receipt.
 */
object MeshmoLxmfAddressCodec {
    /** Noise payload type, unknown to BitChat clients, which drop it. */
    const val TYPE: Byte = 0xFA.toByte()
    const val VERSION: Byte = 0x02
    const val HASH_SIZE = 16
    const val KEY_SIZE = 64
    const val SIGNATURE_SIZE = 64
    const val NOISE_KEY_SIZE = 32
    const val SIZE = 2 + HASH_SIZE + KEY_SIZE + SIGNATURE_SIZE
    private const val NAME_HASH_SIZE = 10
    private const val QR_PREFIX = "meshmo://lxmf?"
    private val context = "meshmo-lxmf-bind-v2".toByteArray(Charsets.US_ASCII)
    private val qrHash = Regex("[0-9a-fA-F]{${HASH_SIZE * 2}}")
    private val qrKey = Regex("[0-9a-fA-F]{${KEY_SIZE * 2}}")
    private val deliveryNameHash = sha256("lxmf.delivery".toByteArray()).copyOf(NAME_HASH_SIZE)

    /** A received exchange: the address it claims and the signature that must prove it ([verify]). */
    class Exchange(val address: MeshmoLxmfAddress, signature: ByteArray) {
        private val signatureBytes = signature.copyOf()
        val signature: ByteArray get() = signatureBytes.copyOf()
    }

    /** Format checks only: exact length, type and version. See [verify]. */
    fun decode(plaintext: ByteArray): Exchange? {
        if (plaintext.size != SIZE || plaintext[0] != TYPE || plaintext[1] != VERSION) return null
        val keyEnd = 2 + HASH_SIZE + KEY_SIZE
        return Exchange(
            MeshmoLxmfAddress(plaintext.copyOfRange(2, 2 + HASH_SIZE), plaintext.copyOfRange(2 + HASH_SIZE, keyEnd)),
            plaintext.copyOfRange(keyEnd, SIZE)
        )
    }

    /** The signed bytes: context, sender then recipient Noise static keys, delivery hash. */
    fun signedData(senderNoiseKey: ByteArray, recipientNoiseKey: ByteArray, destinationHash: ByteArray): ByteArray {
        require(senderNoiseKey.size == NOISE_KEY_SIZE && recipientNoiseKey.size == NOISE_KEY_SIZE) { "Noise keys are 32 bytes" }
        require(destinationHash.size == HASH_SIZE) { "The delivery hash is 16 bytes" }
        return context + senderNoiseKey + recipientNoiseKey + destinationHash
    }

    /**
     * True when the hash belongs to the key and the key's Ed25519 half signed the binding
     * to [senderNoiseKey] (the static key of the session that decrypted the exchange) and
     * [recipientNoiseKey] (ours).
     */
    fun verify(exchange: Exchange, senderNoiseKey: ByteArray, recipientNoiseKey: ByteArray): Boolean {
        if (senderNoiseKey.size != NOISE_KEY_SIZE || recipientNoiseKey.size != NOISE_KEY_SIZE) return false
        val address = exchange.address
        if (!matches(address)) return false
        val signed = signedData(senderNoiseKey, recipientNoiseKey, address.destinationHash)
        return runCatching {
            val verifier = Ed25519Signer()
            verifier.init(false, Ed25519PublicKeyParameters(address.publicKey, KEY_SIZE / 2))
            verifier.update(signed, 0, signed.size)
            verifier.verifySignature(exchange.signature)
        }.getOrDefault(false)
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

    /** Bytes of [text], an even number of hex digits; throws on anything else. */
    internal fun unhex(text: String): ByteArray =
        ByteArray(text.length / 2) { text.substring(it * 2, it * 2 + 2).toInt(16).toByte() }

    private fun sha256(data: ByteArray): ByteArray = MessageDigest.getInstance("SHA-256").digest(data)
}

/**
 * This phone's Reticulum identity: 64 private bytes, the X25519 key then the Ed25519 seed, as
 * RNS.Identity.from_bytes reads them. Address and signature are the ones Reticulum computes.
 */
internal class MeshmoLxmfIdentity(privateKey: ByteArray) {
    companion object {
        private const val HALF = MeshmoLxmfAddressCodec.KEY_SIZE / 2

        fun newKey(): ByteArray = ByteArray(MeshmoLxmfAddressCodec.KEY_SIZE).also(SecureRandom()::nextBytes)
    }

    private val keyBytes = privateKey.copyOf()
    val privateKey: ByteArray get() = keyBytes.copyOf()
    private val signing: Ed25519PrivateKeyParameters
    val address: MeshmoLxmfAddress

    init {
        require(keyBytes.size == MeshmoLxmfAddressCodec.KEY_SIZE) { "An identity is ${MeshmoLxmfAddressCodec.KEY_SIZE} bytes" }
        signing = Ed25519PrivateKeyParameters(keyBytes, HALF)
        val publicKey = X25519PrivateKeyParameters(keyBytes, 0).generatePublicKey().encoded + signing.generatePublicKey().encoded
        address = MeshmoLxmfAddress(MeshmoLxmfAddressCodec.deliveryHash(publicKey), publicKey)
    }

    /** The exchange v2 for the Noise session between [ownNoiseKey] and [remoteNoiseKey]. */
    fun exchangePayload(ownNoiseKey: ByteArray, remoteNoiseKey: ByteArray): ByteArray {
        val hash = address.destinationHash
        val signed = MeshmoLxmfAddressCodec.signedData(ownNoiseKey, remoteNoiseKey, hash)
        val signer = Ed25519Signer()
        signer.init(true, signing)
        signer.update(signed, 0, signed.size)
        return byteArrayOf(MeshmoLxmfAddressCodec.TYPE, MeshmoLxmfAddressCodec.VERSION) + hash + address.publicKey +
            signer.generateSignature()
    }
}

/**
 * Sends our address for each Noise generation and peer, and handles at most one received
 * exchange per peer and generation.
 *
 * Nothing acknowledges an exchange, and one can be lost (a session opens on our side before the
 * peer can decrypt). It is therefore sent [MAX_SENDS] times, spaced by [RETRY_MS], and one time
 * less once the peer's own exchange has come through. The receiver ignores the copies.
 */
class MeshmoLxmfExchanger(
    private val capacity: Int = 512,
    private val nowMs: () -> Long = { System.nanoTime() / 1_000_000 },
) {
    companion object {
        const val MAX_SENDS = 3
        /** Wait after the first send, then after the second. */
        val RETRY_MS = listOf(15_000L, 60_000L)
    }

    private class Sends(val count: Int, val lastMs: Long)

    /** The Noise transport, narrowed for tests. */
    interface Link {
        fun session(peerID: String): AuthenticatedNoiseSession?
        fun send(plaintext: ByteArray, peerID: String, session: AuthenticatedNoiseSession): Boolean
    }

    /** Builds our signed exchange for the session with [remoteStaticKey]; null when it cannot. */
    fun interface Signer {
        fun payload(remoteStaticKey: ByteArray): ByteArray?
    }

    private val sent = LinkedHashMap<String, Sends>()
    private val received = LinkedHashSet<String>()

    private fun key(peerID: String, session: AuthenticatedNoiseSession) =
        peerID + ":" + MeshmoLxmfAddressCodec.hex(session.sessionToken)

    @Synchronized
    private fun claim(set: LinkedHashSet<String>, key: String): Boolean {
        if (!set.add(key)) return false
        if (set.size > capacity) set.remove(set.first())
        return true
    }

    private fun isDue(key: String): Boolean {
        val sends = sent[key] ?: return true
        val limit = if (key in received) MAX_SENDS - 1 else MAX_SENDS
        return sends.count < limit && nowMs() - sends.lastMs >= RETRY_MS[sends.count - 1]
    }

    @Synchronized
    private fun claimSend(key: String): Boolean {
        if (!isDue(key)) return false
        sent[key] = Sends((sent[key]?.count ?: 0) + 1, nowMs())
        if (sent.size > capacity) sent.remove(sent.keys.first())
        return true
    }

    /** Returns true when the address left for [peerID] now. */
    fun offer(link: Link, peerID: String, signer: Signer?): Boolean {
        if (signer == null) return false
        val session = link.session(peerID) ?: return false
        val key = key(peerID, session)
        // Nothing is signed while nothing is due.
        if (synchronized(this) { !isDue(key) }) return false
        val payload = signer.payload(session.remoteStaticKey)?.takeIf { it.size == MeshmoLxmfAddressCodec.SIZE } ?: return false
        if (!claimSend(key)) return false
        return link.send(payload, peerID, session)
    }

    /** True for the first exchange from [peerID] in this Noise generation; later ones are ignored. */
    fun admit(peerID: String, session: AuthenticatedNoiseSession): Boolean = claim(received, key(peerID, session))

    @Synchronized
    fun clear() {
        sent.clear()
        received.clear()
    }
}

/**
 * Which addresses received by exchange are written to storage: those of a favorite or of a
 * contact with whom a private conversation exists. The others stay in memory, so the phone
 * does not keep a list of everyone it met.
 */
object MeshmoLxmfRetention {
    /** The contacts whose address is stored. */
    fun kept(): Set<String> = favorites() + conversations()

    private fun favorites(): Set<String> = runCatching {
        FavoritesPersistenceService.shared.getOurFavorites()
            .map { ContactIdentityResolver.contactConversationIdForNoiseKey(it.peerNoisePublicKey) }.toSet()
    }.getOrDefault(emptySet())

    private fun conversations(): Set<String> =
        AppStateStore.privateMessages.value.filterValues { it.isNotEmpty() }.keys.flatMap { id ->
            listOfNotNull(id, runCatching { ContactDirectory.canonicalConversationId(id) }.getOrNull())
        }.toSet()
}

/** Address exchange inside BitChat Noise sessions. Never sent or accepted over Nostr. */
object MeshmoLxmfExchange {
    private const val TAG = "MeshmoLxmfExchange"
    private const val POLL_MS = 2_000L
    /** Received addresses are checked for storage once in this many polls. */
    private const val PERSIST_EVERY = 5

    private val exchanger = MeshmoLxmfExchanger()
    private val scope = CoroutineScope(SupervisorJob() + Dispatchers.Default)
    private var poller: Job? = null

    private class BleLink(private val mesh: BluetoothMeshService) : MeshmoLxmfExchanger.Link {
        override fun session(peerID: String) = mesh.authenticatedNoiseSession(peerID)
        override fun send(plaintext: ByteArray, peerID: String, session: AuthenticatedNoiseSession) =
            mesh.sendNoisePlaintextForSession(plaintext, peerID, session)
    }

    /** Our exchange for one session, bound to our and the peer's Noise static keys. */
    private fun signer(mesh: BluetoothMeshService) = MeshmoLxmfExchanger.Signer { remote ->
        mesh.getStaticNoisePublicKey()?.let { own -> MeshmoLxmf.exchangePayload(own, remote) }
    }

    /** Called by MessageHandler on decrypted Noise plaintext, before NoisePayload decoding. */
    fun isExchange(plaintext: ByteArray): Boolean =
        plaintext.isNotEmpty() && plaintext[0] == MeshmoLxmfAddressCodec.TYPE

    /**
     * Offers our address to each peer with an established BLE Noise session, and stores the
     * received addresses once their contact is a favorite or has a conversation.
     */
    @Synchronized
    fun start() {
        if (poller?.isActive == true) return
        poller = scope.launch {
            var polls = 0
            while (isActive) {
                runCatching { offerToAll() }.onFailure { Log.w(TAG, "Address offer failed", it) }
                if (++polls % PERSIST_EVERY == 0) MeshmoLxmf.persistKeptLinks()
                delay(POLL_MS)
            }
        }
    }

    private fun offerToAll() {
        if (MeshmoLxmf.exchangeAddress() == null) return
        val mesh = MeshServiceHolder.meshService ?: return
        val link = BleLink(mesh)
        val signer = signer(mesh)
        mesh.getPeerNicknames().keys.forEach { exchanger.offer(link, it, signer) }
    }

    /**
     * A peer's exchange, decrypted by [session]. Checked against that session's remote static
     * key and ours, then linked to that peer's contact conversation; answered with ours if it
     * has not left yet.
     */
    fun received(context: Context, peerID: String, plaintext: ByteArray, session: AuthenticatedNoiseSession) {
        // Version 1 and anything malformed: ignored.
        val exchange = MeshmoLxmfAddressCodec.decode(plaintext) ?: return
        // At most one exchange per peer and generation; the next ones write nothing.
        if (!exchanger.admit(peerID, session)) return
        val own = MeshServiceHolder.meshService?.getStaticNoisePublicKey() ?: return
        val sender = session.remoteStaticKey
        if (!MeshmoLxmfAddressCodec.verify(exchange, sender, own)) {
            Log.w(TAG, "Dropping unproven LXMF address from ${peerID.take(8)}")
            return
        }
        val contact = ContactIdentityResolver.contactConversationIdForNoiseKey(sender)
        val keep = contact in MeshmoLxmfRetention.kept()
        MeshmoLxmf.acceptExchange(context, contact, plaintext, sender, own, keep) { valid ->
            if (!valid) return@acceptExchange
            val mesh = MeshServiceHolder.meshService ?: return@acceptExchange
            exchanger.offer(BleLink(mesh), peerID, signer(mesh))
        }
    }

    /** Panic wipe: forget which sessions carried the address. */
    fun forget() = exchanger.clear()
}
