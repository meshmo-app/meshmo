package com.bitchat.android.brand

import android.content.Context
import android.os.Build
import androidx.test.core.app.ApplicationProvider
import com.bitchat.android.services.AppStateStore
import com.bitchat.android.services.ConversationRepository
import com.bitchat.android.services.InMemoryConversationStorageCipher
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.runBlocking
import org.junit.After
import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertNull
import org.junit.Assert.assertTrue
import org.junit.Before
import org.junit.Test
import org.junit.runner.RunWith
import org.mockito.Mockito
import org.robolectric.RobolectricTestRunner
import org.robolectric.annotation.Config
import java.util.UUID

/** Private messages by antenna from people who are not in my contacts. */
@RunWith(RobolectricTestRunner::class)
@Config(sdk = [Build.VERSION_CODES.P], manifest = Config.NONE)
class MeshmoRequestsTest {
    private val context: Context = ApplicationProvider.getApplicationContext()
    private val store = MeshmoLxmfStore(context.getSharedPreferences("meshmo-requests-test", Context.MODE_PRIVATE))
    private val publicKey =
        "8f40c5adb68f25624ae5b214ea767a6ec94d829d3d7b5e1ad1ba6f3e2138285f" +
            "29acbae141bccaf0b22e1a94d34d0bc7361e526d0bfe12c89794bc9322966dd7"
    private val address = "fae321c442e3c9bdcd7a3e79d850e03c"
    private val conversation = MeshmoLxmfLinkRules.LXMF_CONTACT_PREFIX + address
    private val callback = MeshmoLxmf.Callback(context)
    private val poster = BrandNotifications.requestPoster
    private val isInBackground = BrandNotifications.isInBackground
    private val databaseName = "requests-${UUID.randomUUID()}.db"
    private lateinit var repository: ConversationRepository
    private var notified = 0
    private val delivered = mutableListOf<MeshmoLxmf.Incoming>()

    @Before
    fun setUp() {
        store.clear()
        AppStateStore.clear()
        repository = ConversationRepository(
            context = context,
            dispatcher = Dispatchers.Unconfined,
            databaseName = databaseName,
            storageCipher = InMemoryConversationStorageCipher(),
        )
        AppStateStore.setConversationRepositoryForTest(repository)
        // JVM tests do not package string resources: every text is the same here.
        BrandText.init(Mockito.mock(Context::class.java) { call ->
            when (call.method.returnType) {
                String::class.java -> "text"
                Context::class.java -> call.mock
                else -> null
            }
        })
        MeshmoLxmf.store = store
        MeshmoLxmf.links = null
        MeshmoLxmf.links(context)
        MeshmoRequests.forget()
        MeshmoLxmf.setReceiver { delivered += it; true }
        BrandNotifications.requestPoster = { notified++ }
        BrandNotifications.isInBackground = { true }
    }

    @After
    fun tearDown() {
        BrandNotifications.requestPoster = poster
        BrandNotifications.isInBackground = isInBackground
        MeshmoLxmf.setReceiver(null)
        MeshmoRequests.forget()
        MeshmoLxmf.store = null
        MeshmoLxmf.links = null
        store.clear()
        BrandAliases.wipe(context)
        AppStateStore.setConversationRepositoryForTest(null)
        repository.closeForTest()
        context.deleteDatabase(databaseName)
        AppStateStore.clear()
    }

    private fun message(id: String, timeMs: Long = 1L, text: String = "salut") = MeshmoRequest.Message(id, text, timeMs)

    private fun request(index: Int, name: String? = null) =
        MeshmoRequest("%032x".format(index), publicKey, name, listOf(message("m$index", index.toLong())))

    private val waiting get() = MeshmoRequests.all.value

