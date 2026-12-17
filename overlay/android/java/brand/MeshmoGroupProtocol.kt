package com.bitchat.android.brand

import org.bouncycastle.crypto.modes.ChaCha20Poly1305
import org.bouncycastle.crypto.params.AEADParameters
import org.bouncycastle.crypto.params.Ed25519PublicKeyParameters
import org.bouncycastle.crypto.params.KeyParameter
import org.bouncycastle.crypto.signers.Ed25519Signer
import java.io.ByteArrayOutputStream
import java.nio.ByteBuffer
import java.nio.charset.CharacterCodingException
import java.nio.charset.CodingErrorAction
import java.security.MessageDigest
import java.security.SecureRandom
import java.text.BreakIterator

/*
 * Private groups, wire formats and crypto: a Kotlin port of bitchat iOS v1.8.0
 * bitchat/Services/Groups/GroupProtocol.swift. Every layout, signed input and limit below is
 * that file's; nothing is added. To be removed when bitchat Android ships its own groups.
 */

/** A member of a private group as pinned in the creator-signed roster. */
class MeshmoGroupMember(
    /** SHA-256 fingerprint (64 lowercase hex digits) of the member's Noise static key. */
    val fingerprint: String,
    signingKey: ByteArray,
    /** Nickname at invite time; shown when the peer is offline. */
    val nickname: String
) {
    private val keyBytes = signingKey.copyOf()

    /** The member's Ed25519 signing public key (32 bytes, from their announce). */
    val signingKey: ByteArray get() = keyBytes.copyOf()

    fun hasSigningKey(key: ByteArray): Boolean = keyBytes.contentEquals(key)

    override fun equals(other: Any?): Boolean =
        other is MeshmoGroupMember && fingerprint == other.fingerprint &&
            keyBytes.contentEquals(other.keyBytes) && nickname == other.nickname

    override fun hashCode(): Int = 31 * (31 * fingerprint.hashCode() + keyBytes.contentHashCode()) + nickname.hashCode()
}

/** Creator-managed encrypted group. Metadata only: the symmetric key lives in [MeshmoGroupStore]. */
class MeshmoGroup(
    groupID: ByteArray,
    val name: String,
    /** Unsigned 32-bit on the wire. Bumps on every key rotation. */
    val epoch: Long,
    val members: List<MeshmoGroupMember>,
    /** Fingerprint of the creator, the only identity allowed to sign group state. */
    val creatorFingerprint: String
) {
    companion object {
        const val MAX_MEMBERS = 16
        const val GROUP_ID_LENGTH = 16
        const val KEY_LENGTH = 32
        const val MAX_EPOCH = 0xFFFF_FFFFL

        /** Prefix of the virtual conversation a group's chat is keyed under. */
        const val CONVERSATION_PREFIX = "group_"
        private val conversationID = Regex("group_[0-9a-f]{32}")

        fun isConversationID(value: String): Boolean = conversationID.matches(value)

        /** The 16-byte group id behind a "group_" conversation id, if this is one. */
        fun groupIDOf(conversation: String): ByteArray? =
            conversation.takeIf(::isConversationID)?.let { MeshmoGroupBytes.unhex(it.removePrefix(CONVERSATION_PREFIX)) }
    }

    private val idBytes = groupID.copyOf()

    /** 16 random bytes; travels in cleartext on group message packets. */
    val groupID: ByteArray get() = idBytes.copyOf()
    val groupIDHex: String get() = MeshmoGroupBytes.hex(idBytes)

    /** Conversation id of this group: "group_" and 32 hex digits. */
    val conversationID: String get() = CONVERSATION_PREFIX + groupIDHex

    val creator: MeshmoGroupMember? get() = members.firstOrNull { it.fingerprint == creatorFingerprint }

    fun hasGroupID(id: ByteArray): Boolean = idBytes.contentEquals(id)

    fun isMember(fingerprint: String): Boolean = members.any { it.fingerprint == fingerprint }

    fun member(signingKey: ByteArray): MeshmoGroupMember? = members.firstOrNull { it.hasSigningKey(signingKey) }

    /**
     * Whether [other] names the same creator, fingerprint AND signing key. A group keeps the
     * creator it was created with: state for a known group naming anyone else is a takeover
     * attempt, however validly it is self-signed.
     */
    fun hasSameCreator(other: MeshmoGroup): Boolean {
        val mine = creator ?: return false
        val theirs = other.creator ?: return false
        return mine.fingerprint == theirs.fingerprint && mine.hasSigningKey(theirs.signingKey)
    }

    fun with(epoch: Long = this.epoch, members: List<MeshmoGroupMember> = this.members): MeshmoGroup =
        MeshmoGroup(idBytes, name, epoch, members, creatorFingerprint)

    override fun equals(other: Any?): Boolean =
        other is MeshmoGroup && idBytes.contentEquals(other.idBytes) && name == other.name &&
            epoch == other.epoch && members == other.members && creatorFingerprint == other.creatorFingerprint

    override fun hashCode(): Int = idBytes.contentHashCode()
}

