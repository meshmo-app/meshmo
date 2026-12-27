package com.bitchat.android.brand

import android.content.Context
import android.net.Uri
import androidx.test.core.app.ApplicationProvider
import com.bitchat.android.R
import com.bitchat.android.model.BitchatMessage
import com.bitchat.android.model.BitchatMessageType
import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertTrue
import org.junit.Test
import org.junit.runner.RunWith
import org.robolectric.RobolectricTestRunner
import org.robolectric.annotation.Config
import java.util.Date

@RunWith(RobolectricTestRunner::class)
@Config(sdk = [35])
class BrandReportTest {
    private val context: Context = ApplicationProvider.getApplicationContext()

    private fun message(content: String, type: BitchatMessageType = BitchatMessageType.Message) =
        BitchatMessage(sender = "Sam", content = content, type = type, timestamp = Date(1_798_378_320_000))

    private val text = { id: Int -> "text $id" }

    private fun rows(message: BitchatMessage, detail: String = "") =
        brandReportRows(message, "27 December, 14:32", "#u09t", BrandReportReason.SCAM, detail, text)

    private fun value(rows: List<BrandReportRow>, label: Int) =
        rows.firstOrNull { it.label == text(label) }?.value

    @Test
    fun `the e-mail holds every row shown and nothing else`() {
        val rows = rows(message("Send 50 € & win 100 %"), detail = " Third time ")
        val body = BrandReportRules.body(rows)

        assertEquals("Sam", value(rows, R.string.brand_report_row_name))
        assertEquals("#u09t", value(rows, R.string.brand_report_row_place))
        assertEquals("Third time", value(rows, R.string.brand_report_row_detail))
        assertEquals("Send 50 € & win 100 %", value(rows, R.string.brand_report_row_message))
        assertEquals(rows.flatMap { listOf(it.label, it.value) }, body.split("\n\n").flatMap { it.split("\n") })
    }

    @Test
    fun `the detail row is absent when nothing was typed`() {
        assertEquals(null, value(rows(message("Hi"), detail = "  "), R.string.brand_report_row_detail))
    }

    @Test
    fun `a photo, a voice message or a file never gives its path away`() {
        val path = "/data/user/0/app.meshmo/files/images/private.jpg"
        listOf(BitchatMessageType.Image, BitchatMessageType.Audio, BitchatMessageType.File).forEach { type ->
            assertFalse(BrandReportRules.body(rows(message(path, type))).contains("private.jpg"))
        }
    }

    @Test
    fun `the mail link survives accents, line breaks and separators`() {
        val body = "Motif\nArnaque & spam ? #1 100 %"
        val link = BrandReportRules.mailLink("Signalement d’un message", body)

        assertTrue(link.startsWith("mailto:contact@meshmo.app?subject="))
        assertEquals(1, link.count { it == '&' })
        assertEquals(body, Uri.decode(link.substringAfter("&body=")))
    }

    @Test
    fun `a long message is cut without breaking an emoji`() {
        assertEquals("aa", BrandReportRules.clip("aa😀", 3))
        assertEquals("aa😀", BrandReportRules.clip("aa😀", 4))
        val shown = value(rows(message("a".repeat(5_000))), R.string.brand_report_row_message)!!
        assertEquals(BrandReportRules.MAX_MESSAGE + 1, shown.length)
        assertTrue(shown.endsWith("…"))
    }

    @Test
    fun `the terms are asked once`() {
        assertFalse(BrandTerms.isAccepted(context))
        BrandTerms.accept(context)
        assertTrue(BrandTerms.isAccepted(context))
    }
}
