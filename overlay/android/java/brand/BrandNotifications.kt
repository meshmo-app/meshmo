package com.bitchat.android.brand

import android.app.NotificationChannel
import android.app.NotificationManager as SystemNotificationManager
import android.app.PendingIntent
import android.content.Context
import android.os.Build
import android.util.Log
import androidx.annotation.VisibleForTesting
import androidx.core.app.NotificationCompat
import androidx.core.app.NotificationManagerCompat
import androidx.lifecycle.Lifecycle
import androidx.lifecycle.ProcessLifecycleOwner
import com.bitchat.android.R
import com.bitchat.android.model.BitchatMessage
import com.bitchat.android.services.AppStateStore
import com.bitchat.android.ui.NotificationManager
import com.bitchat.android.ui.NotificationTextUtils
import kotlinx.coroutines.CoroutineScope
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.Job
import kotlinx.coroutines.SupervisorJob
import kotlinx.coroutines.launch

/**
 * Notifications for the messages that brand code stores itself: private ones by antenna and
 * those of private groups. They are bitchat's own private message notifications, with its rules:
 * nothing for a muted conversation, nor for the one on screen. Callers skip blocked people,
 * their own messages and copies already received.
 */
object BrandNotifications {
    private const val TAG = "BrandNotifications"
    /** Older group messages come from a catch-up with the phones around: unread, without a sound. */
    private const val GROUP_MAX_AGE_MS = 5 * 60_000L

    private const val REQUESTS_CHANNEL = "meshmo_requests"
    private const val REQUESTS_ID = 0x4D52

    private val scope = CoroutineScope(SupervisorJob() + Dispatchers.Default)
    private var manager: NotificationManager? = null
    private var clearer: Job? = null

    /** What bitchat's notification manager needs to apply its rules and show one message. */
    internal data class Notice(
        val conversationID: String,
        val title: String,
        val text: String,
        val inBackground: Boolean,
        val openConversation: String?,
    )

    @VisibleForTesting
    internal var poster: (Context, Notice) -> Unit = ::post

    @VisibleForTesting
    internal var isInBackground: () -> Boolean = {
        !ProcessLifecycleOwner.get().lifecycle.currentState.isAtLeast(Lifecycle.State.STARTED)
    }

    /** A private message received by antenna, already stored in [contact]'s conversation. */
    fun antennaMessage(context: Context, contact: String, message: BitchatMessage) =
        show(context, contact, MeshmoLxmf.conversationName(contact), NotificationTextUtils.buildPrivateMessagePreview(message))

    /**
     * Someone I do not know wrote by antenna. One notification for them all, which neither
     * says who nor what: that waits for the app to be opened.
     */
    fun newRequest(context: Context) {
        if (BrandDemo.active || !isInBackground()) return
        runCatching { requestPoster(context.applicationContext) }
            .onFailure { Log.w(TAG, "Notification not shown: ${it.javaClass.simpleName}") }
    }

    /** The requests were opened, or none is left. */
    fun requestsRead(context: Context) {
        if (BrandDemo.active) return
        runCatching { NotificationManagerCompat.from(context).cancel(REQUESTS_ID) }
    }

    @VisibleForTesting
    internal var requestPoster: (Context) -> Unit = ::postRequest

    private fun postRequest(app: Context) {
        val system = NotificationManagerCompat.from(app)
        if (!system.areNotificationsEnabled()) return
        if (Build.VERSION.SDK_INT >= Build.VERSION_CODES.O) {
            system.createNotificationChannel(
                NotificationChannel(REQUESTS_CHANNEL, app.getString(R.string.brand_request_channel), SystemNotificationManager.IMPORTANCE_DEFAULT)
            )
        }
        val open = app.packageManager.getLaunchIntentForPackage(app.packageName)?.let {
            PendingIntent.getActivity(app, REQUESTS_ID, it, PendingIntent.FLAG_UPDATE_CURRENT or PendingIntent.FLAG_IMMUTABLE)
        }
        val notification = NotificationCompat.Builder(app, REQUESTS_CHANNEL)
            .setSmallIcon(R.drawable.ic_notification)
            .setContentTitle(app.getString(R.string.brand_request_notification_title))
            .setContentText(app.getString(R.string.brand_request_notification_text))
            .setContentIntent(open)
            .setCategory(NotificationCompat.CATEGORY_MESSAGE)
            .setAutoCancel(true)
            // A second stranger updates it without another sound.
            .setOnlyAlertOnce(true)
            .build()
        @Suppress("MissingPermission")
        system.notify(REQUESTS_ID, notification)
    }

    /** A line of [group], already stored. */
    internal fun groupLine(context: Context, group: MeshmoGroup, line: MeshmoGroupChatLine, nowMs: Long = System.currentTimeMillis()) {
        if (!isNewGroupLine(line, nowMs)) return
        show(context, group.conversationID, group.name, context.getString(R.string.brand_rooms_preview, line.senderName, line.content))
    }

    internal fun joinedGroup(context: Context, group: MeshmoGroup, text: String) =
        show(context, group.conversationID, group.name, text)

    internal fun isNewGroupLine(line: MeshmoGroupChatLine, nowMs: Long): Boolean =
        !line.own && nowMs - line.timestampMs <= GROUP_MAX_AGE_MS

    /**
     * Reply typed in a group's notification: a group has its own way out, not the private
     * message router. False when [conversationID] is not a group.
     */
    suspend fun replyToGroup(context: Context, conversationID: String, text: String): Boolean {
        if (!MeshmoGroups.isConversation(conversationID)) return false
        MeshmoGroups.intercept(context, conversationID, text) {}
        AppStateStore.setPrivateConversationRead(conversationID, true)
        NotificationManager.acknowledgeConversation(context, conversationID)
        return true
    }

    /** Panic wipe: the texts kept to group notifications go too. */
    @Synchronized
    fun forget() {
        clearer?.cancel()
        clearer = null
        manager?.clearAllNotifications()
        manager = null
    }

    private fun show(context: Context, conversationID: String, title: String, text: String) {
        if (BrandDemo.active) return
        runCatching {
            poster(context, Notice(conversationID, title, text, isInBackground(), AppStateStore.selectedPrivateChatPeer.value))
        }.onFailure { Log.w(TAG, "Notification not shown: ${it.javaClass.simpleName}") }
    }

    @Synchronized
    private fun post(context: Context, notice: Notice) {
        val shower = manager ?: create(context.applicationContext)
        shower.setAppBackgroundState(notice.inBackground)
        shower.setCurrentPrivateChatPeer(notice.openConversation)
        shower.showPrivateMessageNotification(notice.conversationID, notice.title, notice.text)
    }

    private fun create(app: Context): NotificationManager {
        val created = NotificationManager(app, NotificationManagerCompat.from(app))
        manager = created
        // An opened conversation is read: its next notification starts from nothing.
        clearer = scope.launch {
            AppStateStore.selectedPrivateChatPeer.collect { open -> open?.let(created::clearNotificationsForSender) }
        }
        return created
    }
}
