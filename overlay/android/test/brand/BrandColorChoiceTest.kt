package com.bitchat.android.brand

import androidx.compose.ui.graphics.Color
import androidx.compose.ui.graphics.compositeOver
import androidx.compose.ui.graphics.luminance
import com.bitchat.android.model.BitchatMessage
import java.text.SimpleDateFormat
import java.util.Date
import java.util.Locale
import org.junit.Assert.assertEquals
import org.junit.Assert.assertSame
import org.junit.Assert.assertTrue
import org.junit.Test

class BrandColorChoiceTest {
    @Test fun everyColorChoiceStaysReadable() {
        for (choice in BrandColorChoice.entries) for (dark in listOf(false, true)) {
            val shades = choice.shades(dark)
            val name = "$choice ${if (dark) "dark" else "light"}"
            val roles = mapOf(
                "text" to shades.text, "title" to shades.title, "accent" to shades.accent,
                "rust" to shades.rust, "muted" to shades.muted, "faint" to shades.faint, "network" to shades.network,
            )
            for ((role, color) in roles) {
                assertReadable("$name, $role on the page", color, shades.page)
                assertReadable("$name, $role on a card", color, shades.card)
            }
            assertReadable("$name, my bubble", shades.reading(shades.onMineDark).text, shades.mine)
            assertReadable("$name, their bubble", shades.reading(shades.onTheirsDark).text, shades.theirs)
            for (isSelf in listOf(true, false)) {
                val bubble = brandBubbleColors(isSelf, shades.scheme)
                assertReadable("$name, time in ${if (isSelf) "my" else "their"} bubble", bubble.meta.compositeOver(bubble.fill), bubble.fill)
            }
        }
    }

    @Test fun everySetIsFoundAgainFromItsScheme() {
        assertEquals(BrandShades.all.size, BrandShades.all.map { it.page }.toSet().size)
        for (shades in BrandShades.all) assertSame(shades, BrandShades.of(shades.scheme))
    }

    @Test fun informationLinesTakeTheGreysOfTheChosenColors() {
        val message = BitchatMessage(sender = "system", content = "Léa is blocked", timestamp = Date(0))
        val format = SimpleDateFormat("HH:mm", Locale.ROOT)
        for (shades in BrandShades.all) {
            val line = brandNoticeText(message, shades.scheme, format)
            val time = "  ${format.format(Date(0))}"
            assertEquals("Léa is blocked$time", line.text)
            assertEquals(
                listOf("Léa is blocked" to shades.muted, time to shades.faint),
                line.spanStyles.map { line.text.substring(it.start, it.end) to it.item.color },
            )
        }
    }

    @Test fun unknownChoiceKeepsTheDefaultLook() {
        assertEquals(BrandColorChoice.MESHMO, BrandColorPreference.named(null))
        assertEquals(BrandColorChoice.MESHMO, BrandColorPreference.named("VIOLET"))
        assertEquals(BrandColorChoice.BLUE, BrandColorPreference.named("BLUE"))
    }

    private fun assertReadable(what: String, text: Color, background: Color) {
        val (light, dark) = listOf(text.luminance(), background.luminance()).sortedDescending()
        val contrast = (light + 0.05f) / (dark + 0.05f)
        assertTrue("$what: $contrast", contrast > 4.5f)
    }
}