internal object MeshmoGroupBytes {
    private val hexDigits = Regex("([0-9a-fA-F]{2})*")
    private val random = SecureRandom()

    fun hex(bytes: ByteArray): String = bytes.joinToString("") { "%02x".format(it.toInt() and 0xff) }

    fun unhex(text: String): ByteArray? =
        if (!hexDigits.matches(text)) null
        else ByteArray(text.length / 2) { text.substring(it * 2, it * 2 + 2).toInt(16).toByte() }

    fun sha256(data: ByteArray): ByteArray = MessageDigest.getInstance("SHA-256").digest(data)

    fun random(count: Int): ByteArray = ByteArray(count).also(random::nextBytes)

    /** Strict UTF-8, like Swift's String(data:encoding:): null on any malformed sequence. */
    fun utf8(bytes: ByteArray): String? = try {
        Charsets.UTF_8.newDecoder()
            .onMalformedInput(CodingErrorAction.REPORT)
            .onUnmappableCharacter(CodingErrorAction.REPORT)
            .decode(ByteBuffer.wrap(bytes))
            .toString()
    } catch (_: CharacterCodingException) {
        null
    }
}

/** (type, 16-bit big-endian length, value) triples. */
internal object MeshmoGroupTLV {
    class ValueTooLong : Exception("TLV value exceeds the 16-bit length field")

    /** Throws instead of truncating: a truncated value would be dropped by the receiver. */
    fun put(out: ByteArrayOutputStream, type: Int, value: ByteArray) {
        if (value.size > 0xFFFF) throw ValueTooLong()
        out.write(type)
        out.write((value.size ushr 8) and 0xFF)
        out.write(value.size and 0xFF)
        out.write(value)
    }

    /** The (type, value) pairs of [data]; null on malformed framing. */
    fun parse(data: ByteArray): List<Pair<Int, ByteArray>>? {
        val fields = ArrayList<Pair<Int, ByteArray>>()
        var offset = 0
        while (offset < data.size) {
            if (data.size - offset < 3) return null
            val type = data[offset].toInt() and 0xFF
            val length = ((data[offset + 1].toInt() and 0xFF) shl 8) or (data[offset + 2].toInt() and 0xFF)
            val start = offset + 3
            if (data.size - start < length) return null
            fields.add(type to data.copyOfRange(start, start + length))
            offset = start + length
        }
        return fields
    }

    fun epochBytes(epoch: Long): ByteArray = ByteArray(4) { (epoch ushr (8 * (3 - it))).toByte() }

    fun epoch(data: ByteArray): Long? =
        if (data.size != 4) null else data.fold(0L) { value, byte -> (value shl 8) or (byte.toLong() and 0xFF) }

