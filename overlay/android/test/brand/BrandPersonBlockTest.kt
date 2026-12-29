package com.bitchat.android.brand

import android.app.Application
import android.content.ComponentName
import android.content.Context
import androidx.activity.ComponentActivity
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.setValue
import androidx.compose.runtime.snapshots.Snapshot
import androidx.compose.ui.test.junit4.createComposeRule
import com.bitchat.android.identity.SecureIdentityStateManager
import com.bitchat.android.mesh.BluetoothMeshService
import com.bitchat.android.mesh.MeshService
import com.bitchat.android.mesh.PeerFingerprintManager
import com.bitchat.android.model.BitchatMessage
import com.bitchat.android.services.AppStateStore
import com.bitchat.android.services.ConversationRepository
import com.bitchat.android.services.InMemoryConversationStorageCipher
import com.bitchat.android.services.SeenMessageStore
import com.bitchat.android.ui.ChatViewModel
import com.bitchat.android.ui.DataManager
import com.bitchat.android.ui.NotificationManager
import java.util.Date
import java.util.UUID
import kotlinx.coroutines.Dispatchers
import org.junit.After
import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertNull
import org.junit.Assert.assertTrue
import org.junit.Before
import org.junit.Rule
import org.junit.Test
import org.junit.rules.ExternalResource
import org.junit.rules.RuleChain
import org.junit.runner.RunWith
import org.mockito.MockedConstruction
import org.mockito.Mockito
import org.mockito.kotlin.mock
import org.mockito.kotlin.whenever
import org.robolectric.RobolectricTestRunner
import org.robolectric.RuntimeEnvironment
import org.robolectric.Shadows.shadowOf
import org.robolectric.annotation.Config

/** The conversation with a blocked person opens to be read, and starts again once unblocked. */
@RunWith(RobolectricTestRunner::class)
@Config(sdk = [35], application = Application::class)
class BrandPersonBlockTest {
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
    private val fingerprint = "synthetic-blocked-fingerprint"
    private val databaseName = "blocked-chat-${UUID.randomUUID()}.db"
    private lateinit var viewModel: ChatViewModel
    private lateinit var repository: ConversationRepository
    // Same stand-ins as bitchat's PrivateChatSheetSendRobolectricTest: no keystore, no resources.
    private lateinit var identity: MockedConstruction<SecureIdentityStateManager>
    private lateinit var notifications: MockedConstruction<NotificationManager>
    private var blocked = false
    private var shown by mutableStateOf(true)

    @Before
    fun setUp() {
        AppStateStore.clear()
        val mesh = mock<MeshService>()
        whenever(mesh.myPeerID).thenReturn("aaaaaaaaaaaaaaaa")
        whenever(mesh.getPeerNicknames()).thenReturn(emptyMap())
        DataManager(application).addBlockedUser(fingerprint)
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
        PeerFingerprintManager.getInstance().updatePeerIDMapping(null, peerID, fingerprint)
    }

    @After
    fun tearDown() {
        AppStateStore.setConversationRepositoryForTest(null)
        repository.closeForTest()
        application.deleteDatabase(databaseName)
        notifications.close()
        identity.close()
        PeerFingerprintManager.getInstance().clearAllFingerprints()
        DataManager(application).removeBlockedUser(fingerprint)
        AppStateStore.clear()
    }

    private fun open() {
        viewModel.showPrivateChatSheet(peerID)
        compose.setContent {
            if (shown) {
                blocked = rememberBrandPersonBlocked(peerID, viewModel)
                BrandStartPrivateChat(peerID, blocked, viewModel)
            }
        }
        compose.waitForIdle()
    }

    @Test
    fun `a blocked person's chat stays open without starting`() {
        open()
        // Long enough for a refused start to have closed the sheet.
        Thread.sleep(300)
        compose.waitForIdle()

        assertTrue(blocked)
        assertEquals(peerID, viewModel.privateChatSheetPeer.value)
        assertNull(viewModel.selectedPrivateChatPeer.value)
        assertTrue("nothing written in the public room", viewModel.messages.value.none { it.sender == "system" })
    }

    @Test
    fun `unblocking from the chat lifts the block and starts it`() {
        open()

        compose.runOnIdle { BrandPersonBlock.unblock(viewModel, peerID) }
        compose.waitUntil(5_000) { viewModel.selectedPrivateChatPeer.value == peerID }

        assertFalse(blocked)
        assertFalse(viewModel.privateChatManager.isPeerBlocked(peerID))
        assertFalse("also lifted on disk", fingerprint in DataManager(application).apply { loadBlockedUsers() }.blockedUsers)
        assertEquals(peerID, viewModel.privateChatSheetPeer.value)
    }

    @Test
    fun `blocking while the chat is open shows it at once`() {
        DataManager(application).removeBlockedUser(fingerprint)
        viewModel.brandBlockLists.removeBlockedUser(fingerprint)
        open()
        compose.waitUntil(5_000) { viewModel.selectedPrivateChatPeer.value == peerID }
        assertFalse(blocked)

        compose.runOnIdle {
            viewModel.brandBlockLists.addBlockedUser(fingerprint)
            BrandPersonBlock.changed()
        }
        compose.waitForIdle()

        assertTrue(blocked)
        assertEquals(peerID, viewModel.privateChatSheetPeer.value)
    }

    @Test
    fun `closing a blocked chat keeps only its latest message in memory`() {
        repeat(3) { n ->
            AppStateStore.addPrivateMessage(
                peerID,
                BitchatMessage(id = "m$n", sender = "ana", content = "message $n", timestamp = Date(1_000L + n), senderPeerID = peerID, isPrivate = true),
            )
        }
        open()
        // Closed at once, maybe while the history is still loading.
        // Robolectric can lose the automatic notification once another class has drawn.
        compose.runOnIdle {
            shown = false
            Snapshot.sendApplyNotifications()
        }
        compose.waitUntil(5_000) { AppStateStore.privateMessages.value[peerID].orEmpty().size == 1 }
        Thread.sleep(300)
        compose.waitForIdle()

        assertEquals(listOf("message 2"), AppStateStore.privateMessages.value[peerID].orEmpty().map { it.content })
    }
}
