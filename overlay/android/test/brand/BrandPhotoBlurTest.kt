package com.bitchat.android.brand

import android.app.Application
import android.content.ComponentName
import android.graphics.Bitmap
import android.graphics.Color
import androidx.activity.ComponentActivity
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.size
import androidx.compose.ui.Modifier
import androidx.compose.ui.platform.testTag
import androidx.compose.ui.test.junit4.createComposeRule
import androidx.compose.ui.test.onNodeWithTag
import androidx.compose.ui.test.onNodeWithText
import androidx.compose.ui.test.performClick
import androidx.compose.ui.unit.dp
import androidx.test.core.app.ApplicationProvider
import com.bitchat.android.model.BitchatMessage
import com.bitchat.android.model.BitchatMessageType
import java.util.Date
import org.junit.After
import org.junit.Assert.assertArrayEquals
import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertTrue
import org.junit.Rule
import org.junit.Test
import org.junit.rules.ExternalResource
import org.junit.rules.RuleChain
import org.junit.runner.RunWith
import org.robolectric.RobolectricTestRunner
import org.robolectric.Shadows.shadowOf
import org.robolectric.annotation.Config
import org.robolectric.annotation.GraphicsMode

/** The setting that keeps received photos blurred until they are touched. */
@RunWith(RobolectricTestRunner::class)
@Config(sdk = [35], application = Application::class)
@GraphicsMode(GraphicsMode.Mode.NATIVE)
class BrandPhotoBlurTest {
    private val compose = createComposeRule()

    // Robolectric does not know the host activity the compose rule launches: register it first.
    @get:Rule
    val rules: RuleChain = RuleChain
        .outerRule(object : ExternalResource() {
            override fun before() {
                shadowOf(app.packageManager).addActivityIfNotPresent(ComponentName(app, ComponentActivity::class.java))
            }
        })
        .around(compose)

    private val app: Application get() = ApplicationProvider.getApplicationContext()

    @After
    fun tearDown() = BrandPhotoBlur.set(app, true)

    private fun photo(id: String, sender: String = "Léa", peerID: String? = "lea") = BitchatMessage(
        id = id, sender = sender, content = "/$id.jpg ", type = BitchatMessageType.Image, timestamp = Date(1), senderPeerID = peerID,
    )

    private fun hides(message: BitchatMessage, on: Boolean = true) = BrandPhotoBlur.hides(message, "Moi", "me", on)

    @Test
    fun `on until the person turns it off`() {
        assertTrue(BrandPhotoBlur.flow(app).value)
        BrandPhotoBlur.set(app, false)
        assertFalse(BrandPhotoBlur.flow(app).value)
    }

    @Test
    fun `only received photos are blurred, even from someone who took my name`() {
        assertTrue(hides(photo("received")))
        assertTrue(hides(photo("same name", sender = "Moi")))
        assertFalse(hides(photo("mine", sender = "Moi", peerID = "me")))
        assertFalse(hides(photo("mine before a rename", sender = "Ancien", peerID = "me")))
        assertFalse(hides(photo("mine without an ID", sender = "Moi", peerID = null)))
        assertFalse(hides(photo("setting off"), on = false))
    }

    @Test
    fun `the first touch reveals the photo`() {
        val message = photo("touched")
        val picture = Bitmap.createBitmap(60, 40, Bitmap.Config.ARGB_8888)
        compose.setContent {
            if (hides(message)) {
                BrandBlurredPhoto(message, picture, null, Modifier.size(300.dp, 200.dp), label = "reveal", description = "photo")
            } else {
                Box(Modifier.testTag("clear").size(300.dp, 200.dp))
            }
        }
        compose.onNodeWithTag("clear").assertDoesNotExist()
        compose.onNodeWithText("reveal").performClick()
        compose.onNodeWithTag("clear").assertExists()
        compose.onNodeWithText("reveal").assertDoesNotExist()
    }

    @Test
    fun `full screen leaves out the photos still blurred`() {
        val messages = listOf(photo("first"), photo("mine too", "Moi", "me"), photo("third"))
        fun openable(on: Boolean = true) = BrandPhotoBlur.openable(messages, "Moi", "me", on)
        assertEquals(listOf("/mine too.jpg"), openable())
        BrandPhotoBlur.reveal("third")
        assertEquals(listOf("/mine too.jpg", "/third.jpg"), openable())
        assertEquals(3, openable(on = false).size)
    }

    @Test
    fun `the blurred copy is small and mixes neighbouring colors`() {
        val photo = Bitmap.createBitmap(1600, 800, Bitmap.Config.ARGB_8888).apply {
            eraseColor(Color.BLACK)
            for (x in 0 until 1600 step 40) for (dx in 0 until 20) for (y in 0 until 800) setPixel(x + dx, y, Color.WHITE)
        }
        val blurred = BrandPhotoBlur.blurred(photo)
        assertEquals(48 to 24, blurred.width to blurred.height)
        val greys = (8 until 40).map { Color.red(blurred.getPixel(it, 12)) }
        assertTrue("Stripes are gone: $greys", greys.max() - greys.min() < 24)
        assertEquals(255, Color.alpha(blurred.getPixel(10, 10)))
        assertEquals(1, BrandPhotoBlur.blurred(Bitmap.createBitmap(4000, 2, Bitmap.Config.ARGB_8888)).height)
    }

    @Test
    fun `a plain color stays the same`() {
        val plain = IntArray(12) { 0xFF174B3C.toInt() }
        assertArrayEquals(plain, BrandPhotoBlur.averaged(plain, 4, 3, 1, 0))
        assertArrayEquals(plain, BrandPhotoBlur.averaged(plain, 4, 3, 0, 1))
    }
}
