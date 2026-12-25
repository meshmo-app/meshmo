package com.bitchat.android.brand

import org.bouncycastle.crypto.params.Ed25519PrivateKeyParameters
import org.bouncycastle.crypto.signers.Ed25519Signer
import org.junit.Assert.assertArrayEquals
import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertNotNull
import org.junit.Assert.assertNull
import org.junit.Assert.assertTrue
import org.junit.Assert.fail
import org.junit.Test

/**
 * Wire compatibility with bitchat iOS v1.8.0. The vectors were printed by that release's own
 * GroupProtocol.swift, compiled unmodified with tests/group-vectors/main.swift: a signed group
 * state, a sealed message and a removal notice, with their keys.
 */
class MeshmoGroupProtocolTest {
    private val creatorSeed = ByteArray(32) { 0x11 }
    private val memberSeed = ByteArray(32) { 0x22 }
    private val creatorSigningKey = unhex("d04ab232742bb4ab3a1368bd4615e4e6d0224ab71a016baf8520a332c9778737")
    private val memberSigningKey = unhex("a09aa5f47a6759802ff955f8dc2d2a14a5c99d23be97f864127ff9383455a4f0")
    private val thirdSigningKey = unhex("17cb79fb2b4120f2b1ec65e4198d6e08b28e813feb01e4a400839b85e18080ce")
    private val creatorFingerprint = "52fe6094743bfd4f9be4321d98adc7e23c1ab622b0ba830e271d1ee1cbfd7850"
    private val memberFingerprint = "ce09bf69797db85e32328576dd1899c740ccd67e537a114a30d38fa3171109ab"
    private val thirdFingerprint = "4bf469546db4c45f0df5035610b66aa23b01cbfd53a2e7e32db3daa63d4d9c50"

    private val groupID = unhex("c0c1c2c3c4c5c6c7c8c9cacbcccdcecf")
    private val groupKey = unhex("030a11181f262d343b424950575e656c737a81888f969da4abb2b9c0c7ced5dc")
    private val groupName = "Les Lapins d'Alice"
    private val epoch = 3L

    /** 40 times "é": 80 UTF-8 bytes, which the roster cuts to 64. */
    private val longNickname = "é".repeat(40)
    private val members = listOf(
        MeshmoGroupMember(creatorFingerprint, creatorSigningKey, "Marius"),
        MeshmoGroupMember(memberFingerprint, memberSigningKey, "Zoé 🐇"),
        MeshmoGroupMember(thirdFingerprint, thirdSigningKey, longNickname),
    )
    private val group = MeshmoGroup(groupID, groupName, epoch, members, creatorFingerprint)

    private val roster = unhex(
        "0352fe6094743bfd4f9be4321d98adc7e23c1ab622b0ba830e271d1ee1cbfd7850d04ab232742bb4ab3a1368bd4615e4e6d0224ab71a016baf8520a3" +
            "32c9778737064d6172697573ce09bf69797db85e32328576dd1899c740ccd67e537a114a30d38fa3171109aba09aa5f47a6759802ff955f8dc2d2a14" +
            "a5c99d23be97f864127ff9383455a4f0095a6fc3a920f09f90874bf469546db4c45f0df5035610b66aa23b01cbfd53a2e7e32db3daa63d4d9c5017cb" +
            "79fb2b4120f2b1ec65e4198d6e08b28e813feb01e4a400839b85e18080ce40c3a9c3a9c3a9c3a9c3a9c3a9c3a9c3a9c3a9c3a9c3a9c3a9c3a9c3a9c3" +
            "a9c3a9c3a9c3a9c3a9c3a9c3a9c3a9c3a9c3a9c3a9c3a9c3a9c3a9c3a9c3a9c3a9c3a9"
    )
    private val stateSigningContent = unhex(
        "626974636861742d67726f75702d7631c0c1c2c3c4c5c6c7c8c9cacbcccdcecf00000003ab5f8b5cb9435354c7b58603592d5faf081e17ceb05f7a7c" +
            "67f4b666f12ca457b4d46ca3721ce82a53d374eb7aba1529187acab1bb63f4d541bc9ef841a1bd9ae707388cc23447779fca7e2402eee772fb51644f" +
            "8de916adebb8ed00c8162661"
    )
    private val stateSignature = unhex(
        "9b0cf5e5b3985cba95901416b86c4e1df22d7ea22019750ec9e8dfed95ad7ce87bb3c9c04b7dff358c1f07590ef57ee3fdae96f7c15cc8728bd1b5c6" +
            "3cc76007"
    )
    internal val statePayload = unhex(
        "010010c0c1c2c3c4c5c6c7c8c9cacbcccdcecf0200124c6573204c6170696e73206427416c696365030020030a11181f262d343b424950575e656c73" +
            "7a81888f969da4abb2b9c0c7ced5dc04000400000003050113" + hex(roster) +
            "06002052fe6094743bfd4f9be4321d98adc7e23c1ab622b0ba830e271d1ee1cbfd7850070040" + hex(stateSignature)
    )

