package com.bitchat.android.brand

import android.app.Application
import android.content.ComponentName
import android.content.Context
import android.os.Looper
import androidx.activity.ComponentActivity
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.size
import androidx.compose.foundation.layout.width
import androidx.compose.runtime.Composable
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.setValue
import androidx.compose.runtime.snapshots.Snapshot
import androidx.compose.ui.Modifier
import androidx.compose.ui.platform.testTag
import androidx.compose.ui.test.getUnclippedBoundsInRoot
import androidx.compose.ui.test.junit4.createComposeRule
import androidx.compose.ui.test.onNodeWithTag
import androidx.compose.ui.unit.dp
import com.bitchat.android.identity.SecureIdentityStateManager
import com.bitchat.android.mesh.BluetoothMeshService
import com.bitchat.android.mesh.MeshService
import com.bitchat.android.mesh.PreparedPrivateMediaTransfer
import com.bitchat.android.mesh.PrivateMediaPreparation
import com.bitchat.android.mesh.PrivateMediaWireMode
import com.bitchat.android.model.BitchatMessage
import com.bitchat.android.model.BitchatMessageType
import com.bitchat.android.model.DeliveryStatus
import com.bitchat.android.services.AppStateStore
import com.bitchat.android.services.ConversationRepository
import com.bitchat.android.services.InMemoryConversationStorageCipher
import com.bitchat.android.services.SeenMessageStore
import com.bitchat.android.ui.ChatViewModel
import com.bitchat.android.ui.NotificationManager
import java.io.File
import java.time.Duration
import java.util.Date
import java.util.UUID
import kotlinx.coroutines.Dispatchers
import org.junit.After
import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertTrue
import org.junit.Before
import org.junit.Rule
import org.junit.Test
import org.junit.rules.ExternalResource
import org.junit.rules.RuleChain
import org.junit.runner.RunWith
import org.mockito.MockedConstruction
import org.mockito.Mockito
import org.mockito.kotlin.any
import org.mockito.kotlin.anyOrNull
import org.mockito.kotlin.eq
import org.mockito.kotlin.mock
import org.mockito.kotlin.never
import org.mockito.kotlin.verify
import org.mockito.kotlin.whenever
import org.robolectric.RobolectricTestRunner
import org.robolectric.RuntimeEnvironment
import org.robolectric.Shadows.shadowOf
import org.robolectric.annotation.Config

/** The words that follow a photo, and the messages sent again after a failure. */
@RunWith(RobolectricTestRunner::class)
@Config(sdk = [35], application = Application::class)
class BrandOutgoingTest {
    private val compose = createComposeRule()

    // Robolectric does not know the host activity the compose rule launches: register it first.
    @get:Rule
    val rules: RuleChain = RuleChain
        .outerRule(object : ExternalResource() {
            override fun before() {
                val app = RuntimeEnvironment.getApplication()
                shadowOf(app.packageManager)
                    .addActivityIfNotPresent(ComponentName(app, ComponentActivity::class.java))
            }
        })
        .around(compose)

    private val application: Application = RuntimeEnvironment.getApplication()
    private val peerID = "1111111111111111"
    private val databaseName = "outgoing-${UUID.randomUUID()}.db"
    private val photo = File(application.filesDir, "photo-${UUID.randomUUID()}.jpg")
    private val mesh = mock<MeshService>()
    private lateinit var viewModel: ChatViewModel
    private lateinit var repository: ConversationRepository
    // Same stand-ins as bitchat's PrivateChatSheetSendRobolectricTest: no keystore, no resources.
    private lateinit var identity: MockedConstruction<SecureIdentityStateManager>
    private lateinit var notifications: MockedConstruction<NotificationManager>

    @Before
    fun setUp() {
        AppStateStore.clear()
        photo.writeBytes(byteArrayOf(1, 2, 3))
        whenever(mesh.myPeerID).thenReturn("aaaaaaaaaaaaaaaa")
        whenever(mesh.getPeerNicknames()).thenReturn(mapOf(peerID to "ana"))
        identity = Mockito.mockConstruction(SecureIdentityStateManager::class.java)
        notifications = Mockito.mockConstruction(NotificationManager::class.java)
        // JVM tests do not package string resources: every text is the same here.
        BrandText.init(Mockito.mock(Context::class.java) { call ->
            when (call.method.returnType) {
                String::class.java -> "text"
                Context::class.java -> call.mock
                else -> null
            }
        })
        SeenMessageStore.getInstance(application)
        viewModel = ChatViewModel(application, mock<BluetoothMeshService>(), mesh)
        repository = ConversationRepository(
            context = application,
            dispatcher = Dispatchers.Unconfined,
            databaseName = databaseName,
            storageCipher = InMemoryConversationStorageCipher(),
        )
        AppStateStore.setConversationRepositoryForTest(repository)
    }

