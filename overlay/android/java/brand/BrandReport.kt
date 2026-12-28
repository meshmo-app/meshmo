package com.bitchat.android.brand

import android.content.ActivityNotFoundException
import android.content.Context
import android.content.Intent
import android.net.Uri
import android.text.format.DateUtils
import androidx.annotation.StringRes
import com.bitchat.android.R
import com.bitchat.android.model.BitchatMessage
import com.bitchat.android.model.BitchatMessageType

/** Why a message is reported, in the order shown. */
internal enum class BrandReportReason(@StringRes val label: Int) {
    THREATS(R.string.brand_report_reason_threats),
    HATE(R.string.brand_report_reason_hate),
    SEXUAL(R.string.brand_report_reason_sexual),
    SCAM(R.string.brand_report_reason_scam),
    IMPERSONATION(R.string.brand_report_reason_impersonation),
    OTHER(R.string.brand_report_reason_other),
}

/** One line of a report: shown before it leaves, then written in the e-mail. */
internal data class BrandReportRow(val label: String, val value: String)

/** What a report says. Meshmo has no server: it leaves from the person's own mail app. */
internal object BrandReportRules {
    const val ADDRESS = "contact@meshmo.app"
    const val MAX_DETAIL = 500
    /** A mail app opens from a link, which cannot carry a message of any length. */
    const val MAX_MESSAGE = 2_000

    /** [text] cut to [max] characters, never in the middle of an emoji. */
    fun clip(text: String, max: Int): String {
        if (text.length <= max) return text
        val end = if (text[max - 1].isHighSurrogate()) max - 1 else max
        return text.take(end)
    }

    /** The text of the e-mail: every row shown to the person, and nothing else. */
    fun body(rows: List<BrandReportRow>): String = rows.joinToString("\n\n") { "${it.label}\n${it.value}" }

    fun mailLink(subject: String, body: String): String =
        "mailto:$ADDRESS?subject=${Uri.encode(subject)}&body=${Uri.encode(body)}"
}

/** The words of a message; for a photo, a voice message or a file, what it is and never its path. */
internal fun brandMessageWords(message: BitchatMessage, text: (Int) -> String): String = when (message.type) {
    BitchatMessageType.Message -> message.content
    BitchatMessageType.Audio -> text(R.string.brand_report_voice)
    BitchatMessageType.Image -> text(R.string.brand_report_photo)
    BitchatMessageType.File -> text(R.string.brand_report_file)
}

/** When the message was sent, by its author's clock. */
internal fun brandReportDate(context: Context, message: BitchatMessage): String = DateUtils.formatDateTime(
    context,
    message.timestamp.time,
    DateUtils.FORMAT_SHOW_DATE or DateUtils.FORMAT_SHOW_YEAR or DateUtils.FORMAT_SHOW_TIME,
)

internal fun brandReportRows(
    message: BitchatMessage,
    date: String,
    place: String,
    reason: BrandReportReason,
    detail: String,
    text: (Int) -> String,
): List<BrandReportRow> = buildList {
    fun add(@StringRes label: Int, value: String) = add(BrandReportRow(text(label), value))
    add(R.string.brand_report_row_reason, text(reason.label))
    if (detail.isNotBlank()) add(R.string.brand_report_row_detail, detail.trim())
    add(R.string.brand_report_row_name, message.sender)
    add(R.string.brand_report_row_place, place)
    add(R.string.brand_report_row_date, date)
    val words = brandMessageWords(message, text)
    val clipped = BrandReportRules.clip(words, BrandReportRules.MAX_MESSAGE)
    add(R.string.brand_report_row_message, if (clipped.length < words.length) "$clipped…" else clipped)
}

/** Opens the person's mail app with the report ready to send. False when there is none. */
internal fun brandOpenReportMail(context: Context, rows: List<BrandReportRow>): Boolean {
    val link = BrandReportRules.mailLink(context.getString(R.string.brand_report_subject), BrandReportRules.body(rows))
    val intent = Intent(Intent.ACTION_SENDTO, Uri.parse(link)).addFlags(Intent.FLAG_ACTIVITY_NEW_TASK)
    return try {
        context.startActivity(intent)
        true
    } catch (_: ActivityNotFoundException) {
        false
    }
}
