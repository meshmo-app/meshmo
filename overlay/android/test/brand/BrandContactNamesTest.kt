package com.bitchat.android.brand

import android.app.Application
import android.content.Context
import android.os.Build
import com.bitchat.android.favorites.FavoritesPersistenceService
import com.bitchat.android.identity.SecureIdentityStateManager
import com.bitchat.android.mesh.BluetoothMeshService
import com.bitchat.android.mesh.MeshService
import com.bitchat.android.model.BitchatMessage
import com.bitchat.android.services.AppStateStore
import com.bitchat.android.services.ContactIdentityResolver
import com.bitchat.android.services.ConversationRepository
import com.bitchat.android.services.InMemoryConversationStorageCipher
import com.bitchat.android.services.SeenMessageStore
import com.bitchat.android.ui.ChatViewModel
import com.bitchat.android.ui.NotificationManager
import java.util.Date
import java.util.UUID
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.ExperimentalCoroutinesApi
import kotlinx.coroutines.test.StandardTestDispatcher
import kotlinx.coroutines.test.resetMain
import kotlinx.coroutines.test.setMain
import org.junit.After
import org.junit.Assert.assertEquals
import org.junit.Assert.assertNull
import org.junit.Before
import org.junit.Test
import org.junit.runner.RunWith
import org.mockito.MockedConstruction
import org.mockito.Mockito
import org.mockito.kotlin.any
import org.mockito.kotlin.mock
import org.mockito.kotlin.whenever
import org.robolectric.RobolectricTestRunner
import org.robolectric.RuntimeEnvironment
import org.robolectric.annotation.Config

/** Tapping the star of someone out of range keeps the name the conversation shows (patch 0051). */
@RunWith(RobolectricTestRunner::class)
@Config(sdk = [Build.VERSION_CODES.P], manifest = Config.NONE)
@OptIn(ExperimentalCoroutinesApi::class)
class BrandContactNamesTest {
    private val application: Application = RuntimeEnvironment.getApplication()
    private val myPeerID = "aaaaaaaaaaaaaaaa"
    private val key = ByteArray(32) { 0x51 }
    private val fingerprint = ContactIdentityResolver.fingerprintHex(key)
    private val conversationID = ContactIdentityResolver.contactConversationIdForNoiseKey(key)
    private val favorites get() = FavoritesPersistenceService.shared
    private val databaseName = "contact-names-${UUID.randomUUID()}.db"
    private lateinit var viewModel: ChatViewModel
    private lateinit var repository: ConversationRepository
    private lateinit var identityConstruction: MockedConstruction<SecureIdentityStateManager>
    private lateinit var notificationConstruction: MockedConstruction<NotificationManager>

    @Before
    fun setUp() {
        Dispatchers.setMain(StandardTestDispatcher())
        AppStateStore.clear()
        val mesh: MeshService = mock()
        whenever(mesh.myPeerID).thenReturn(myPeerID)
        whenever(mesh.getPeerNicknames()).thenReturn(emptyMap())
        // The real store needs the AndroidKeyStore.
        identityConstruction = Mockito.mockConstruction(SecureIdentityStateManager::class.java) { store, _ ->
            whenever(store.generateFingerprint(any())).thenAnswer {
                ContactIdentityResolver.fingerprintHex(it.getArgument(0))
            }
        }
        notificationConstruction = Mockito.mockConstruction(NotificationManager::class.java)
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
        AppStateStore.setNickname("Moi")
        repository = ConversationRepository(
            context = application,
            dispatcher = Dispatchers.Unconfined,
            databaseName = databaseName,
            storageCipher = InMemoryConversationStorageCipher(),
        )
        AppStateStore.setConversationRepositoryForTest(repository)
        FavoritesPersistenceService.initialize(application)
        favorites.clearAllFavorites()
    }