    private val messageID = "5F2B6C1E-9A0D-4E7B-8C3F-1D2E3F4A5B6C"
    private val messageContent = "Rendez-vous à 18 h, près du pont 🌉"
    private val messageTimestampMs = 1_797_000_000_123L
    private val messageSigningContent = unhex(
        "626974636861742d67726f75702d6d73672d7631c0c1c2c3c4c5c6c7c8c9cacbcccdcecf0000000335463242364331452d394130442d344537422d38" +
            "4333462d314432453346344135423643000001a2658bf27b52656e64657a2d766f757320c3a020313820682c207072c3a87320647520706f6e7420f0" +
            "9f8c89"
    )
    private val messageSignature = unhex(
        "3c6b9426c7fcfa0fb40846e54d925ee6e4cc456bdc77a9cc30c04721fb46bdf575c23befead6a8261ad33cd57d2657529a07d2c3fa39709acd9fb601" +
            "fdac5906"
    )
    private val messageNonce = unhex("2644a167e8798a73ce6c12a8")
    internal val messageEnvelope = unhex(
        "010010c0c1c2c3c4c5c6c7c8c9cacbcccdcecf0200040000000303000c2644a167e8798a73ce6c12a80400de071743a5243c9d415e64025ae66a4878" +
            "33fffb240d08e0153a5ec0979c382243f5641bb235a39c566de9249ea8f3c2d3691f6aafa386b4a8fbf82ccf7c4167a6a24964d9b5709c29d5cd4417" +
            "9952cbc39f749c902e34dce588ccbb82653e43c0c26b25391b614db8569f83b51dc5833ebda46321a916291c2f2d96ba9947c074c7b02227291e4375" +
            "27c2f2b9bb3b604c2ba2bb81755c52989ae72510d92ccee33724d3e6cd9492ec63769b2097e43b61b31dc4c6015b6aa1b1c2da1f46cf7c4095a43a7e" +
            "0c444cbb1c56386267b49cc4fb17f798880675d68e75051b3856"
    )
    internal val removalPayload = unhex(
        "010010c0c1c2c3c4c5c6c7c8c9cacbcccdcecf0200124c6573204c6170696e73206427416c6963650300200000000000000000000000000000000000" +
            "000000000000000000000000000000040004000000040500920252fe6094743bfd4f9be4321d98adc7e23c1ab622b0ba830e271d1ee1cbfd7850d04a" +
            "b232742bb4ab3a1368bd4615e4e6d0224ab71a016baf8520a332c9778737064d6172697573ce09bf69797db85e32328576dd1899c740ccd67e537a11" +
            "4a30d38fa3171109aba09aa5f47a6759802ff955f8dc2d2a14a5c99d23be97f864127ff9383455a4f0095a6fc3a920f09f908706002052fe6094743b" +
            "fd4f9be4321d98adc7e23c1ab622b0ba830e271d1ee1cbfd7850070040e38ce0bde80505d0dce94c22c1de57f93ec2215d2d6a2316fd2288a96ab63a" +
            "83016c9f2520d2cd87448e88b7fbc988f7e84ccd7f5502738e5c34a2058500d409"
    )

