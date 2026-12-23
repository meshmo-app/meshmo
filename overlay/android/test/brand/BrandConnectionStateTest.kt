package com.bitchat.android.brand

import com.bitchat.android.ui.PeerIdentity
import com.bitchat.android.ui.theme.DarkBitchatPalette
import com.bitchat.android.ui.theme.colorForPeer
import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertNotEquals
import org.junit.Assert.assertNull
import org.junit.Assert.assertTrue
import org.junit.Test
import kotlin.math.abs
import kotlin.random.Random

class BrandConnectionStateTest {
    @Test fun oldPeersDoNotHideRevokedPermissionsOrDisabledRadio() {
        assertEquals(BrandRadioState.DENIED, brandRadioState(true, false, true, true, 4))
        assertEquals(BrandRadioState.OFF, brandRadioState(true, true, false, true, 4))
        assertEquals(BrandRadioState.LOCATION_OFF, brandRadioState(true, true, true, false, 4))
    }

    @Test fun unknownStateDoesNotClaimThatScanningWorks() {
        assertEquals(BrandRadioState.STARTING, brandRadioState(true, true, null, true, 0))
        assertEquals(BrandRadioState.READY, brandRadioState(true, true, true, true, 0))
    }

    @Test fun unavailableAdapterDoesNotLookLikePermissionDenial() {
        assertEquals(BrandRadioState.UNAVAILABLE, brandRadioState(false, false, null, false, 0))
    }

    @Test fun radioStateFollowsRecovery() {
        assertEquals(BrandRadioState.PEERS, brandRadioState(true, true, true, true, 2))
        assertEquals(BrandRadioState.READY, brandRadioState(true, true, true, true, 0))
    }

    @Test fun rememberedEncryptionDoesNotHideDisconnection() {
        assertEquals(BrandPrivateStatus.ENCRYPTED_OFFLINE, brandPrivateStatus("established", false, false))
        assertEquals(BrandPrivateStatus.OFFLINE, brandPrivateStatus("handshaking", false, false))
        assertEquals(BrandPrivateStatus.SECURED, brandPrivateStatus("established", true, false))
    }

    @Test fun internetAndHandshakeRemainDistinct() {
        assertEquals(BrandPrivateStatus.INTERNET, brandPrivateStatus(null, false, true))
        assertEquals(BrandPrivateStatus.CONNECTING, brandPrivateStatus("handshaking", true, false))
        assertEquals(BrandPrivateStatus.NEARBY, brandPrivateStatus(null, true, false))
    }

    @Test fun noteVariantIsNeverNegative() {
        // These names hash to Int.MIN_VALUE, whose absolute value is still negative.
        for (name in listOf("GydZG_", "polygenelubricants")) {
            assertEquals(Int.MIN_VALUE, name.hashCode())
            assertEquals(0, brandNoteVariant(name))
        }
        // Every other name keeps the absolute value of its hash, and so its note.
        for (name in listOf("Léa", "anon1234", "", "contact_" + "ab".repeat(32))) {
            assertEquals(abs(name.hashCode()), brandNoteVariant(name))
        }
    }

    @Test fun roomNamesTakeTheLogoShadesInMeshmoPalettesOnly() {
        // The shade the iPhone client's tests pin for the same identity (BrandReliabilityTests).
        val person = PeerIdentity.mesh("abc")
        assertEquals("noise:abc", person.stableKey)
        assertEquals(BrandPalette.Brick, colorForPeer(person, BrandLightPalette))
        assertNull(brandNameColor(0UL, DarkBitchatPalette))
    }

    @Test fun noteVariantIsTheSameAsOnIphone() {
        // The values pinned in the iPhone client's tests (BrandReliabilityTests).
        for ((name, variant) in listOf("Léa" to 80356, "Karim" to 72266720, "Lake Hut 🏔" to 695247742)) {
            assertEquals(variant, brandNoteVariant(name))
        }
    }

    @Test fun defaultNicknamesAreNotNames() {
        assertTrue(isDefaultNickname("anon1234"))
        assertTrue(isDefaultNickname("ANON987"))
        assertTrue(isDefaultNickname("anon1234#a1b2"))
        assertTrue(isDefaultNickname(" ? "))
        assertTrue(isDefaultNickname(""))
        assertFalse(isDefaultNickname("anon12"))
        assertFalse(isDefaultNickname("anonyme"))
        assertFalse(isDefaultNickname("Léa"))
    }

    @Test fun randomNicknamesFitTheLimitAndNeverRepeatTheCurrentOne() {
        for (language in listOf("fr", "en")) {
            var current = ""
            repeat(500) { seed ->
                val name = BrandNicknames.random(language, current, Random(seed))
                assertTrue(name, name.length <= BrandNicknames.MAX_LENGTH)
                assertNotEquals(current, name)
                current = name
            }
        }
    }
}