    /** Unsigned 64-bit on the wire, carried here as the same bits in a Long. */
    fun timestampBytes(timestampMs: Long): ByteArray = ByteArray(8) { (timestampMs ushr (8 * (7 - it))).toByte() }

    fun timestamp(data: ByteArray): Long? =
        if (data.size != 8) null else data.fold(0L) { value, byte -> (value shl 8) or (byte.toLong() and 0xFF) }
}

/** Roster wire form; the creator signature covers the SHA-256 of these exact bytes. */
object MeshmoGroupRoster {
    private const val FINGERPRINT_LENGTH = 32
    private const val SIGNING_KEY_LENGTH = 32
    private const val MAX_NICKNAME_BYTES = 64

    /**
     * Count byte, then per member the raw 32-byte fingerprint, the 32-byte signing key and the
     * length-prefixed UTF-8 nickname. Null over the member cap or on a malformed member.
     */
    fun encode(members: List<MeshmoGroupMember>): ByteArray? {
        if (members.size > MeshmoGroup.MAX_MEMBERS) return null
        val out = ByteArrayOutputStream()
        out.write(members.size)
        for (member in members) {
            val fingerprint = MeshmoGroupBytes.unhex(member.fingerprint) ?: return null
            val signingKey = member.signingKey
            if (fingerprint.size != FINGERPRINT_LENGTH || signingKey.size != SIGNING_KEY_LENGTH) return null
            val nickname = truncatedNickname(member.nickname)
            out.write(fingerprint)
            out.write(signingKey)
            out.write(nickname.size)
            out.write(nickname)
        }
        return out.toByteArray()
    }

    fun decode(data: ByteArray): List<MeshmoGroupMember>? {
        if (data.isEmpty()) return null
        val count = data[0].toInt() and 0xFF
        if (count > MeshmoGroup.MAX_MEMBERS) return null
        val members = ArrayList<MeshmoGroupMember>(count)
        var offset = 1
        repeat(count) {
            if (data.size - offset < FINGERPRINT_LENGTH + SIGNING_KEY_LENGTH + 1) return null
            val fingerprint = MeshmoGroupBytes.hex(data.copyOfRange(offset, offset + FINGERPRINT_LENGTH))
            offset += FINGERPRINT_LENGTH
            val signingKey = data.copyOfRange(offset, offset + SIGNING_KEY_LENGTH)
            offset += SIGNING_KEY_LENGTH
            val nicknameLength = data[offset].toInt() and 0xFF
            offset += 1
            if (data.size - offset < nicknameLength) return null
            val nickname = MeshmoGroupBytes.utf8(data.copyOfRange(offset, offset + nicknameLength)) ?: return null
            offset += nicknameLength
            members.add(MeshmoGroupMember(fingerprint, signingKey, nickname))
        }
        if (offset != data.size) return null
        return members
    }

    /**
     * UTF-8 bytes of [nickname] cut to at most 64, dropping whole characters from the end so
     * the result is never split inside one.
     */
    private fun truncatedNickname(nickname: String): ByteArray {
        var candidate = nickname
        var bytes = candidate.toByteArray(Charsets.UTF_8)
        if (bytes.size <= MAX_NICKNAME_BYTES) return bytes
        val boundaries = BreakIterator.getCharacterInstance()
        boundaries.setText(nickname)
        var end = boundaries.last()
        while (bytes.size > MAX_NICKNAME_BYTES && end > 0) {
            end = boundaries.previous()
            candidate = nickname.substring(0, end)
            bytes = candidate.toByteArray(Charsets.UTF_8)
        }
        return bytes
    }
}

/**
 * Creator-signed group state. The same wire form serves invites (Noise payload 0x06) and key
 * updates (0x07). Receivers verify the creator signature against the creator's signing key
 * pinned in the roster, and require the Noise session peer to BE the creator.
 */