    /** The state a creator sends to a member back after 12 changes: epoch 15, 2 members, another key. */
    internal val returnedPayload = unhex(
        "010010c0c1c2c3c4c5c6c7c8c9cacbcccdcecf0200124c6573204c6170696e73206427416c6963650300200524436281a0bfdefd1c3b5a7998b7d6f5" +
        "1433527190afceed0c2b4a6988a7c60400040000000f0500920252fe6094743bfd4f9be4321d98adc7e23c1ab622b0ba830e271d1ee1cbfd7850d04a" +
        "b232742bb4ab3a1368bd4615e4e6d0224ab71a016baf8520a332c9778737064d6172697573ce09bf69797db85e32328576dd1899c740ccd67e537a11" +
        "4a30d38fa3171109aba09aa5f47a6759802ff955f8dc2d2a14a5c99d23be97f864127ff9383455a4f0095a6fc3a920f09f908706002052fe6094743b" +
        "fd4f9be4321d98adc7e23c1ab622b0ba830e271d1ee1cbfd78500700409806049315fdfadc1405250cb3ca226c1637dcf33bed439d87e4a9d0e84710" +
        "35afb1f8cc59e45c1515ca1fbded1dae3f6970947463cd567fc0092244f9b1c202"
    )
    private val returnedKey = ByteArray(32) { (it * 31 + 5).toByte() }

    private fun hex(bytes: ByteArray) = MeshmoGroupBytes.hex(bytes)
    private fun unhex(text: String) = MeshmoGroupBytes.unhex(text)!!

    private fun signer(seed: ByteArray): (ByteArray) -> ByteArray? = { data ->
        Ed25519Signer().run {
            init(true, Ed25519PrivateKeyParameters(seed, 0))
            update(data, 0, data.size)
            generateSignature()
        }
    }

    private fun kindOf(block: () -> Unit): MeshmoGroupCryptoError.Kind? = try {
        block()
        null
    } catch (error: MeshmoGroupCryptoError) {
        error.kind
    }

    // MARK: - From Android to iOS

