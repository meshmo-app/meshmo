package com.bitchat.android.brand

import android.content.Context
import android.os.Build
import com.bitchat.android.identity.SecureIdentityStateManager
import com.bitchat.android.mesh.MeshService
import com.bitchat.android.mesh.PeerInfo
import com.bitchat.android.services.ContactDirectory
import com.bitchat.android.services.MessageRouter
import org.junit.After
import org.junit.Before
import org.junit.Test
import org.junit.runner.RunWith
import org.mockito.kotlin.mock
import org.mockito.kotlin.times
import org.mockito.kotlin.verify
import org.mockito.kotlin.whenever
import org.robolectric.RobolectricTestRunner
import org.robolectric.RuntimeEnvironment
import org.robolectric.annotation.Config
import java.util.UUID

/** A queued message does not wait out the delay of a lost session when a new one opens (patch 0045). */
@RunWith(RobolectricTestRunner::class)
@Config(sdk = [Build.VERSION_CODES.P], manifest = Config.NONE)
class BrandRouterRetryTest {
    private val peerID = "aaaabbbbccccdddd"
    private val mesh: MeshService = mock()
    private lateinit var router: MessageRouter
    private var now = 1_000_000L

    @Before
    fun setUp() {
        val app = RuntimeEnvironment.getApplication()
        val identity = SecureIdentityStateManager(
            app.getSharedPreferences("router-retry-${UUID.randomUUID()}", Context.MODE_PRIVATE), testOnly = true
        )
        ContactDirectory.identityManagerProvider = { identity }
        whenever(mesh.myPeerID).thenReturn("1111222233334444")
        whenever(mesh.getPeerNicknames()).thenReturn(mapOf(peerID to "peer"))
        ContactDirectory.initialize(app) { mesh }
        MessageRouter.disableSchedulerForTesting = true
        MessageRouter.resetForTesting()
        router = MessageRouter.getInstance(app, mesh)
        router.clock = { now }
    }

    @After
    fun tearDown() {
        MessageRouter.resetForTesting()
        MessageRouter.disableSchedulerForTesting = false
        ContactDirectory.identityManagerProvider = { SecureIdentityStateManager(it) }
    }

    private fun sends(count: Int) = verify(mesh, times(count)).sendPrivateMessage("hello", peerID, "peer", "msg-1")

    @Test
    fun `a new session sends again at once, the same one only when due`() {
        router.sendPrivate("hello", peerID, "peer", "msg-1")
        whenever(mesh.getPeerInfo(peerID)).thenReturn(
            PeerInfo(
                id = peerID,
                nickname = "peer",
                isConnected = true,
                isDirectConnection = true,
                noisePublicKey = ByteArray(32) { 0x0B },
                signingPublicKey = ByteArray(32) { 0x0A },
                isVerifiedNickname = false,
                lastSeen = 0L
            )
        )
        whenever(mesh.hasEstablishedSession(peerID)).thenReturn(true)
        router.onSessionEstablished(peerID)
        // The same session, reported twice, sends once.
        router.onSessionEstablished(peerID)
        sends(1)
        repeat(4) {
            now += 300_000
            router.tickOutbox()
        }
        sends(5)
        // The next try is minutes away: the peer left and comes back meanwhile.
        now += 1_000
        router.tickOutbox()
        sends(5)
        router.onSessionEstablished(peerID)
        sends(6)
    }
}