class MeshmoGroupState(
    groupID: ByteArray,
    val name: String,
    key: ByteArray,
    val epoch: Long,
    val members: List<MeshmoGroupMember>,
    val creatorFingerprint: String,
    signature: ByteArray
) {
    private val idBytes = groupID.copyOf()
    private val keyBytes = key.copyOf()
    private val signatureBytes = signature.copyOf()

    val groupID: ByteArray get() = idBytes.copyOf()

    /** Symmetric ChaCha20-Poly1305 group key (32 bytes) for [epoch]. */
    val key: ByteArray get() = keyBytes.copyOf()

    /** Ed25519 signature by the creator. */
    val signature: ByteArray get() = signatureBytes.copyOf()

    val asGroup: MeshmoGroup get() = MeshmoGroup(idBytes, name, epoch, members, creatorFingerprint)

    fun encode(): ByteArray? {
        val roster = MeshmoGroupRoster.encode(members) ?: return null
        val fingerprint = MeshmoGroupBytes.unhex(creatorFingerprint)?.takeIf { it.size == 32 } ?: return null
        val out = ByteArrayOutputStream()
        return try {
            MeshmoGroupTLV.put(out, GROUP_ID, idBytes)
            MeshmoGroupTLV.put(out, NAME, name.toByteArray(Charsets.UTF_8))
            MeshmoGroupTLV.put(out, KEY, keyBytes)
            MeshmoGroupTLV.put(out, EPOCH, MeshmoGroupTLV.epochBytes(epoch))
            MeshmoGroupTLV.put(out, ROSTER, roster)
            MeshmoGroupTLV.put(out, CREATOR_FINGERPRINT, fingerprint)
            MeshmoGroupTLV.put(out, SIGNATURE, signatureBytes)
            out.toByteArray()
        } catch (_: MeshmoGroupTLV.ValueTooLong) {
            null
        }
    }

    /** The creator must be in the roster, and the signature must be that member's. */
    fun verifyCreatorSignature(): Boolean {
        if (members.size > MeshmoGroup.MAX_MEMBERS) return false
        val creator = members.firstOrNull { it.fingerprint == creatorFingerprint } ?: return false
        val roster = MeshmoGroupRoster.encode(members) ?: return false
        return MeshmoGroupCrypto.verify(signatureBytes, signingContent(idBytes, epoch, keyBytes, roster, name), creator.signingKey)
    }

    companion object {
        private const val GROUP_ID = 0x01
        private const val NAME = 0x02
        private const val KEY = 0x03
        private const val EPOCH = 0x04
        private const val ROSTER = 0x05
        private const val CREATOR_FINGERPRINT = 0x06
        private const val SIGNATURE = 0x07

        /** Noise payload types that carry a group state. */
        const val NOISE_INVITE: Byte = 0x06
        const val NOISE_KEY_UPDATE: Byte = 0x07

        private val signingDomain = "bitchat-group-v1".toByteArray(Charsets.UTF_8)

        /**
         * The bytes the creator signs: domain, group id, epoch, then the SHA-256 of the key, of
         * the roster and of the name.
         */
        fun signingContent(groupID: ByteArray, epoch: Long, key: ByteArray, rosterBlob: ByteArray, name: String): ByteArray =
            signingDomain + groupID + MeshmoGroupTLV.epochBytes(epoch) + MeshmoGroupBytes.sha256(key) +
                MeshmoGroupBytes.sha256(rosterBlob) + MeshmoGroupBytes.sha256(name.toByteArray(Charsets.UTF_8))

        /** Null when the roster cannot be encoded (over cap, malformed member) or signing fails. */
        fun makeSigned(group: MeshmoGroup, key: ByteArray, sign: (ByteArray) -> ByteArray?): MeshmoGroupState? {
            val roster = MeshmoGroupRoster.encode(group.members) ?: return null
            val signature = sign(signingContent(group.groupID, group.epoch, key, roster, group.name)) ?: return null
            return MeshmoGroupState(group.groupID, group.name, key, group.epoch, group.members, group.creatorFingerprint, signature)
        }

        fun decode(data: ByteArray): MeshmoGroupState? {
            val fields = MeshmoGroupTLV.parse(data) ?: return null
            var groupID: ByteArray? = null
            var name: String? = null
            var key: ByteArray? = null
            var epoch: Long? = null
            var hasRoster = false
            var members: List<MeshmoGroupMember>? = null
            var creatorFingerprint: String? = null
            var signature: ByteArray? = null
            for ((type, value) in fields) {
                when {
                    type == GROUP_ID && value.size == MeshmoGroup.GROUP_ID_LENGTH -> groupID = value
                    type == NAME -> name = MeshmoGroupBytes.utf8(value)
                    type == KEY && value.size == MeshmoGroup.KEY_LENGTH -> key = value
                    type == EPOCH -> epoch = MeshmoGroupTLV.epoch(value)
                    type == ROSTER -> {
                        hasRoster = true
                        members = MeshmoGroupRoster.decode(value)
                    }
                    type == CREATOR_FINGERPRINT && value.size == 32 -> creatorFingerprint = MeshmoGroupBytes.hex(value)
                    type == SIGNATURE && value.size == 64 -> signature = value
                    // Forward compatible: unknown fields are ignored.
                }
            }
            if (!hasRoster || members.isNullOrEmpty()) return null
            return MeshmoGroupState(
                groupID ?: return null,
                name ?: return null,
                key ?: return null,
                epoch ?: return null,
                members,
                creatorFingerprint ?: return null,
                signature ?: return null
            )
        }
    }
}

