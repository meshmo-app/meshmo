package com.bitchat.android.brand

import android.app.Notification
import android.content.Context
import androidx.core.app.NotificationCompat
import com.bitchat.android.R

/**
 * Whether notifications keep to themselves who wrote, what and in which room, as on iPhone.
 * Hidden until the person chooses otherwise, and again after a panic wipe.
 */
object BrandNotificationPrivacy {
    private const val PREFS = "meshmo_notifications"
    private const val HIDDEN_KEY = "content_hidden"

    fun isHidden(context: Context): Boolean = prefs(context).getBoolean(HIDDEN_KEY, true)

    fun setHidden(context: Context, hidden: Boolean) = prefs(context).edit().putBoolean(HIDDEN_KEY, hidden).apply()

    fun reset(context: Context) = prefs(context).edit().clear().apply()

    /**
     * [notification] as the phone may show it. When the content is hidden, only what says that
     * something arrived is copied to a new one: the text, the names, the style and the shortcut of
     * the conversation stay out, whatever upstream adds later. A tap still opens the conversation.
     * Replying and marking as read wait for the app, as nothing says whose message it is.
     * [roomChannel] is the channel of the rooms, whose titles name the place.
     */
    fun shown(context: Context, notification: Notification, roomChannel: String): Notification {
        if (!isHidden(context)) return notification
        val channel = NotificationCompat.getChannelId(notification).orEmpty()
        val isSummary = NotificationCompat.isGroupSummary(notification)
        val title = when {
            // A summary only counts messages and conversations.
            isSummary -> notification.extras.getCharSequence(Notification.EXTRA_TITLE)
            channel == roomChannel -> context.getString(R.string.brand_notification_room_hidden)
            // The title of a private message is its sender's name; upstream has a neutral one.
            notification.publicVersion != null -> context.getString(R.string.notification_private_message)
            else -> notification.extras.getCharSequence(Notification.EXTRA_TITLE)
        }
        val text = if (isSummary) notification.extras.getCharSequence(Notification.EXTRA_TEXT)
        else context.getString(R.string.notification_content_hidden)
        @Suppress("DEPRECATION")
        return NotificationCompat.Builder(context, channel)
            .setSmallIcon(R.drawable.ic_notification)
            .setContentTitle(title)
            .setContentText(text)
            .setContentIntent(notification.contentIntent)
            .setAutoCancel(true)
            .setPriority(notification.priority)
            .setCategory(notification.category)
            .setGroup(NotificationCompat.getGroup(notification))
            .setGroupSummary(isSummary)
            .setShowWhen(true)
            .setWhen(notification.`when`)
            .build()
    }

    private fun prefs(context: Context) = context.applicationContext.getSharedPreferences(PREFS, Context.MODE_PRIVATE)
}