    @Test
    fun `only a linked address heard over the antenna network is reported`() {
        val heard = mutableListOf<String>()
        val listener = MeshmoLxmf.onReachable
        MeshmoLxmf.onReachable = { heard += it }
        try {
            callback.reachable(address)
            assertTrue(heard.isEmpty())
            assertTrue(MeshmoLxmf.links(context).bindScanned(address))
            callback.reachable(address)
        } finally {
            MeshmoLxmf.onReachable = listener
        }
        assertEquals(listOf(conversation), heard)
    }

    // Rules

    @Test
    fun `messages of one person share a request, oldest first, and copies change nothing`() {
        var all = MeshmoRequestRules.add(emptyList(), address, publicKey, null, message("b", 2))
        all = MeshmoRequestRules.add(all, address, publicKey, "Camille", message("a", 1))
        assertEquals(listOf("a", "b"), all.single().messages.map { it.id })
        assertEquals("Camille", all.single().name)
        assertEquals(all, MeshmoRequestRules.add(all, address, publicKey, null, message("a", 1)))
        assertEquals(all, MeshmoRequestRules.add(all, address, publicKey, null, message("c", 3, text = "  ")))
        // The name stays when the room has forgotten it since.
        assertEquals("Camille", MeshmoRequestRules.add(all, address, publicKey, null, message("c", 3)).single().name)
    }

    @Test
    fun `a new message makes the request new again`() {
        val seen = listOf(request(1).copy(seen = true))
        assertFalse(MeshmoRequestRules.add(seen, request(1).address, publicKey, null, message("x", 9)).single().seen)
    }

    @Test
    fun `strangers are limited, those never heard in the room leave first`() {
        val named = request(1, name = "Camille")
        val full = MeshmoRequestRules.sorted(listOf(named) + (2..MeshmoRequestRules.MAX_REQUESTS).map { request(it) })
        val next = MeshmoRequestRules.add(full, address, publicKey, null, message("new", 0))
        assertEquals(MeshmoRequestRules.MAX_REQUESTS, next.size)
        assertTrue(named in next)
        assertFalse(request(2) in next)
        // The one that just came is kept, however old its date.
        assertTrue(next.any { it.address == address })
    }

    @Test
    fun `messages and their length are limited`() {
        var all = emptyList<MeshmoRequest>()
        repeat(MeshmoRequestRules.MAX_MESSAGES + 3) { all = MeshmoRequestRules.add(all, address, publicKey, null, message("m$it", it.toLong())) }
        assertEquals(MeshmoRequestRules.MAX_MESSAGES, all.single().messages.size)
        assertEquals("m3", all.single().messages.first().id)

        val long = MeshmoRequestRules.add(emptyList(), address, publicKey, null, message("l", text = "📡".repeat(1000))).single().messages.single()
        assertEquals("📡".repeat(MeshmoRequestRules.MAX_TEXT_BYTES / 4), long.text)
    }

    @Test
    fun `a request reads back as it was written`() {
        val named = request(1, name = "Léa « 1 »").copy(seen = true)
        val unnamed = request(2)
        assertEquals(named, MeshmoRequestRules.decode(named.address, MeshmoRequestRules.encode(named)))
        assertEquals(unnamed, MeshmoRequestRules.decode(unnamed.address, MeshmoRequestRules.encode(unnamed)))
        assertNull(MeshmoRequestRules.decode(address, "{"))
        assertNull(MeshmoRequestRules.decode("not-an-address", MeshmoRequestRules.encode(unnamed)))
    }

    // Reception

    @Test
    fun `a stranger's message waits as a request, stored, with one notification`() {
        callback.received(address, "id-1", "salut", 10L, publicKey)
        callback.received(address, "id-2", "tu es là ?", 11L, publicKey)
        callback.received(address, "id-2", "tu es là ?", 11L, publicKey)

        assertEquals(listOf("salut", "tu es là ?"), waiting.single().messages.map { it.text })
        assertEquals(waiting.single(), MeshmoRequestRules.decode(address, store.requests().getValue(address)))
        assertEquals(1, notified)
        assertTrue(delivered.isEmpty())
        assertTrue(AppStateStore.privateMessages.value.isEmpty())
    }