/**
 * Cleartext framing of a group message broadcast (packet type 0x25). Only the group id, the
 * epoch and the nonce are visible to relays.
 */
class MeshmoGroupEnvelope(groupID: ByteArray, val epoch: Long, nonce: ByteArray, ciphertext: ByteArray) {
    private val idBytes = groupID.copyOf()
    private val nonceBytes = nonce.copyOf()
    private val ciphertextBytes = ciphertext.copyOf()

    val groupID: ByteArray get() = idBytes.copyOf()
    val nonce: ByteArray get() = nonceBytes.copyOf()

    /** ChaCha20-Poly1305 ciphertext followed by its 16-byte tag. */
    val ciphertext: ByteArray get() = ciphertextBytes.copyOf()

    @Throws(MeshmoGroupTLV.ValueTooLong::class)
    fun encode(): ByteArray {
        val out = ByteArrayOutputStream()
        MeshmoGroupTLV.put(out, GROUP_ID, idBytes)
        MeshmoGroupTLV.put(out, EPOCH, MeshmoGroupTLV.epochBytes(epoch))
        MeshmoGroupTLV.put(out, NONCE, nonceBytes)
        MeshmoGroupTLV.put(out, CIPHERTEXT, ciphertextBytes)
        return out.toByteArray()
    }

    companion object {
        /** Packet type of a group message broadcast. */
        const val PACKET_TYPE: UByte = 0x25u
        const val NONCE_LENGTH = 12

        private const val GROUP_ID = 0x01
        private const val EPOCH = 0x02
        private const val NONCE = 0x03
        private const val CIPHERTEXT = 0x04

        fun decode(data: ByteArray): MeshmoGroupEnvelope? {
            val fields = MeshmoGroupTLV.parse(data) ?: return null
            var groupID: ByteArray? = null
            var epoch: Long? = null
            var nonce: ByteArray? = null
            var ciphertext: ByteArray? = null
            for ((type, value) in fields) {
                when {
                    type == GROUP_ID && value.size == MeshmoGroup.GROUP_ID_LENGTH -> groupID = value
                    type == EPOCH -> epoch = MeshmoGroupTLV.epoch(value)
                    type == NONCE && value.size == NONCE_LENGTH -> nonce = value
                    type == CIPHERTEXT && value.isNotEmpty() -> ciphertext = value
                }
            }
            return MeshmoGroupEnvelope(groupID ?: return null, epoch ?: return null, nonce ?: return null, ciphertext ?: return null)
        }
    }
}