    @After
    fun tearDown() {
        AppStateStore.setConversationRepositoryForTest(null)
        repository.closeForTest()
        application.deleteDatabase(databaseName)
        notifications.close()
        identity.close()
        photo.delete()
        AppStateStore.clear()
    }

    private val path get() = photo.absolutePath
    private fun to(peer: String?) = BrandOutgoing(viewModel, peer, null, "ana")
    private fun chat() = viewModel.privateChats.value.values.flatten().filter { it.sender != "system" }.distinctBy { it.id }
    private fun room() = viewModel.messages.value.filter { it.sender != "system" }

    /** Whether the other phone takes files from now on. */
    private fun reachable(yes: Boolean) {
        whenever(mesh.prepareFilePrivate(eq(peerID), any(), any(), any())).thenAnswer { call ->
            if (yes) {
                PrivateMediaPreparation.Ready(
                    PreparedPrivateMediaTransfer(call.getArgument(2), PrivateMediaWireMode.ENCRYPTED_NOISE_0X20) { true }
                )
            } else {
                PrivateMediaPreparation.Rejected("No local transport is available for this peer")
            }
        }
    }

    private fun until(condition: () -> Boolean) = compose.waitUntil(8_000) {
        shadowOf(Looper.getMainLooper()).idleFor(Duration.ofMillis(100))
        condition()
    }

    private fun settle() {
        repeat(5) {
            Thread.sleep(50)
            shadowOf(Looper.getMainLooper()).idleFor(Duration.ofMillis(100))
        }
        compose.waitForIdle()
    }

    private fun failedText(content: String = "bonjour"): BitchatMessage {
        val message = BitchatMessage(
            sender = viewModel.nickname.value, content = content, timestamp = Date(1_000), isPrivate = true,
            senderPeerID = "aaaaaaaaaaaaaaaa", deliveryStatus = DeliveryStatus.Failed("no route"),
        )
        AppStateStore.addPrivateMessage(peerID, message)
        until { chat().any { it.id == message.id } }
        return message
    }

    private fun failedPhoto(): BitchatMessage {
        reachable(false)
        viewModel.sendImageNote(peerID, null, path)
        until { chat().any { it.content == path } }
        return chat().single()
    }

    @Test
    fun `the words wait for the photo and follow it`() {
        reachable(true)
        to(peerID).sendTextAfter(path, " le lac ")
        settle()
        assertTrue("nothing before the photo", chat().isEmpty())

        viewModel.sendImageNote(peerID, null, path)
        until { chat().size == 2 }

        assertEquals(listOf(path, "le lac"), chat().map { it.content })
    }

    @Test
    fun `in private the words go even when the photo did not`() {
        to(peerID).sendTextAfter(path, "le lac")
        reachable(false)
        viewModel.sendImageNote(peerID, null, path)
        until { chat().size == 2 }

        assertTrue(chat().first { it.content == path }.deliveryStatus is DeliveryStatus.Failed)
        assertTrue(chat().any { it.content == "le lac" })
    }

    @Test
    fun `in a room the words follow the photo as a message of their own`() {
        viewModel.sendImageNote(null, null, path)
        to(null).sendTextAfter(path, "/w")
        until { room().size == 2 }

        assertEquals(listOf(path, " /w"), room().map { it.content })
        verify(mesh).sendMessage(eq(" /w"), any(), anyOrNull())
    }

    @Test
    fun `no words, no message`() {
        viewModel.sendImageNote(null, null, path)
        to(null).sendTextAfter(path, "   ")
        until { room().size == 1 }
        settle()

        assertEquals(1, room().size)
        verify(mesh, never()).sendMessage(any(), any(), anyOrNull())
    }