    @Test
    fun `without the key behind the address nothing is kept`() {
        callback.received(address, "id-1", "salut", 10L, "")
        callback.received("ab".repeat(16), "id-2", "salut", 10L, publicKey)
        assertTrue(waiting.isEmpty())
        assertEquals(0, notified)
    }

    @Test
    fun `nothing is shown on top of the open app`() {
        BrandNotifications.isInBackground = { false }
        callback.received(address, "id-1", "salut", 10L, publicKey)
        assertEquals(1, waiting.size)
        assertEquals(0, notified)
    }

    @Test
    fun `a blocked person asks nothing, and blocking drops their request`() {
        callback.received(address, "id-1", "salut", 10L, publicKey)
        assertTrue(MeshmoLxmf.blockAddress(context, address))
        try {
            assertTrue(waiting.isEmpty())
            assertTrue(store.requests().isEmpty())
            callback.received(address, "id-2", "salut", 11L, publicKey)
            assertTrue(waiting.isEmpty())
        } finally {
            MeshmoLxmf.unblockAddress(context, address)
        }
    }

    @Test
    fun `scanning their code moves what they wrote to the conversation`() {
        callback.received(address, "id-1", "salut", 10L, publicKey)
        val scanned = MeshmoLxmfAddress(MeshmoLxmfAddressCodec.unhex(address), MeshmoLxmfAddressCodec.unhex(publicKey))
        assertEquals(MeshmoLxmf.Scan.Open(conversation), MeshmoLxmf.acceptScanned(context, scanned))
        assertEquals(listOf(MeshmoLxmf.Incoming(conversation, "id-1", "salut", 10L)), delivered)
        assertTrue(waiting.isEmpty())
        assertEquals("fae3 21c4", BrandAliases.nameOf(conversation))
    }

    // Decision

    @Test
    fun `accepting opens a conversation with their messages, then the next ones reach it`() = runBlocking {
        callback.received(address, "id-1", "salut", 10L, publicKey)
        callback.received(address, "id-2", "tu es là ?", 11L, publicKey)

        assertEquals(conversation, MeshmoRequests.accept(context, waiting.single().copy(name = "Camille")))

        val lines = AppStateStore.privateMessages.value.getValue(conversation)
        assertEquals(listOf("salut", "tu es là ?"), lines.filter { it.sender != "system" }.map { it.content })
        assertEquals("system", lines.last().sender)
        assertEquals("Camille", BrandAliases.nameOf(conversation))
        assertEquals("Camille", MeshmoLxmf.conversationName(conversation))
        assertTrue(waiting.isEmpty())
        assertTrue(store.requests().isEmpty())

        callback.received(address, "id-3", "super", 12L, publicKey)
        assertEquals("super", delivered.single().text)
        assertTrue(waiting.isEmpty())
    }

    @Test
    fun `a request that could not be stored in a conversation stays`() = runBlocking {
        callback.received(address, "id-1", "salut", 10L, publicKey)
        AppStateStore.setConversationRepositoryForTest(null)
        assertNull(MeshmoRequests.accept(context, waiting.single()))
        assertEquals(1, waiting.size)
        assertEquals(1, store.requests().size)
    }

    @Test
    fun `a deleted request is forgotten and the person may write again`() = runBlocking {
        callback.received(address, "id-1", "salut", 10L, publicKey)
        MeshmoRequests.delete(context, waiting.single())
        assertTrue(waiting.isEmpty())
        assertTrue(store.requests().isEmpty())
        assertFalse(MeshmoLxmf.isBlocked(context, address))
        callback.received(address, "id-2", "encore", 11L, publicKey)
        assertEquals(listOf("encore"), waiting.single().messages.map { it.text })
    }

    @Test
    fun `erasing everything forgets the requests`() = runBlocking {
        callback.received(address, "id-1", "salut", 10L, publicKey)
        MeshmoLxmf.forgetAll(context)
        assertTrue(waiting.isEmpty())
        assertTrue(store.requests().isEmpty())
    }
}
