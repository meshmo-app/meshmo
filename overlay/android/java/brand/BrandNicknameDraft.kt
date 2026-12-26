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

    /** The first [limit] characters of [text], as a person counts them. */
    fun take(text: String, limit: Int): String {
        val iterator = boundaries(text)
        repeat(limit) { if (iterator.next() == BreakIterator.DONE) return text }
        return text.substring(0, iterator.current())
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
        return if (end == 0) codePoints(text, limit) else text.substring(0, end)
    }

    /**
     * The first character alone exceeds the field, such as a family of 4: keep its first code
     * points, without the joiner or the tags that would announce the missing rest.
     */
    private fun codePoints(text: String, limit: Int): String {
        val out = StringBuilder()
        var remaining = limit
        for (codePoint in text.codePoints()) {
            val part = String(Character.toChars(codePoint))
            val bytes = part.toByteArray()
            if (bytes.size > remaining || bytes.decodeToString() != part) break
            remaining -= bytes.size
            out.append(part)
        }
        while (out.isNotEmpty()) {
            val last = out.codePointBefore(out.length)
            if (last != 0x200D && last !in 0xE0020..0xE007F) break
            out.setLength(out.length - Character.charCount(last))
        }
        return out.toString()
    }
}