    /** The bytes overlay/ios-tests/BrandGroupSyncTests.swift reads on an iPhone are written by this code. */
    @Test
    fun `states and messages signed here are those the iPhone tests read`() {
        val sign = signer(creatorSeed)
        val invited = group.with(members = members.take(2))
        assertEquals(
            "010010c0c1c2c3c4c5c6c7c8c9cacbcccdcecf0200124c6573204c6170696e73206427416c696365030020030a11181f262d343b424950575e656c73" +
            "7a81888f969da4abb2b9c0c7ced5dc040004000000030500920252fe6094743bfd4f9be4321d98adc7e23c1ab622b0ba830e271d1ee1cbfd7850d04a" +
            "b232742bb4ab3a1368bd4615e4e6d0224ab71a016baf8520a332c9778737064d6172697573ce09bf69797db85e32328576dd1899c740ccd67e537a11" +
            "4a30d38fa3171109aba09aa5f47a6759802ff955f8dc2d2a14a5c99d23be97f864127ff9383455a4f0095a6fc3a920f09f908706002052fe6094743b" +
            "fd4f9be4321d98adc7e23c1ab622b0ba830e271d1ee1cbfd7850070040273592723f0e4eb20c34214818586540115aa67b47108531d3b77e452b8bc4" +
            "e2a83712f948811b2f4ccd2a12024e6c82b861b7828a1c7ba136fc5984ee3f3e0e",
            hex(MeshmoGroupState.makeSigned(invited, groupKey, sign)!!.encode()!!)
        )
        assertEquals(
            "010010c0c1c2c3c4c5c6c7c8c9cacbcccdcecf0200124c6573204c6170696e73206427416c6963650300200524436281a0bfdefd1c3b5a7998b7d6f5" +
            "1433527190afceed0c2b4a6988a7c60400040000000f0500920252fe6094743bfd4f9be4321d98adc7e23c1ab622b0ba830e271d1ee1cbfd7850d04a" +
            "b232742bb4ab3a1368bd4615e4e6d0224ab71a016baf8520a332c9778737064d6172697573ce09bf69797db85e32328576dd1899c740ccd67e537a11" +
            "4a30d38fa3171109aba09aa5f47a6759802ff955f8dc2d2a14a5c99d23be97f864127ff9383455a4f0095a6fc3a920f09f908706002052fe6094743b" +
            "fd4f9be4321d98adc7e23c1ab622b0ba830e271d1ee1cbfd78500700404b5b58c1b7d528dd70b3c41cf1cb01a1ed2acb115bc1728068ceb6450513c7" +
            "bb6a32cb5794e2950ee702ae5306965826539adc42b7793f2aefc92fcf44f1e305",
            hex(MeshmoGroupState.makeSigned(invited.with(epoch = 15), returnedKey, sign)!!.encode()!!)
        )
        val message =
            "010010c0c1c2c3c4c5c6c7c8c9cacbcccdcecf0200040000000f03000c20d1b4712e77724ad006c3ac0400c2b67173da0dde79baef78902ffb41783f" +
            "0a93af2d9fac85f025bea32cfbf612478b302acc287c257641df8262769d7974dda9cc14c280aa8f0d101c5082ad234f093d37b6285cae41b6f48395" +
            "aa76e690010e85f6b6eb8f637975e3f671d6eb4107003583efa3b1e3313405abe9fcd34b5c85f484ec0deac31ca96474f97d33302867fc2443294fed" +
            "8c6b8bd451e2563546cc6fd7b58bcba023310171d4f77cbd7b2fc446cf3fcc056485fa1697b3c54c7c226532ca6d77436fc4174c59cf3edf4b08"
        assertEquals(
            message,
            hex(
                MeshmoGroupCrypto.sealMessage(
                    content = "Rebonjour 🌉", messageID = "0C6A2D7E-51B4-4F0C-9E1D-7A3B5C9D2E4F",
                    senderNickname = "Marius", senderSigningKey = creatorSigningKey, timestampMs = 1_797_000_000_123L,
                    groupID = groupID, epoch = 15, key = returnedKey, sign = sign,
                    nonce = MeshmoGroupEnvelope.decode(unhex(message))!!.nonce
                )
            )
        )
    }

    // MARK: - Identities

    @Test
    fun `signing keys derive from their seeds as CryptoKit derives them`() {
        assertArrayEquals(creatorSigningKey, Ed25519PrivateKeyParameters(creatorSeed, 0).generatePublicKey().encoded)
        assertArrayEquals(memberSigningKey, Ed25519PrivateKeyParameters(memberSeed, 0).generatePublicKey().encoded)
    }

    @Test
    fun `a group conversation is keyed by group_ and the id in hex`() {
        assertEquals("group_c0c1c2c3c4c5c6c7c8c9cacbcccdcecf", group.conversationID)
        assertTrue(MeshmoGroup.isConversationID(group.conversationID))
        assertArrayEquals(groupID, MeshmoGroup.groupIDOf(group.conversationID))
        assertFalse(MeshmoGroup.isConversationID("group_c0c1"))
        assertFalse(MeshmoGroup.isConversationID("group_" + "C0".repeat(16)))
        assertFalse(MeshmoGroup.isConversationID("0123456789abcdef"))
        assertNull(MeshmoGroup.groupIDOf("contact_" + "ab".repeat(32)))
    }

    // MARK: - Roster

