package com.bitchat.android.brand

import android.content.Context
import android.os.Build
import com.bitchat.android.favorites.FavoritesPersistenceService
import com.bitchat.android.identity.SecureIdentityStateManager
import com.bitchat.android.mesh.MeshService
import com.bitchat.android.mesh.PeerInfo
import com.bitchat.android.nostr.NostrTransport
import com.bitchat.android.services.ContactDirectory
import com.bitchat.android.services.ContactIdentityResolver
import com.bitchat.android.services.MessageRouter
import org.junit.After
import org.junit.Assert.assertEquals
import org.junit.Before
import org.junit.Test
import org.junit.runner.RunWith
import org.mockito.Mockito
import org.mockito.kotlin.any
import org.mockito.kotlin.mock
import org.mockito.kotlin.never
import org.mockito.kotlin.times
import org.mockito.kotlin.verify
import org.mockito.kotlin.whenever
import org.robolectric.RobolectricTestRunner
import org.robolectric.RuntimeEnvironment
import org.robolectric.annotation.Config
import java.util.UUID

/**
 * A message to a mutual favorite who is away leaves by Nostr, and stays queued for the mesh
 * until one of the two is acknowledged (patch 0057).
 */
@RunWith(RobolectricTestRunner::class)
@Config(sdk = [Build.VERSION_CODES.P], manifest = Config.NONE)
class BrandAwayFavoriteTest {
    private val key = ByteArray(32) { 0x2C }
    private val peerID = ContactIdentityResolver.peerIdForNoiseKey(key)
    private val conversationID = ContactIdentityResolver.contactConversationIdForNoiseKey(key)
    private val mesh: MeshService = mock()
    private val nostr: NostrTransport = mock()
    private val failed = mutableListOf<String>()
    private lateinit var router: MessageRouter
    private var now = 1_000_000L

    private val favorites get() = FavoritesPersistenceService.shared

    @Before
    fun setUp() {
        val app = RuntimeEnvironment.getApplication()
        val identity = SecureIdentityStateManager(
            app.getSharedPreferences("away-favorite-${UUID.randomUUID()}", Context.MODE_PRIVATE), testOnly = true
        )
        // The real favorites store needs the AndroidKeyStore.
        Mockito.mockConstruction(SecureIdentityStateManager::class.java).use {
            FavoritesPersistenceService.initialize(app)
        }
        favorites.clearAllFavorites()
        favorites.updateFavoriteStatus(key, "Léa", isFavorite = true)
        favorites.updatePeerFavoritedUs(key, true)
        favorites.updateNostrPublicKey(key, "ab".repeat(32))

        ContactDirectory.identityManagerProvider = { identity }
        whenever(mesh.myPeerID).thenReturn("1111222233334444")
        whenever(mesh.getPeerNicknames()).thenReturn(mapOf(peerID to "Léa"))
        ContactDirectory.initialize(app) { mesh }
        MessageRouter.disableSchedulerForTesting = true
        MessageRouter.resetForTesting()
        router = MessageRouter.getInstance(app, mesh)
        MessageRouter::class.java.getDeclaredField("nostr").apply { isAccessible = true }.set(router, nostr)
        router.clock = { now }
        router.onMessageExpired = { failed.add(it) }
    }

    @After
    fun tearDown() {
        favorites.clearAllFavorites()
        MessageRouter.resetForTesting()
        MessageRouter.disableSchedulerForTesting = false
        ContactDirectory.identityManagerProvider = { SecureIdentityStateManager(it) }
    }

    private fun peer(connected: Boolean, session: Boolean) {
        whenever(mesh.getPeerInfo(peerID)).thenReturn(
            PeerInfo(
                id = peerID,
                nickname = "Léa",
                isConnected = connected,
                isDirectConnection = true,
                noisePublicKey = key,
                signingPublicKey = ByteArray(32) { 0x0A },
                isVerifiedNickname = false,
                lastSeen = 0L
            )
        )
        whenever(mesh.hasEstablishedSession(peerID)).thenReturn(session)
    }

    private fun write() = router.sendPrivate("hello", conversationID, "Léa", "msg-1")

    private fun byMesh(count: Int) = verify(mesh, times(count)).sendPrivateMessage("hello", peerID, "Léa", "msg-1")

    private fun byNostr(count: Int) = verify(nostr, times(count)).sendPrivateMessage(any(), any(), any(), any())

    @Test
    fun `a message written while a favorite is away is sent by the mesh when they come near`() {
        assertEquals(MessageRouter.RouteResult.NOSTR, write())
        byNostr(1)
        now += 3_600_000
        router.tickOutbox()
        byMesh(0)
        peer(connected = true, session = false)
        router.onPeersUpdated(listOf(peerID))
        verify(mesh).initiateNoiseHandshake(peerID)
        peer(connected = true, session = true)
        router.onSessionEstablished(peerID)
        byMesh(1)
        router.acknowledgeMeshDelivery(peerID, "msg-1")
        now += 600_000
        router.tickOutbox()
        byMesh(1)
        // The Internet copy left once, whatever the number of passes.
        byNostr(1)
    }

    @Test
    fun `a favorite in range without a session gets a handshake, tried again until it opens`() {
        peer(connected = true, session = false)
        assertEquals(MessageRouter.RouteResult.NOSTR, write())
        verify(mesh, times(1)).initiateNoiseHandshake(peerID)
        now += 6_000
        router.tickOutbox()
        verify(mesh, times(2)).initiateNoiseHandshake(peerID)
    }

    @Test
    fun `a message received over the Internet is not sent again by the mesh`() {
        write()
        router.acknowledgeNostrDelivery(conversationID, "msg-1")
        peer(connected = true, session = true)
        router.onSessionEstablished(peerID)
        verify(mesh, never()).sendPrivateMessage(any(), any(), any(), any())
    }

    @Test
    fun `a receipt from someone else changes nothing`() {
        write()
        val other = ContactIdentityResolver.contactConversationIdForNoiseKey(ByteArray(32) { 0x2D })
        router.acknowledgeNostrDelivery(other, "msg-1")
        router.acknowledgeNostrDelivery(conversationID, "msg-2")
        peer(connected = true, session = true)
        router.onSessionEstablished(peerID)
        byMesh(1)
    }

    @Test
    fun `the end of the wait for the mesh is not shown as a failure`() {
        write()
        now += 86_400_001L
        router.tickOutbox()
        assertEquals(emptyList<String>(), failed)
        peer(connected = true, session = true)
        router.onSessionEstablished(peerID)
        byMesh(0)
    }

    @Test
    fun `the scheduler slows down while it only waits for someone to come`() {
        write()
        assertEquals(60_000L, router.tickDelayMs())
        peer(connected = true, session = false)
        router.onPeersUpdated(listOf(peerID))
        assertEquals(2_000L, router.tickDelayMs())
    }
}