    @Test
    fun `a refused photo keeps a bubble instead of a line in English`() {
        val failed = failedPhoto()

        assertEquals(BitchatMessageType.Image, failed.type)
        val reason = (failed.deliveryStatus as DeliveryStatus.Failed).reason
        assertEquals(BrandSendFailure.UNANSWERED, BrandSendFailure.of(failed.type, reason))
        assertTrue(viewModel.privateChats.value.values.flatten().none { it.sender == "system" })
    }

    @Test
    fun `a photo refused again keeps one bubble`() {
        val failed = failedPhoto()

        to(peerID).resend(failed)
        assertTrue(BrandSends.isResending(failed.id))
        until { !BrandSends.isResending(failed.id) }
        settle()

        assertEquals(listOf(failed.id), chat().map { it.id })
    }

    @Test
    fun `a photo sent again takes the place of the failed one`() {
        val failed = failedPhoto()
        reachable(true)

        to(peerID).resend(failed)
        until { chat().none { it.id == failed.id } }

        assertEquals(listOf(path), chat().map { it.content })
        assertFalse(chat().single().deliveryStatus is DeliveryStatus.Failed)
        assertTrue("the file stays", photo.exists())
    }

    @Test
    fun `a text sent again takes the place of the failed one`() {
        val failed = failedText()

        to(peerID).resend(failed)
        until { chat().none { it.id == failed.id } }

        assertEquals(listOf("bonjour"), chat().map { it.content })
    }

    @Test
    fun `only what failed can be sent again`() {
        val failed = failedText()
        assertTrue(to(peerID).canResend(failed))
        assertFalse(to(peerID).canResend(failed.copy(deliveryStatus = DeliveryStatus.Sent)))
        assertFalse("a room's text has no failure", to(null).canResend(failed))
    }

    @Test
    fun `the button sits on the left of my bubble, which leaves it room`() {
        var failed by mutableStateOf(true)
        val button: @Composable () -> Unit = { Box(Modifier.size(44.dp).testTag("button")) }
        compose.setContent {
            Box(Modifier.width(300.dp)) {
                BrandBubbleRow(isSelf = true, Modifier.testTag("bubble"), button.takeIf { failed }) { Box(Modifier.size(400.dp, 80.dp)) }
            }
        }
        val bubble = compose.onNodeWithTag("bubble").getUnclippedBoundsInRoot()
        val beside = compose.onNodeWithTag("button").getUnclippedBoundsInRoot()
        assertEquals(300f, bubble.right.value, 1f)
        assertEquals(8f, (bubble.left - beside.right).value, 1f)
        assertEquals(0f, beside.left.value, 1f)
        assertEquals((bubble.top + bubble.bottom).value, (beside.top + beside.bottom).value, 1f)

        // Robolectric can lose the automatic notification once another class has drawn.
        compose.runOnIdle {
            failed = false
            Snapshot.sendApplyNotifications()
        }
        compose.waitForIdle()
        assertEquals(0f, compose.onNodeWithTag("bubble").getUnclippedBoundsInRoot().left.value, 1f)
    }

    @Test
    fun `each refusal says its reason`() {
        fun of(reason: String) = BrandSendFailure.of(BitchatMessageType.Image, reason)
        assertEquals(BrandSendFailure.UNANSWERED, of("Private media was not sent because this conversation has no active mesh route."))
        assertEquals(BrandSendFailure.UNANSWERED, of("Private media was not sent because secure session setup timed out."))
        assertEquals(BrandSendFailure.UNANSWERED, of("Private media was not sent: Wi-Fi Aware transport is unavailable"))
        assertEquals(BrandSendFailure.FULL, of("Private media was not sent because another secure media send is still pending."))
        assertEquals(BrandSendFailure.OUTDATED, of("Encrypted private media was previously pinned, but this session proved no support; send blocked"))
        assertEquals(BrandSendFailure.TOO_LARGE, of("File exceeds the private-media v1 limit of 256 final mesh fragments"))
        assertEquals(BrandSendFailure.DECLINED, of(BrandSendFailure.DECLINED_REASON))
        assertEquals(BrandSendFailure.ENCRYPTION, of("The authenticated Noise session could not encrypt this file"))
        assertEquals(BrandSendFailure.UNPREPARED, of("Could not sign the legacy private-media packet; nothing was sent"))
        assertEquals(BrandSendFailure.INTERRUPTED, of("transfer could not be sent"))
        assertEquals(BrandSendFailure.PLAIN, BrandSendFailure.of(BitchatMessageType.Message, "no active mesh route"))
    }
}