    @Test
    fun `roster encodes byte for byte, cutting a long nickname to 64 bytes on a character`() {
        assertArrayEquals(roster, MeshmoGroupRoster.encode(members))
    }

    @Test
    fun `roster decodes and encodes back to the same bytes`() {
        val decoded = MeshmoGroupRoster.decode(roster)!!
        assertEquals(3, decoded.size)
        assertEquals(members[0], decoded[0])
        assertEquals(members[1], decoded[1])
        assertEquals(thirdFingerprint, decoded[2].fingerprint)
        assertEquals("é".repeat(32), decoded[2].nickname)
        assertArrayEquals(roster, MeshmoGroupRoster.encode(decoded))
    }

    @Test
    fun `a nickname is never cut inside a character`() {
        // 31 two-byte letters, then a four-byte emoji that would straddle byte 64.
        val nickname = "é".repeat(31) + "🐇" + "abc"
        val encoded = MeshmoGroupRoster.encode(listOf(MeshmoGroupMember(creatorFingerprint, creatorSigningKey, nickname)))!!
        assertEquals("é".repeat(31), MeshmoGroupRoster.decode(encoded)!!.single().nickname)
    }

    @Test
    fun `malformed rosters are refused`() {
        assertNull(MeshmoGroupRoster.decode(ByteArray(0)))
        assertNull(MeshmoGroupRoster.decode(roster.copyOf(roster.size - 1)))
        assertNull(MeshmoGroupRoster.decode(roster + 0x00))
        assertNull(MeshmoGroupRoster.decode(byteArrayOf(17)))
        // A nickname that is not valid UTF-8.
        val badNickname = byteArrayOf(1) + ByteArray(64) + byteArrayOf(2, 0xC3.toByte(), 0x28)
        assertNull(MeshmoGroupRoster.decode(badNickname))
        assertEquals(emptyList<MeshmoGroupMember>(), MeshmoGroupRoster.decode(byteArrayOf(0)))

        val seventeen = List(17) { MeshmoGroupMember(creatorFingerprint, creatorSigningKey, "n$it") }
        assertNull(MeshmoGroupRoster.encode(seventeen))
        assertNull(MeshmoGroupRoster.encode(listOf(MeshmoGroupMember("abcd", creatorSigningKey, "short fingerprint"))))
        assertNull(MeshmoGroupRoster.encode(listOf(MeshmoGroupMember(creatorFingerprint, ByteArray(31), "short key"))))
    }

    // MARK: - Group state

    @Test
    fun `state signing content matches iOS`() {
        assertArrayEquals(stateSigningContent, MeshmoGroupState.signingContent(groupID, epoch, groupKey, roster, groupName))
    }

    @Test
    fun `iOS signed state decodes, verifies and encodes back byte for byte`() {
        val state = MeshmoGroupState.decode(statePayload)!!
        assertArrayEquals(groupID, state.groupID)
        assertEquals(groupName, state.name)
        assertArrayEquals(groupKey, state.key)
        assertEquals(epoch, state.epoch)
        assertEquals(creatorFingerprint, state.creatorFingerprint)
        assertArrayEquals(stateSignature, state.signature)
        assertEquals(listOf("Marius", "Zoé 🐇", "é".repeat(32)), state.members.map { it.nickname })
        assertTrue(state.verifyCreatorSignature())
        assertArrayEquals(statePayload, state.encode())
    }

    @Test
    fun `state built here with the iOS signature is the iOS payload`() {
        val state = MeshmoGroupState.makeSigned(group, groupKey) { content ->
            assertArrayEquals(stateSigningContent, content)
            stateSignature
        }!!
        assertArrayEquals(statePayload, state.encode())
    }

    @Test
    fun `state signed here verifies`() {
        val state = MeshmoGroupState.makeSigned(group, groupKey, signer(creatorSeed))!!
        assertTrue(MeshmoGroupState.decode(state.encode()!!)!!.verifyCreatorSignature())
        // Signed by a member who is not the creator.
        val forged = MeshmoGroupState.makeSigned(group, groupKey, signer(memberSeed))!!
        assertFalse(MeshmoGroupState.decode(forged.encode()!!)!!.verifyCreatorSignature())
    }

