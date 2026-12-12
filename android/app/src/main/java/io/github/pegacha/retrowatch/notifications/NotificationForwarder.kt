package io.github.pegacha.retrowatch.notifications

import android.app.Notification
import android.service.notification.NotificationListenerService
import android.service.notification.StatusBarNotification
import android.provider.Telephony
import io.github.pegacha.retrowatch.RetroWatchApplication
import io.github.pegacha.retrowatch.protocol.NotificationType
import io.github.pegacha.retrowatch.protocol.WatchText

/**
 * Receives the phone's notifications (once the user grants notification access in
 * system settings) and forwards them to the watch.
 */
class NotificationForwarder : NotificationListenerService() {

    private val watchManager get() = (application as RetroWatchApplication).watchManager
    private val notificationApps get() = (application as RetroWatchApplication).notificationApps

    /** Last text forwarded per notification, so updates that don't change the text aren't re-sent. */
    private val lastForwardedText = mutableMapOf<String, String>()

    override fun onNotificationPosted(notification: StatusBarNotification) {
        if (!shouldForward(notification)) return
        notificationApps.recordSeen(notification.packageName)
        if (!notificationApps.isForwarded(notification.packageName)) return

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

    /** "Title: text", which is what the watch shows on its screen. Emoji are removed (no font for them). */
    private fun formatText(notification: Notification): String? {
        val extras = notification.extras
        val title = extras.getCharSequence(Notification.EXTRA_TITLE)
            ?.let { WatchText.removeEmoji(it.toString()) }
        val body = (extras.getCharSequence(Notification.EXTRA_BIG_TEXT) ?: extras.getCharSequence(Notification.EXTRA_TEXT))
            ?.let { WatchText.removeEmoji(it.toString()) }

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
        // Anything else goes out as SMS, which is known to show. The vendor app uses OTHER (100)
        // instead; switch once OTHER is confirmed on this watch.
        return APP_TYPES[notification.packageName] ?: NotificationType.SMS
    }

    private companion object {
        // Package names the vendor app recognises, plus a few obvious ones.
        val APP_TYPES = mapOf(
            "com.whatsapp" to NotificationType.WHATSAPP,
            "com.instagram.android" to NotificationType.INSTAGRAM,
            "com.facebook.katana" to NotificationType.FACEBOOK,
            "com.facebook.orca" to NotificationType.MESSENGER,
            "com.twitter.android" to NotificationType.TWITTER,
            "com.google.android.youtube" to NotificationType.YOUTUBE,
            "com.google.android.gm" to NotificationType.GMAIL,
            "com.tencent.mm" to NotificationType.WECHAT,
            "com.tencent.mobileqq" to NotificationType.QQ,
            "com.tencent.qqlite" to NotificationType.QQ,
            "com.skype.raider" to NotificationType.SKYPE,
            "com.skype.rover" to NotificationType.SKYPE,
            "com.snapchat.android" to NotificationType.SNAPCHAT,
            "com.linkedin.android" to NotificationType.LINKEDIN,
            "jp.naver.line.android" to NotificationType.LINE,
            "com.kakao.talk" to NotificationType.KAKAOTALK,
            "com.zing.zalo" to NotificationType.ZALO,
            "org.telegram.messenger" to NotificationType.TELEGRAM,
            "com.pinterest" to NotificationType.PINTEREST,
            "com.amazon.mShop.android.shopping" to NotificationType.AMAZON,
            "com.vimeo.android.videoapp" to NotificationType.VIMEO,
        )
    }
}