    @After
    fun tearDown() {
        favorites.clearAllFavorites()
        BrandAliases.wipe(application)
        AppStateStore.setConversationRepositoryForTest(null)
        repository.closeForTest()
        application.deleteDatabase(databaseName)
        notificationConstruction.close()
        identityConstruction.close()
        AppStateStore.setNickname("")
        AppStateStore.clear()
        Dispatchers.resetMain()
    }

    private fun receive(sender: String, senderPeerID: String) = AppStateStore.addPrivateMessage(
        conversationID,
        BitchatMessage(sender = sender, content = "…", timestamp = Date(), isPrivate = true, senderPeerID = senderPeerID),
    )

    private fun savedName() = favorites.getFavoriteStatus(key)?.peerNickname

    @Test
    fun `starring someone who starred me first keeps their name`() {
        // bitchat creates the relationship without a name.
        favorites.updatePeerFavoritedUs(key, true)
        receive("Léa", ContactIdentityResolver.peerIdForNoiseKey(key))
        receive("Moi", myPeerID)
        viewModel.toggleFavorite(conversationID)
        assertEquals("Léa", savedName())
    }

    @Test
    fun `starring by the full key keeps their name`() {
        receive("Léa", ContactIdentityResolver.peerIdForNoiseKey(key))
        viewModel.toggleFavorite(ContactIdentityResolver.noiseKeyHex(key))
        assertEquals("Léa", savedName())
    }

    @Test
    fun `an ID is never saved as a name`() {
        favorites.updatePeerFavoritedUs(key, true)
        viewModel.toggleFavorite(conversationID)
        assertEquals("Unknown", savedName())
    }

    @Test
    fun `an alias stays through the star`() {
        favorites.updatePeerFavoritedUs(key, true)
        BrandAliases.set(application, fingerprint, "Tonton")
        fun alias() = BrandAliases.of(viewModel, conversationID, BrandAliases.aliases.value)
        assertEquals("Tonton", alias())
        viewModel.toggleFavorite(conversationID)
        assertEquals("Tonton", alias())
    }

    @Test
    fun `a favorite saved under an ID gets its name back and stays a favorite`() {
        favorites.updateFavoriteStatus(key, conversationID, isFavorite = true)
        val other = ByteArray(32) { 0x52 }
        favorites.updateFavoriteStatus(other, "Sami", isFavorite = true)
        receive("Léa", ContactIdentityResolver.peerIdForNoiseKey(key))
        BrandContactNames.repairSaved()
        assertEquals("Léa", savedName())
        assertEquals(true, favorites.getFavoriteStatus(key)?.isFavorite)
        assertEquals("Sami", favorites.getFavoriteStatus(other)?.peerNickname)
    }

    @Test
    fun `only this contact's hex IDs are placeholders`() {
        val full = ContactIdentityResolver.noiseKeyHex(key)
        val short = ContactIdentityResolver.peerIdForNoiseKey(key)
        for (id in listOf(full, short, fingerprint, conversationID)) {
            assertEquals("Unknown", BrandContactNames.toSave(" ${id.uppercase()} ", key))
        }
        for (name in listOf("deadbeef", "ab".repeat(8), "cd".repeat(32), "anon1234")) {
            assertEquals(name, BrandContactNames.toSave(" $name ", key))
        }
    }

    @Test
    fun `repair keeps a real hex nickname`() {
        val nickname = "ab".repeat(8)
        favorites.updateFavoriteStatus(key, nickname, isFavorite = true)
        receive("Léa", ContactIdentityResolver.peerIdForNoiseKey(key))
        BrandContactNames.repairSaved()
        assertEquals(nickname, savedName())
    }

    @Test
    fun `labels and IDs are not names`() {
        listOf(null, "", " ", "Unknown", "unknown", "anon#12ab", "nostr_12ab", conversationID)
            .forEach { assertNull(it, BrandContactNames.usable(it, key)) }
        listOf("Léa", "anon1234", "contact_lea", "deadbeef").forEach { assertEquals(it, BrandContactNames.usable(it, key)) }
    }
}