    @Test
    fun `any change to a signed state breaks the creator signature`() {
        fun state(
            id: ByteArray = groupID,
            name: String = groupName,
            key: ByteArray = groupKey,
            epoch: Long = this.epoch,
            members: List<MeshmoGroupMember> = this.members,
            creator: String = creatorFingerprint,
        ) = MeshmoGroupState(id, name, key, epoch, members, creator, stateSignature)

        assertTrue(state().verifyCreatorSignature())
        assertFalse(state(id = groupID.copyOf().also { it[0] = 0 }).verifyCreatorSignature())
        assertFalse(state(name = "Les Lapins d'Alicia").verifyCreatorSignature())
        assertFalse(state(key = ByteArray(32)).verifyCreatorSignature())
        assertFalse(state(epoch = 4).verifyCreatorSignature())
        assertFalse(state(members = members.take(2)).verifyCreatorSignature())
        assertFalse(state(members = members.dropLast(1) + MeshmoGroupMember(thirdFingerprint, thirdSigningKey, "Eve")).verifyCreatorSignature())
        // A creator who is not in the roster, then a member named creator.
        assertFalse(state(creator = "00".repeat(32)).verifyCreatorSignature())
        assertFalse(state(creator = memberFingerprint).verifyCreatorSignature())
    }

    @Test
    fun `iOS removal notice carries an all-zero key and a roster without the removed member`() {
        val notice = MeshmoGroupState.decode(removalPayload)!!
        assertTrue(notice.verifyCreatorSignature())
        assertEquals(4L, notice.epoch)
        assertArrayEquals(ByteArray(32), notice.key)
        assertEquals(listOf(creatorFingerprint, memberFingerprint), notice.members.map { it.fingerprint })
        assertArrayEquals(removalPayload, notice.encode())
    }

    @Test
    fun `incomplete or malformed states are refused, unknown fields are ignored`() {
        assertNull(MeshmoGroupState.decode(ByteArray(0)))
        assertNull(MeshmoGroupState.decode(statePayload.copyOf(statePayload.size - 1)))
        assertNull(MeshmoGroupState.decode(statePayload + byteArrayOf(0x7F, 0x00)))
        // Without the signature field (67 bytes at the end).
        assertNull(MeshmoGroupState.decode(statePayload.copyOf(statePayload.size - 67)))
        // A second epoch of the wrong size replaces the first: the state has no epoch.
        assertNull(MeshmoGroupState.decode(statePayload + byteArrayOf(0x04, 0x00, 0x01, 0x03)))
        // A second group id of the wrong size is ignored.
        assertNotNull(MeshmoGroupState.decode(statePayload + byteArrayOf(0x01, 0x00, 0x01, 0x03)))
        // An unknown field, with and without a value.
        val extended = MeshmoGroupState.decode(statePayload + byteArrayOf(0x7F, 0x00, 0x02, 0x01, 0x02) + byteArrayOf(0x7E, 0x00, 0x00))!!
        assertTrue(extended.verifyCreatorSignature())
        // An empty roster.
        val emptyRoster = statePayload.copyOf(statePayload.size - 67 - 35 - 278) + byteArrayOf(0x05, 0x00, 0x01, 0x00)
        assertNull(MeshmoGroupState.decode(emptyRoster + statePayload.copyOfRange(statePayload.size - 67 - 35, statePayload.size)))
    }

    // MARK: - Group message

    @Test
    fun `message signing content matches iOS`() {
        assertArrayEquals(
            messageSigningContent,
            MeshmoGroupCrypto.messageSigningContent(groupID, epoch, messageID, messageTimestampMs, messageContent)
        )
    }

