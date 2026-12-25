package com.bitchat.android.brand

import java.text.BreakIterator
import java.util.Locale

/** Keep the editable text intact, including composing text. Only commit [value]. */
internal class BrandNicknameDraft(raw: String) {
    val value = raw.trim()
    val bytes = value.toByteArray()
    val characters = NicknameWire.count(value)
    val error = when {
        bytes.decodeToString() != value -> Error.INVALID
        characters > BrandNicknames.MAX_LENGTH -> Error.LENGTH
        bytes.size > 255 -> Error.ANNOUNCEMENT
        else -> null
    }
    val canSave get() = error == null && value.isNotEmpty()
    val room = NicknameWire.room(value)
    val roster = NicknameWire.roster(value)

    enum class Error { INVALID, LENGTH, ANNOUNCEMENT }
}

/** Prefixes are display names, not changes to identity or to the stored nickname. */
internal object NicknameWire {
    const val ROOM_BYTES = 24
    const val ROSTER_BYTES = 64

    private fun boundaries(text: String) =
        BreakIterator.getCharacterInstance(Locale.ROOT).apply { setText(text) }

    fun count(text: String): Int {
        val iterator = boundaries(text)
        var count = 0
        while (iterator.next() != BreakIterator.DONE) count++
        return count
    }

    fun room(text: String) = prefix(text, ROOM_BYTES)
    fun roster(text: String) = prefix(text, ROSTER_BYTES)

    private fun prefix(text: String, limit: Int): String {
        if (text.isEmpty()) return text
        val iterator = boundaries(text)
        var end = 0
        var remaining = limit
        while (true) {
            val next = iterator.next()
            if (next == BreakIterator.DONE) break
            val part = text.substring(end, next)
            val bytes = part.toByteArray()
            if (bytes.size > remaining || bytes.decodeToString() != part) break
            remaining -= bytes.size
            end = next
        }
        // A nonempty name must never turn into an anonymous or broken wire value.
        return if (end == 0) "…" else text.substring(0, end)
    }
}
