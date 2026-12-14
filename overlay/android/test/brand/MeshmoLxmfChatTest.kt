package com.bitchat.android.brand

import kotlinx.coroutines.CoroutineScope
import kotlinx.coroutines.Job
import kotlinx.coroutines.cancel
import kotlinx.coroutines.test.StandardTestDispatcher
import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertTrue
import org.junit.Test
import org.junit.runner.RunWith
import org.robolectric.RobolectricTestRunner

/** A message taken from the antenna is stored even when its screen goes away meanwhile. */
@RunWith(RobolectricTestRunner::class)
class MeshmoLxmfChatTest {
    private val dispatcher = StandardTestDispatcher()
    private val owner = CoroutineScope(Job() + dispatcher)
    private val storing = CoroutineScope(Job() + dispatcher)
    private val stored = mutableListOf<String>()
    private val receiver = MeshmoLxmfChat.receiver(owner, storing) { stored += it.id }
    private val incoming = MeshmoLxmf.Incoming("contact", "id-1", "hello", 1L)

    @Test
    fun `a message taken before the view model is cleared is still stored`() {
        assertTrue(receiver(incoming))
        owner.cancel()
        dispatcher.scheduler.advanceUntilIdle()

        assertEquals(listOf("id-1"), stored)
    }

    @Test
    fun `a message is left to the next view model once this one is cleared`() {
        owner.cancel()

        assertFalse(receiver(incoming))
        dispatcher.scheduler.advanceUntilIdle()
        assertTrue(stored.isEmpty())
    }
}