    @Test
    fun `iOS sealed message opens and its sender signature verifies`() {
        val envelope = MeshmoGroupEnvelope.decode(messageEnvelope)!!
        assertArrayEquals(groupID, envelope.groupID)
        assertEquals(epoch, envelope.epoch)
        assertArrayEquals(messageNonce, envelope.nonce)
        assertArrayEquals(messageEnvelope, envelope.encode())

        val plaintext = MeshmoGroupCrypto.openMessage(envelope, groupKey)
        assertEquals(messageID, plaintext.messageID)
        assertEquals(messageContent, plaintext.content)
        assertEquals("Zoé 🐇", plaintext.senderNickname)
        assertEquals(messageTimestampMs, plaintext.timestampMs)
        assertArrayEquals(memberSigningKey, plaintext.senderSigningKey)
    }

    @Test
    fun `message sealed here with the iOS nonce and signature is the iOS envelope`() {
        val sealed = MeshmoGroupCrypto.sealMessage(
            content = messageContent,
            messageID = messageID,
            senderNickname = "Zoé 🐇",
            senderSigningKey = memberSigningKey,
            timestampMs = messageTimestampMs,
            groupID = groupID,
            epoch = epoch,
            key = groupKey,
            sign = { content ->
                assertArrayEquals(messageSigningContent, content)
                messageSignature
            },
            nonce = messageNonce
        )
        assertArrayEquals(messageEnvelope, sealed)
    }

    @Test
    fun `message sealed and signed here opens, with a fresh nonce each time`() {
        fun seal() = MeshmoGroupCrypto.sealMessage(
            content = "salut",
            messageID = "ID-1",
            senderNickname = "Zoé",
            senderSigningKey = memberSigningKey,
            timestampMs = 42,
            groupID = groupID,
            epoch = 7,
            key = groupKey,
            sign = signer(memberSeed)
        )
        val first = MeshmoGroupEnvelope.decode(seal())!!
        val second = MeshmoGroupEnvelope.decode(seal())!!
        assertFalse(first.nonce.contentEquals(second.nonce))
        val plaintext = MeshmoGroupCrypto.openMessage(first, groupKey)
        assertEquals("salut", plaintext.content)
        assertEquals(42L, plaintext.timestampMs)
        assertEquals(7L, first.epoch)
    }

    @Test
    fun `a message does not open with another key, group, epoch or nonce`() {
        val envelope = MeshmoGroupEnvelope.decode(messageEnvelope)!!
        val failed = MeshmoGroupCryptoError.Kind.DECRYPTION_FAILED
        assertEquals(failed, kindOf { MeshmoGroupCrypto.openMessage(envelope, ByteArray(32)) })
        assertEquals(failed, kindOf { MeshmoGroupCrypto.openMessage(envelope, groupKey.copyOf(31)) })

        val otherGroup = MeshmoGroupEnvelope(ByteArray(16), envelope.epoch, envelope.nonce, envelope.ciphertext)
        assertEquals(failed, kindOf { MeshmoGroupCrypto.openMessage(otherGroup, groupKey) })
        val otherEpoch = MeshmoGroupEnvelope(groupID, envelope.epoch + 1, envelope.nonce, envelope.ciphertext)
        assertEquals(failed, kindOf { MeshmoGroupCrypto.openMessage(otherEpoch, groupKey) })
        val otherNonce = MeshmoGroupEnvelope(groupID, envelope.epoch, ByteArray(12), envelope.ciphertext)
        assertEquals(failed, kindOf { MeshmoGroupCrypto.openMessage(otherNonce, groupKey) })
        val flipped = envelope.ciphertext.also { it[5] = (it[5].toInt() xor 1).toByte() }
        assertEquals(failed, kindOf { MeshmoGroupCrypto.openMessage(MeshmoGroupEnvelope(groupID, envelope.epoch, envelope.nonce, flipped), groupKey) })
        // A tag alone, with no ciphertext.
        val tagOnly = MeshmoGroupEnvelope(groupID, envelope.epoch, envelope.nonce, ByteArray(16))
        assertEquals(failed, kindOf { MeshmoGroupCrypto.openMessage(tagOnly, groupKey) })
    }