/** Decrypted, signature-verified inner content of a group message. */
class MeshmoGroupPlaintext(
    val messageID: String,
    senderSigningKey: ByteArray,
    val senderNickname: String,
    /** Unsigned 64-bit on the wire. */
    val timestampMs: Long,
    val content: String
) {
    private val keyBytes = senderSigningKey.copyOf()
    val senderSigningKey: ByteArray get() = keyBytes.copyOf()
}

class MeshmoGroupCryptoError(val kind: Kind) : Exception(kind.name) {
    enum class Kind { MALFORMED_PAYLOAD, SIGNING_FAILED, SEAL_FAILED, DECRYPTION_FAILED, BAD_SENDER_SIGNATURE }
}

object MeshmoGroupCrypto {
    private const val TAG_LENGTH = 16
    private const val MESSAGE_ID = 0x01
    private const val SENDER_SIGNING_KEY = 0x02
    private const val SENDER_NICKNAME = 0x03
    private const val TIMESTAMP = 0x04
    private const val CONTENT = 0x05
    private const val SIGNATURE = 0x06

    private val messageSigningDomain = "bitchat-group-msg-v1".toByteArray(Charsets.UTF_8)

    /**
     * Bytes the sender signs: domain, group id, epoch, message id, timestamp, content. The
     * epoch stops a member from re-sealing another member's message under a later key.
     */
    fun messageSigningContent(groupID: ByteArray, epoch: Long, messageID: String, timestampMs: Long, content: String): ByteArray =
        messageSigningDomain + groupID + MeshmoGroupTLV.epochBytes(epoch) + messageID.toByteArray(Charsets.UTF_8) +
            MeshmoGroupTLV.timestampBytes(timestampMs) + content.toByteArray(Charsets.UTF_8)

    fun verify(signature: ByteArray, data: ByteArray, publicKey: ByteArray): Boolean = runCatching {
        val verifier = Ed25519Signer()
        verifier.init(false, Ed25519PublicKeyParameters(publicKey.takeIf { it.size == 32 } ?: return false, 0))
        verifier.update(data, 0, data.size)
        verifier.verifySignature(signature)
    }.getOrDefault(false)

    /**
     * Builds the signed inner TLV and encrypts it with the epoch key. The cleartext group id and
     * epoch are the AEAD's additional data, so a ciphertext cannot be replayed across groups or
     * epochs. Returns the encoded 0x25 packet payload. [nonce] is random outside tests.
     */
    @Throws(MeshmoGroupCryptoError::class)
    fun sealMessage(
        content: String,
        messageID: String,
        senderNickname: String,
        senderSigningKey: ByteArray,
        timestampMs: Long,
        groupID: ByteArray,
        epoch: Long,
        key: ByteArray,
        sign: (ByteArray) -> ByteArray?,
        nonce: ByteArray = MeshmoGroupBytes.random(MeshmoGroupEnvelope.NONCE_LENGTH)
    ): ByteArray {
        val signature = sign(messageSigningContent(groupID, epoch, messageID, timestampMs, content))
            ?.takeIf { it.size == 64 }
            ?: throw MeshmoGroupCryptoError(MeshmoGroupCryptoError.Kind.SIGNING_FAILED)
        try {
            val inner = ByteArrayOutputStream()
            MeshmoGroupTLV.put(inner, MESSAGE_ID, messageID.toByteArray(Charsets.UTF_8))
            MeshmoGroupTLV.put(inner, SENDER_SIGNING_KEY, senderSigningKey)
            MeshmoGroupTLV.put(inner, SENDER_NICKNAME, senderNickname.toByteArray(Charsets.UTF_8))
            MeshmoGroupTLV.put(inner, TIMESTAMP, MeshmoGroupTLV.timestampBytes(timestampMs))
            MeshmoGroupTLV.put(inner, CONTENT, content.toByteArray(Charsets.UTF_8))
            MeshmoGroupTLV.put(inner, SIGNATURE, signature)
            val sealed = chaChaPoly(true, key, nonce, groupID + MeshmoGroupTLV.epochBytes(epoch), inner.toByteArray())
            return MeshmoGroupEnvelope(groupID, epoch, nonce, sealed).encode()
        } catch (_: Exception) {
            throw MeshmoGroupCryptoError(MeshmoGroupCryptoError.Kind.SEAL_FAILED)
        }
    }

