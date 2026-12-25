package com.bitchat.android.brand

import com.bitchat.android.brand.demo.BrandDemoScript
import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertTrue
import org.junit.Test

class BrandDemoScriptTest {
    private val nbsp = ' '
    private val french = BrandDemoScript.build("fr")
    private val english = BrandDemoScript.build("en")

    @Test
    fun peopleAndConversationsMatchTheScreens() {
        for (script in listOf(french, english)) {
            assertEquals(listOf("Léa", "Sami", "Inès", "Noé", "Karim"), script.people.map { it.name })
            assertEquals(4, script.people.count { it.inRange })
            assertEquals(listOf("Karim", "Sami", "Léa"), script.conversations.map { it.with.name })
            val karim = script.conversations.single { it.route == BrandDemoScript.Route.ANTENNA }
            assertFalse(karim.with.inRange)
            // "Delivered · antenna" goes under my last message, which ends the conversation.
            assertEquals(null, karim.lines.last().from)
            assertTrue(script.conversations.single { it.with.name == "Léa" }.lines.size >= 5)
            assertTrue(script.aroundMe.size in 5..6)
            assertTrue(script.aroundMe.mapNotNull { it.from }.toSet().size >= 3)
            assertTrue(script.aroundMe.all { line -> script.people.any { it.name == line.from && it.inRange } })
            assertTrue(script.fartherAway.size >= 3)
            assertTrue(script.antennaBattery in 0..100)
        }
    }

    @Test
    fun peerIdsLookLikeMeshIdsAndAreUnique() {
        val ids = french.people.map { it.peerID } + BrandDemoScript.MY_PEER_ID
        assertTrue(ids.all { Regex("[0-9a-f]{16}").matches(it) })
        assertEquals(ids.size, ids.toSet().size)
        assertTrue(Regex("[0-9a-f]{32}").matches(BrandDemoScript.MY_LXMF_ADDRESS))
        assertEquals(french.people, english.people)
    }

    @Test
    fun oneRequestHasANameAndTheOtherOnlyAnAddress() {
        for (script in listOf(french, english)) {
            assertEquals(listOf("Camille", null), script.requests.map { it.name })
            assertTrue(Regex("[0-9a-f]{32}").matches(script.requests.last().address!!))
        }
    }

    @Test
    fun messagesComeInTimeOrderBeforeNoon() {
        for (script in listOf(french, english)) {
            val lists = script.conversations.map { it.lines } + listOf(script.aroundMe, script.fartherAway)
            for (lines in lists) {
                assertEquals(lines.map { it.minute }.sorted(), lines.map { it.minute })
                assertTrue(lines.all { it.minute < 12 * 60 })
            }
            // The newest conversation comes last, so it is listed first on the home screen.
            val lastMinutes = script.conversations.map { c -> c.lines.maxOf { it.minute } }
            assertEquals(lastMinutes.sorted(), lastMinutes)
        }
    }

    @Test
    fun noDashesInAnyText() {
        for (text in BrandDemoScript.texts(french) + BrandDemoScript.texts(english)) {
            assertFalse(text, text.contains('\u2014') || text.contains('\u2013'))
        }
    }

    @Test
    fun frenchTextsUseNonBreakingSpaces() {
        for (text in BrandDemoScript.texts(french)) {
            for ((i, c) in text.withIndex()) {
                if (c in ":;?!" || c == '»') assertEquals(text, nbsp, text[i - 1])
                if (c == '«') assertEquals(text, nbsp, text[i + 1])
            }
            // A number stays with its unit: "18 h", "5 min".
            assertFalse(text, Regex("\\d ").containsMatchIn(text))
        }
        assertEquals("Météo${nbsp}: orage", BrandDemoScript.frenchSpacing("Météo : orage"))
        assertEquals("Tu me reçois${nbsp}?", BrandDemoScript.frenchSpacing("Tu me reçois?"))
        assertEquals("«${nbsp}Plus loin${nbsp}»", BrandDemoScript.frenchSpacing("« Plus loin »"))
        assertEquals("à 18${nbsp}h", BrandDemoScript.frenchSpacing("à 18 h"))
    }

    @Test
    fun englishTextsAreEnglishAndOtherLanguagesFallBackToIt() {
        val englishTexts = BrandDemoScript.texts(english)
        assertTrue(englishTexts.none { nbsp in it })
        assertTrue(englishTexts.none { it.contains("réseau") || it.contains("refuge") })
        assertEquals(english, BrandDemoScript.build("de"))
        assertEquals(french, BrandDemoScript.build("FR"))
        assertTrue(BrandDemoScript.texts(french).any { it.contains("Garde-moi une place") || it.contains("garde-moi une place") })
    }
}
