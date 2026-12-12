package io.github.pegacha.retrowatch.notifications

import android.app.Notification
import android.service.notification.NotificationListenerService
import android.service.notification.StatusBarNotification
import android.provider.Telephony
import io.github.pegacha.retrowatch.RetroWatchApplication
import io.github.pegacha.retrowatch.protocol.NotificationType

/**
 * Receives the phone's notifications (once the user grants notification access in
 * system settings) and forwards them to the watch.
 */
class NotificationForwarder : NotificationListenerService() {

    private val watchManager get() = (application as RetroWatchApplication).watchManager

    /** Last text forwarded per notification, so updates that don't change the text aren't re-sent. */
    private val lastForwardedText = mutableMapOf<String, String>()

    override fun onNotificationPosted(notification: StatusBarNotification) {
        if (!shouldForward(notification)) return

        val text = formatText(notification.notification) ?: return
        if (lastForwardedText[notification.key] == text) return
        lastForwardedText[notification.key] = text

        watchManager.sendNotification(typeFor(notification), text)
    }

    override fun onNotificationRemoved(notification: StatusBarNotification) {
        lastForwardedText.remove(notification.key)
    }

    private fun shouldForward(notification: StatusBarNotification): Boolean {
        val isGroupSummary = (notification.notification.flags and Notification.FLAG_GROUP_SUMMARY) != 0
        return notification.packageName != packageName &&
            !notification.isOngoing &&
            !isGroupSummary
    }

    /** "Title: text", which is what the watch shows on its screen. */
    private fun formatText(notification: Notification): String? {
        val extras = notification.extras
        val title = extras.getCharSequence(Notification.EXTRA_TITLE)?.toString()?.trim()
        val body = (extras.getCharSequence(Notification.EXTRA_BIG_TEXT) ?: extras.getCharSequence(Notification.EXTRA_TEXT))
            ?.toString()
            ?.trim()

        return when {
            title.isNullOrEmpty() && body.isNullOrEmpty() -> null
            title.isNullOrEmpty() -> body
            body.isNullOrEmpty() -> title
            else -> "$title: $body"
        }
    }

    private fun typeFor(notification: StatusBarNotification): NotificationType {
        if (notification.notification.category == Notification.CATEGORY_CALL) {
            return NotificationType.CALL
        }
        if (notification.packageName == Telephony.Sms.getDefaultSmsPackage(this)) {
            return NotificationType.SMS
        }
        // Apps the watch has an icon for. Anything else is sent as SMS, which shows plain text.
        return APP_TYPES[notification.packageName] ?: NotificationType.SMS
    }

    private companion object {
        val APP_TYPES = mapOf(
            "com.whatsapp" to NotificationType.WHATSAPP,
            "com.instagram.android" to NotificationType.INSTAGRAM,
            "com.facebook.katana" to NotificationType.FACEBOOK,
            "com.facebook.orca" to NotificationType.FACEBOOK,
            "com.twitter.android" to NotificationType.TWITTER,
            "com.google.android.youtube" to NotificationType.YOUTUBE,
            "com.tencent.mm" to NotificationType.WECHAT,
        )
    }
}