    /**
     * Decrypts, parses the inner TLV and verifies the sender's Ed25519 signature. Roster
     * membership of the sender is the CALLER's check: this only proves the payload was written
     * by the holder of the returned signing key.
     */
    @Throws(MeshmoGroupCryptoError::class)
    fun openMessage(envelope: MeshmoGroupEnvelope, key: ByteArray): MeshmoGroupPlaintext {
        val groupID = envelope.groupID
        val inner = try {
            val ciphertext = envelope.ciphertext
            if (ciphertext.size <= TAG_LENGTH) throw IllegalArgumentException("No ciphertext")
            chaChaPoly(false, key, envelope.nonce, groupID + MeshmoGroupTLV.epochBytes(envelope.epoch), ciphertext)
        } catch (_: Exception) {
            throw MeshmoGroupCryptoError(MeshmoGroupCryptoError.Kind.DECRYPTION_FAILED)
        }
        val malformed = MeshmoGroupCryptoError(MeshmoGroupCryptoError.Kind.MALFORMED_PAYLOAD)
        val fields = MeshmoGroupTLV.parse(inner) ?: throw malformed
        var messageID: String? = null
        var senderSigningKey: ByteArray? = null
        var senderNickname: String? = null
        var timestampMs: Long? = null
        var content: String? = null
        var signature: ByteArray? = null
        for ((type, value) in fields) {
            when {
                type == MESSAGE_ID -> messageID = MeshmoGroupBytes.utf8(value)
                type == SENDER_SIGNING_KEY && value.size == 32 -> senderSigningKey = value
                type == SENDER_NICKNAME -> senderNickname = MeshmoGroupBytes.utf8(value)
                type == TIMESTAMP -> timestampMs = MeshmoGroupTLV.timestamp(value)
                type == CONTENT -> content = MeshmoGroupBytes.utf8(value)
                type == SIGNATURE && value.size == 64 -> signature = value
            }
        }
        if (messageID.isNullOrEmpty() || senderSigningKey == null || senderNickname == null ||
            timestampMs == null || content == null || signature == null
        ) throw malformed
        val signed = messageSigningContent(groupID, envelope.epoch, messageID, timestampMs, content)
        if (!verify(signature, signed, senderSigningKey)) {
            throw MeshmoGroupCryptoError(MeshmoGroupCryptoError.Kind.BAD_SENDER_SIGNATURE)
        }
        return MeshmoGroupPlaintext(messageID, senderSigningKey, senderNickname, timestampMs, content)
    }

    /** RFC 8439 ChaCha20-Poly1305 with a 16-byte tag appended, as CryptoKit's ChaChaPoly produces. */
    private fun chaChaPoly(encrypt: Boolean, key: ByteArray, nonce: ByteArray, aad: ByteArray, input: ByteArray): ByteArray {
        require(key.size == MeshmoGroup.KEY_LENGTH) { "The group key is 32 bytes" }
        val cipher = ChaCha20Poly1305()
        cipher.init(encrypt, AEADParameters(KeyParameter(key), TAG_LENGTH * 8, nonce, aad))
        val out = ByteArray(cipher.getOutputSize(input.size))
        val written = cipher.processBytes(input, 0, input.size, out, 0)
        cipher.doFinal(out, written)
        return out
    }
}
