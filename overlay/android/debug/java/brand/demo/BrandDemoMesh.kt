package com.bitchat.android.brand.demo

import com.bitchat.android.mesh.MeshDelegate
import com.bitchat.android.mesh.MeshService
import com.bitchat.android.mesh.PeerInfo
import com.bitchat.android.mesh.PrivateMediaPreparation
import com.bitchat.android.model.BitchatFilePacket
import com.bitchat.android.noise.NoiseSession

/**
 * The mesh seen by the debug demo: the fictional people of [BrandDemoScript], nobody else.
 * It owns no transport. Every send is dropped here, so nothing typed during the demo can
 * leave the phone, and start/stop do nothing.
 */
class BrandDemoMesh(private val people: List<BrandDemoScript.Person>) : MeshService {
    override val myPeerID: String = BrandDemoScript.MY_PEER_ID
    override var delegate: MeshDelegate? = null

    private val inRange get() = people.filter { it.inRange }
    private fun person(peerID: String) = people.firstOrNull { it.peerID.equals(peerID, ignoreCase = true) }

    override fun startServices() = Unit
    override fun stopServices() = Unit

    override fun sendMessage(content: String, mentions: List<String>, channel: String?) = Unit
    override fun sendPrivateMessage(content: String, recipientPeerID: String, recipientNickname: String, messageID: String?) = Unit
    override fun sendReadReceipt(messageID: String, recipientPeerID: String, readerNickname: String) = Unit
    override fun sendDeliveryAck(messageID: String, recipientPeerID: String) = Unit
    override fun sendFavoriteNotification(peerID: String, isFavorite: Boolean) = Unit
    override fun sendVerifyChallenge(peerID: String, noiseKeyHex: String, nonceA: ByteArray) = Unit
    override fun sendVerifyResponse(peerID: String, noiseKeyHex: String, nonceA: ByteArray) = Unit
    override fun sendFileBroadcast(file: BitchatFilePacket) = Unit
    override fun sendFilePrivate(recipientPeerID: String, file: BitchatFilePacket) = Unit
    override fun sendVoiceFrame(recipientPeerID: String?, payload: ByteArray) = Unit
    override fun prepareFilePrivate(
        recipientPeerID: String,
        file: BitchatFilePacket,
        transferId: String,
        allowLegacyFallback: Boolean
    ): PrivateMediaPreparation = PrivateMediaPreparation.Rejected("demo")
    override fun cancelFileTransfer(transferId: String): Boolean = false
    override fun sendBroadcastAnnounce() = Unit
    override fun sendAnnouncementToPeer(peerID: String) = Unit

    override fun getPeerNicknames(): Map<String, String> = inRange.associate { it.peerID to it.name }
    override fun getPeerRSSI(): Map<String, Int> = inRange.withIndex().associate { (i, p) -> p.peerID to -52 - 6 * i }
    override fun getActivePeerCount(): Int = inRange.size
    override fun hasEstablishedSession(peerID: String): Boolean = person(peerID)?.inRange == true
    override fun getSessionState(peerID: String): NoiseSession.NoiseSessionState =
        if (hasEstablishedSession(peerID)) NoiseSession.NoiseSessionState.Established
        else NoiseSession.NoiseSessionState.Uninitialized
    override fun initiateNoiseHandshake(peerID: String) = Unit
    override fun getPeerFingerprint(peerID: String): String? = null

    /** People reached by antenna are known by name but not connected. */
    override fun getPeerInfo(peerID: String): PeerInfo? = person(peerID)?.let {
        PeerInfo(
            id = it.peerID,
            nickname = it.name,
            isConnected = it.inRange,
            isDirectConnection = it.inRange,
            noisePublicKey = null,
            signingPublicKey = null,
            isVerifiedNickname = true,
            lastSeen = System.currentTimeMillis(),
        )
    }

    override fun updatePeerInfo(
        peerID: String,
        nickname: String,
        noisePublicKey: ByteArray,
        signingPublicKey: ByteArray,
        isVerified: Boolean
    ): Boolean = false
    override fun getIdentityFingerprint(): String = "0".repeat(64)
    override fun getStaticNoisePublicKey(): ByteArray? = null
    override fun shouldShowEncryptionIcon(peerID: String): Boolean = hasEstablishedSession(peerID)
    override fun getEncryptedPeers(): List<String> = inRange.map { it.peerID }

    override fun getDeviceAddressForPeer(peerID: String): String? = null
    override fun getDeviceAddressToPeerMapping(): Map<String, String> = emptyMap()
    override fun printDeviceAddressesForPeers(): String = ""
    override fun getDebugStatus(): String = "demo"

    override fun clearAllInternalData() = Unit
    override fun clearAllEncryptionData(): Boolean = false
}
