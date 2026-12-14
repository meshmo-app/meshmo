package com.bitchat.android.brand

import android.content.Context
import androidx.test.core.app.ApplicationProvider
import com.bitchat.android.ui.DataManager
import kotlinx.coroutines.runBlocking
import org.junit.After
import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertNull
import org.junit.Assert.assertTrue
import org.junit.Before
import org.junit.Test
import org.junit.runner.RunWith
import org.robolectric.RobolectricTestRunner

@RunWith(RobolectricTestRunner::class)
class BrandBlockedTest {
    private val fingerprint = "a1b2c3d4" + "0".repeat(56)
    private val areaKey = "ffee0011" + "1".repeat(56)
    private val roomKey = "ab".repeat(64)
    private val otherRoomKey = "cd".repeat(64)
    private val address = "0123456789abcdef0123456789abcdef"
    private lateinit var context: Context
    private lateinit var upstream: DataManager
    private lateinit var store: MeshmoLxmfStore

    /** Meshmo's lists on a plain store, blocking as [MeshmoLxmf] does: a room author with their address. */
    private class StoreBlocks(private val store: MeshmoLxmfStore) : BrandLxmfBlocks {
        override fun roomAuthors() = store.blockedRoomAuthors()
        override fun addresses() = store.blockedAddresses()
        override fun linked() = store.links().values.toSet()
        override fun addressOf(publicKey: String): String? =
            if (MeshmoRoomRules.isPublicKey(publicKey)) {
                MeshmoLxmfAddressCodec.hex(MeshmoLxmfAddressCodec.deliveryHash(MeshmoLxmfAddressCodec.unhex(publicKey)))
            } else null
        override fun blockRoomAuthor(publicKey: String, nickname: String) =
            store.blockRoomAuthor(publicKey, nickname) && store.blockAddress(addressOf(publicKey)!!)
        override fun unblockRoomAuthor(publicKey: String) =
            store.unblockRoomAuthor(publicKey) && store.unblockAddress(addressOf(publicKey)!!)
        override fun blockAddress(address: String) = store.blockAddress(address)
        override fun unblockAddress(address: String) = store.unblockAddress(address)
    }

    @Before
    fun setUp() {
        context = ApplicationProvider.getApplicationContext()
        upstream = DataManager(context)
        store = MeshmoLxmfStore(context.getSharedPreferences("meshmo-blocked-test", Context.MODE_PRIVATE))
        // Creates the preferences folder now: otherwise DataManager's background write and the
        // store's first commit can both try to create it, and the loser's commit fails.
        assertTrue(store.clear())
    }

    @After
    fun tearDown() {
        upstream.clearAllData()
        store.clear()
    }

    private fun people(names: Map<String, String> = emptyMap()) = BrandBlockedPeople(
        upstream = upstream,
        lxmf = StoreBlocks(store),
        bluetoothName = { names[it] },
        areaName = { names[it] },
        contactName = { names[it] },
    )

    private fun roomAddress(key: String) = StoreBlocks(store).addressOf(key)!!

    @Test
    fun `short key is the first 8 hex digits in 2 groups`() {
        assertEquals("a1b2 c3d4", BrandBlockedRules.shortKey(fingerprint))
        assertEquals("a1b2 c3d4", BrandBlockedRules.shortKey(fingerprint.uppercase()))
        assertEquals("ab", BrandBlockedRules.shortKey("ab"))
    }

    @Test
    fun `upstream placeholders are not names`() {
        assertNull(BrandBlockedRules.cleanName(null))
        assertNull(BrandBlockedRules.cleanName("  "))
        assertNull(BrandBlockedRules.cleanName("anon"))
        assertNull(BrandBlockedRules.cleanName("anon#1a2b"))
        assertNull(BrandBlockedRules.cleanName("Unknown"))
        assertEquals("Lou", BrandBlockedRules.cleanName(" Lou​ "))
        assertEquals("anonyme", BrandBlockedRules.cleanName("anonyme"))
    }

    @Test
    fun `a person without a name gets the fallback, with the address by antenna`() {
        val noName = "No name"
        val withAddress = { short: String -> "No name · $short" }
        val bluetooth = BrandBlockedEntry(BrandBlockedEntry.Kind.BLUETOOTH, fingerprint, null)
        val antenna = BrandBlockedEntry(BrandBlockedEntry.Kind.ANTENNA, address, null)
        val named = BrandBlockedEntry(BrandBlockedEntry.Kind.ANTENNA, address, "Lou")
        assertEquals("No name", BrandBlockedRules.title(bluetooth, noName, withAddress))
        assertEquals("No name · 0123 4567", BrandBlockedRules.title(antenna, noName, withAddress))
        assertEquals("Lou", BrandBlockedRules.title(named, noName, withAddress))
        assertEquals("a1b2 c3d4", BrandBlockedRules.label(bluetooth))
        assertEquals("Lou", BrandBlockedRules.label(named))
    }

    @Test
    fun `the conversation id is not a name`() {
        assertNull(BrandBlockedRules.conversationName("lxmf_012"))
        assertNull(BrandBlockedRules.conversationName(""))
        assertEquals("Lou", BrandBlockedRules.conversationName("Lou"))
    }