    @Test
    fun `a message signed by someone else than its named sender is refused`() {
        val sealed = MeshmoGroupCrypto.sealMessage(
            content = "faux",
            messageID = "ID-2",
            senderNickname = "Zoé",
            // Names the member's key, signs with the creator's.
            senderSigningKey = memberSigningKey,
            timestampMs = 42,
            groupID = groupID,
            epoch = epoch,
            key = groupKey,
            sign = signer(creatorSeed)
        )
        assertEquals(
            MeshmoGroupCryptoError.Kind.BAD_SENDER_SIGNATURE,
            kindOf { MeshmoGroupCrypto.openMessage(MeshmoGroupEnvelope.decode(sealed)!!, groupKey) }
        )
    }

    @Test
    fun `sealing fails without a 64-byte signature or with a content over the frame`() {
        fun seal(content: String, sign: (ByteArray) -> ByteArray?) = MeshmoGroupCrypto.sealMessage(
            content, "ID-3", "Zoé", memberSigningKey, 42, groupID, epoch, groupKey, sign
        )
        assertEquals(MeshmoGroupCryptoError.Kind.SIGNING_FAILED, kindOf { seal("x") { null } })
        assertEquals(MeshmoGroupCryptoError.Kind.SIGNING_FAILED, kindOf { seal("x") { ByteArray(63) } })
        assertEquals(MeshmoGroupCryptoError.Kind.SEAL_FAILED, kindOf { seal("x".repeat(70_000), signer(memberSeed)) })
    }

    @Test
    fun `malformed envelopes are refused`() {
        assertNull(MeshmoGroupEnvelope.decode(ByteArray(0)))
        assertNull(MeshmoGroupEnvelope.decode(messageEnvelope.copyOf(messageEnvelope.size - 1)))
        // Group id of 15 bytes, nonce of 11 bytes, empty ciphertext.
        assertNull(MeshmoGroupEnvelope.decode(unhex("01000f" + "c0".repeat(15) + "020004000000030300" + "0c" + "00".repeat(12) + "04000101")))
        assertNull(MeshmoGroupEnvelope.decode(unhex("010010" + "c0".repeat(16) + "020004000000030300" + "0b" + "00".repeat(11) + "04000101")))
        assertNull(MeshmoGroupEnvelope.decode(unhex("010010" + "c0".repeat(16) + "020004000000030300" + "0c" + "00".repeat(12) + "040000")))
        assertNotNull(MeshmoGroupEnvelope.decode(unhex("010010" + "c0".repeat(16) + "020004000000030300" + "0c" + "00".repeat(12) + "04000101")))
    }

    @Test
    fun `epoch and timestamp are unsigned big-endian`() {
        assertArrayEquals(unhex("ffffffff"), MeshmoGroupTLV.epochBytes(MeshmoGroup.MAX_EPOCH))
        assertEquals(MeshmoGroup.MAX_EPOCH, MeshmoGroupTLV.epoch(unhex("ffffffff")))
        assertNull(MeshmoGroupTLV.epoch(unhex("000003")))
        assertArrayEquals(unhex("000001a2658bf27b"), MeshmoGroupTLV.timestampBytes(messageTimestampMs))
        assertEquals(messageTimestampMs, MeshmoGroupTLV.timestamp(unhex("000001a2658bf27b")))
        assertEquals(-1L, MeshmoGroupTLV.timestamp(unhex("ffffffffffffffff")))
        try {
            MeshmoGroupTLV.put(java.io.ByteArrayOutputStream(), 1, ByteArray(0x10000))
            fail("A value over 65535 bytes must not be written")
        } catch (_: MeshmoGroupTLV.ValueTooLong) {
        }
    }
}
