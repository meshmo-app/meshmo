package com.bitchat.android.brand

import android.app.Application
import android.content.ComponentName
import androidx.activity.ComponentActivity
import androidx.compose.foundation.layout.size
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.setValue
import androidx.compose.ui.Modifier
import androidx.compose.ui.geometry.Offset
import androidx.compose.ui.test.assertIsDisplayed
import androidx.compose.ui.test.hasScrollToIndexAction
import androidx.compose.ui.test.junit4.createComposeRule
import androidx.compose.ui.test.onNodeWithText
import androidx.compose.ui.test.performScrollToIndex
import androidx.compose.ui.test.performTouchInput
import androidx.compose.ui.unit.dp
import com.bitchat.android.mesh.MeshService
import com.bitchat.android.model.BitchatMessage
import com.bitchat.android.ui.MessagesList
import java.util.Date
import java.util.Locale
import org.junit.Assert.assertEquals
import org.junit.Assert.assertTrue
import org.junit.Rule
import org.junit.Test
import org.junit.rules.ExternalResource
import org.junit.rules.RuleChain
import org.junit.runner.RunWith
import org.mockito.kotlin.doReturn
import org.mockito.kotlin.mock
import org.robolectric.RobolectricTestRunner
import org.robolectric.RuntimeEnvironment
import org.robolectric.Shadows.shadowOf
import org.robolectric.annotation.Config
import org.robolectric.annotation.GraphicsMode

/**
 * Arrivals follow a reader at the bottom only, long messages included, and my own always show.
 * What arrives below a reader higher up is counted on the button back to the latest message.
 */
@RunWith(RobolectricTestRunner::class)
@Config(sdk = [35], application = Application::class, qualifiers = "w390dp-h780dp-420dpi")
@GraphicsMode(GraphicsMode.Mode.NATIVE)
class BrandListFollowTest {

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

    private val meshService = mock<MeshService> { on { myPeerID } doReturn "0000000000000000" }
    private val paragraph = "a long message that takes many lines ".repeat(14)
    private var newBelow = -1
    private var messages by mutableStateOf(List(30) { message(it, "number $it. $paragraph") })

    @Test
    fun `an arrival does not move a reader inside the last long messages`() {
        setContent()
        drag(900f)

        arrive("alice")

        compose.onNodeWithText(NewText).assertDoesNotExist()
    }

    @Test
    fun `arrivals follow again once the reader is back at the bottom`() {
        setContent()
        drag(900f)
        drag(-1500f)

        arrive("alice")

        compose.onNodeWithText(NewText).assertIsDisplayed()
    }

    @Test
    fun `a small nudge still follows`() {
        setContent()
        drag(60f)

        arrive("alice")

        compose.onNodeWithText(NewText).assertIsDisplayed()
    }

    @Test
    fun `my own message shows from far up`() {
        setContent()
        compose.onNode(hasScrollToIndexAction()).performScrollToIndex(20)
        compose.waitForIdle()

        arrive("me")

        compose.onNodeWithText(NewText).assertIsDisplayed()
    }

    @Test
    fun `losing an old message does not move a reader above my own last one`() {
        messages = messages + message(30, "mine", "me")
        setContent()
        compose.onNode(hasScrollToIndexAction()).performScrollToIndex(20)
        compose.waitForIdle()

        messages = messages.drop(1)
        compose.waitForIdle()

        compose.onNodeWithText("mine").assertDoesNotExist()
    }

    @Test
    fun `only messages from other people count while reading higher up`() {
        setContent()
        compose.onNode(hasScrollToIndexAction()).performScrollToIndex(20)
        compose.waitForIdle()

        messages = messages + message(30, "one") + message(31, "notice", "system") + message(32, "two")
        compose.waitForIdle()
        assertEquals(2, newBelow)

        // A full conversation loses its oldest message for each arrival.
        messages = messages.drop(1) + message(33, "three")
        compose.waitForIdle()
        assertEquals(3, newBelow)

        drag(-60_000f)
        assertEquals(0, newBelow)
    }

    @Test
    fun `nothing counts for a reader at the bottom or for my own message`() {
        setContent()
        arrive("alice")
        assertEquals(0, newBelow)

        val mine = message(100, "mine", "me")
        assertEquals(0, newBelow(messages + mine, messages.map { it.id }.toSet(), "me", "0000000000000000"))
    }

    @Test
    fun `bubbles follow a 12-hour or a 24-hour clock`() {
        val default = Locale.getDefault()
        val afternoon = Date(126, 0, 5, 14, 5)
        try {
            Locale.setDefault(Locale.US)
            assertTrue(brandTimeFormat().format(afternoon).startsWith("2:05"))
            Locale.setDefault(Locale.FRANCE)
            assertEquals("14:05", brandTimeFormat().format(afternoon))
        } finally {
            Locale.setDefault(default)
        }
    }

    private fun setContent() {
        compose.setContent {
            MessagesList(
                messages = messages,
                currentUserNickname = "me",
                meshService = meshService,
                modifier = Modifier.size(360.dp, 640.dp),
                conversationKey = "dm:test",
                onNewBelowChanged = { newBelow = it },
            )
        }
        compose.waitForIdle()
    }

    /** Drags the list by [distance] pixels, then holds still so it does not coast. */
    private fun drag(distance: Float) {
        compose.onNode(hasScrollToIndexAction()).performTouchInput {
            down(center)
            repeat(20) { moveBy(Offset(0f, distance / 20), 40) }
            advanceEventTime(500)
            up()
        }
        compose.waitForIdle()
    }

    private fun arrive(sender: String) {
        messages = messages + message(99, NewText, sender)
        compose.waitForIdle()
    }

    private fun message(index: Int, text: String, sender: String = "alice") = BitchatMessage(
        id = "m$index",
        sender = sender,
        content = text,
        timestamp = Date(index * 1_000L),
        isPrivate = true,
        senderPeerID = if (sender == "me") "0000000000000000" else "1111111111111111",
    )

    private companion object {
        const val NewText = "newest"
    }
}
