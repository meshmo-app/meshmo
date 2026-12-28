package com.bitchat.android.brand

import android.app.Application
import android.content.ComponentName
import androidx.activity.ComponentActivity
import androidx.compose.foundation.gestures.Orientation
import androidx.compose.foundation.gestures.draggable
import androidx.compose.foundation.gestures.rememberDraggableState
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.height
import androidx.compose.foundation.text.BasicText
import androidx.compose.ui.Modifier
import androidx.compose.ui.geometry.Offset
import androidx.compose.ui.input.nestedscroll.NestedScrollConnection
import androidx.compose.ui.input.nestedscroll.NestedScrollSource
import androidx.compose.ui.input.nestedscroll.nestedScroll
import androidx.compose.ui.platform.testTag
import androidx.compose.ui.test.hasScrollToIndexAction
import androidx.compose.ui.test.junit4.createComposeRule
import androidx.compose.ui.test.onNodeWithTag
import androidx.compose.ui.test.performScrollToIndex
import androidx.compose.ui.test.performTouchInput
import androidx.compose.ui.unit.Velocity
import androidx.compose.ui.unit.dp
import com.bitchat.android.mesh.MeshService
import com.bitchat.android.model.BitchatMessage
import com.bitchat.android.ui.MessagesList
import java.util.Date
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
 * In a private chat, only a pull from the upper half, on a list that stays still, reaches the sheet.
 * A stand-in records what the sheet would get: Material's own needs resources unit tests do not have.
 */
@RunWith(RobolectricTestRunner::class)
@Config(sdk = [35], application = Application::class, qualifiers = "w390dp-h780dp-420dpi")
@GraphicsMode(GraphicsMode.Mode.NATIVE)
class BrandPullToCloseTest {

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
    private var pulled = 0f
    private var flung = 0f

    private val sheet = object : NestedScrollConnection {
        override fun onPostScroll(consumed: Offset, available: Offset, source: NestedScrollSource): Offset {
            if (source == NestedScrollSource.UserInput) pulled += available.y
            return Offset.Zero
        }

        override suspend fun onPostFling(consumed: Velocity, available: Velocity): Velocity {
            flung += available.y
            return Velocity.Zero
        }
    }

    @Test
    fun `scrolling past the oldest message keeps the chat`() {
        open(count = 40)
        toOldest(but = 2)
        pull(from = 0.3f)
        assertSheetUntouched()
    }

    @Test
    fun `a flick that runs out of messages keeps the chat`() {
        open(count = 40)
        toOldest(but = 6)
        pull(from = 0.3f, stepMs = 8, hold = false)
        assertSheetUntouched()
    }

    @Test
    fun `a pull from the lower half keeps the chat`() {
        open(count = 3)
        pull(from = 0.55f)
        assertSheetUntouched()
    }

    @Test
    fun `a flick from the lower half keeps the chat`() {
        open(count = 3)
        pull(from = 0.55f, stepMs = 8, hold = false)
        assertSheetUntouched()
    }

    @Test
    fun `a drag on the composer keeps the chat`() {
        open(count = 3)
        compose.onNodeWithTag("composer").performTouchInput {
            down(center)
            repeat(20) { moveBy(Offset(0f, 60f), 8) }
            up()
        }
        compose.waitForIdle()
        assertSheetUntouched()
    }

    @Test
    fun `a pull from the upper half closes a chat already at its oldest message`() {
        open(count = 40)
        toOldest(but = 0)
        pull(from = 0.2f, stepMs = 8, hold = false)
        assertTrue(pulled > 400f)
    }

    @Test
    fun `a pull from the upper half closes a short chat`() {
        open(count = 3)
        pull(from = 0.2f)
        assertTrue(pulled > 400f)
    }

    private fun assertSheetUntouched() {
        assertEquals("pull", 0f, pulled, 0.5f)
        assertEquals("momentum", 0f, flung, 0.5f)
    }

    private fun open(count: Int) {
        val messages = List(count) {
            BitchatMessage(
                id = "m$it",
                sender = "alice",
                content = "number $it",
                timestamp = Date(it * 1_000L),
                isPrivate = true,
                senderPeerID = "1111111111111111",
            )
        }
        compose.setContent {
            Box(
                Modifier
                    .nestedScroll(sheet)
                    .draggable(rememberDraggableState { pulled += it }, Orientation.Vertical)
            ) {
                Column(Modifier.fillMaxSize().testTag("chat").brandPullToClose()) {
                    MessagesList(
                        messages = messages,
                        currentUserNickname = "me",
                        meshService = meshService,
                        modifier = Modifier.weight(1f),
                        conversationKey = "dm:test",
                    )
                    BasicText("composer", Modifier.fillMaxWidth().height(80.dp).testTag("composer"))
                }
            }
        }
        compose.waitForIdle()
    }

    /** Scrolls up to the oldest message, then [but] messages back down. */
    private fun toOldest(but: Int) {
        val list = compose.onNode(hasScrollToIndexAction())
        list.performScrollToIndex(39)
        compose.waitForIdle()
        if (but > 0) {
            list.performTouchInput {
                down(center)
                repeat(10) { moveBy(Offset(0f, -but * 12f), 40) }
                advanceEventTime(500)
                up()
            }
            compose.waitForIdle()
        }
    }

    /** Pulls down from [from] (0 top, 1 bottom of the chat) over most of what is left below. */
    private fun pull(from: Float, stepMs: Long = 40, hold: Boolean = true) {
        compose.onNodeWithTag("chat").performTouchInput {
            down(Offset(width / 2f, height * from))
            val step = height * (0.97f - from) / 20
            repeat(20) { moveBy(Offset(0f, step), stepMs) }
            if (hold) advanceEventTime(500)
            up()
        }
        compose.waitForIdle()
    }
}