    @Test
    fun `a room author and their address make one entry`() {
        val roomAddress = roomAddress(roomKey)
        val entries = BrandBlockedRules.merge(
            bluetooth = mapOf(fingerprint to "Zoé"),
            areas = mapOf(areaKey to "anon"),
            roomAuthors = mapOf(roomKey to "Lou (abcd)", otherRoomKey to ""),
            addresses = setOf(roomAddress, roomAddress(otherRoomKey), address),
            linked = setOf(roomAddress(otherRoomKey), address),
            addressOf = { roomAddress(it) },
            contactName = { if (it == address) "Max" else null },
        )
        assertEquals(
            listOf(
                BrandBlockedEntry(BrandBlockedEntry.Kind.BLUETOOTH, fingerprint, "Zoé"),
                BrandBlockedEntry(BrandBlockedEntry.Kind.AREA, areaKey, null),
                BrandBlockedEntry(BrandBlockedEntry.Kind.ROOM, roomAddress, "Lou (abcd)", roomKey),
                BrandBlockedEntry(BrandBlockedEntry.Kind.ANTENNA, address, "Max"),
                BrandBlockedEntry(BrandBlockedEntry.Kind.ANTENNA, roomAddress(otherRoomKey), null, otherRoomKey),
            ),
            entries,
        )
        assertEquals(listOf(true, true, false, false, false), entries.map { it.nearby })
    }

    @Test
    fun `nothing blocked lists nobody`() {
        assertTrue(people().list().isEmpty())
    }

    @Test
    fun `unblock then undo puts every block back`() {
        upstream.addBlockedUser(fingerprint)
        upstream.addGeohashBlockedUser(areaKey)
        assertTrue("room author", store.blockRoomAuthor(roomKey, "Lou"))
        assertTrue("room address", store.blockAddress(roomAddress(roomKey)))
        assertTrue("address", store.blockAddress(address))
        val people = people(mapOf(fingerprint to "Zoé"))
        val before = people.list()
        assertEquals(4, before.size)

        before.forEach { assertTrue("unblock $it", people.unblock(it)) }
        assertTrue(people.list().isEmpty())
        assertFalse(upstream.isUserBlocked(fingerprint))
        assertFalse(upstream.isGeohashUserBlocked(areaKey))
        assertTrue(store.blockedRoomAuthors().isEmpty())
        assertTrue(store.blockedAddresses().isEmpty())

        before.forEach { assertTrue("reblock $it", people.reblock(it)) }
        assertEquals(before, people.list())
        assertTrue(upstream.isUserBlocked(fingerprint))
        assertTrue(upstream.isGeohashUserBlocked(areaKey))
        assertEquals(mapOf(roomKey to "Lou"), store.blockedRoomAuthors())
        assertEquals(setOf(roomAddress(roomKey), address), store.blockedAddresses())
    }

    @Test
    fun `MeshmoLxmf blocks a room author with their address and keeps its own lists in step`() = runBlocking {
        MeshmoLxmf.store = store
        MeshmoLxmf.links = null
        try {
            // A wipe leaves empty lists in memory, whatever was read into them before.
            MeshmoLxmf.forgetAll(context)
            val generation = MeshmoLxmf.blockGeneration.value
            val roomAddress = MeshmoLxmf.roomAuthorAddress(roomKey)
            assertEquals(roomAddress(roomKey), roomAddress)

            assertTrue(MeshmoLxmf.blockRoomAuthor(context, roomKey, "Lou"))
            assertTrue(MeshmoLxmf.isBlocked(context, roomAddress))
            assertEquals(mapOf(roomKey to "Lou"), store.blockedRoomAuthors())
            assertEquals(setOf(roomAddress), store.blockedAddresses())
            // Anything but a public key is refused, and nothing is written.
            assertFalse(MeshmoLxmf.blockRoomAuthor(context, address, "Lou"))
            assertEquals(setOf(roomKey), store.blockedRoomAuthors().keys)

            assertTrue(MeshmoLxmf.blockAddress(context, address))
            assertTrue(MeshmoLxmf.isBlocked(context, address))
            assertFalse(MeshmoLxmf.blockAddress(context, "not-an-address"))

            // Lifting the author's block lifts the one on their address, and no other.
            assertTrue(MeshmoLxmf.unblockRoomAuthor(context, roomKey))
            assertFalse(MeshmoLxmf.isBlocked(context, roomAddress))
            assertTrue(MeshmoLxmf.isBlocked(context, address))
            assertTrue(MeshmoLxmf.unblockAddress(context, address))
            assertFalse(MeshmoLxmf.isBlocked(context, address))
            assertTrue(store.blockedRoomAuthors().isEmpty())
            assertTrue(store.blockedAddresses().isEmpty())
            // Screens read the lists again after a change.
            assertTrue(MeshmoLxmf.blockGeneration.value > generation)
        } finally {
            MeshmoLxmf.store = null
            MeshmoLxmf.links = null
        }
    }

    @Test
    fun `blocking an antenna conversation uses the room key when it is known`() {
        val people = people()
        val roomAddress = roomAddress(roomKey)
        assertTrue(people.blockAntenna(roomAddress, roomKey, "Lou"))
        assertEquals(mapOf(roomKey to "Lou"), store.blockedRoomAuthors())
        assertEquals(setOf(roomAddress), store.blockedAddresses())
        assertTrue(people.unblockAntenna(roomAddress))
        assertTrue(store.blockedRoomAuthors().isEmpty())
        assertTrue(store.blockedAddresses().isEmpty())

        // A key that does not lead to the address is ignored: the address alone is blocked.
        assertTrue(people.blockAntenna(address, otherRoomKey, null))
        assertTrue(store.blockedRoomAuthors().isEmpty())
        assertEquals(setOf(address), store.blockedAddresses())
        assertTrue(people.unblockAntenna(address))
        assertTrue(store.blockedAddresses().isEmpty())
    }
}
