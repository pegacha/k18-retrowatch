package io.github.pegacha.retrowatch.protocol

/** First byte of every packet. Values come from the vendor app (see the BLE Protocol note). */
enum class Opcode(val code: Int) {
    TIME_SYNC(0x01),
    CURRENT_ACTIVITY(0x03),
    FIND_WATCH(0x04),
    BUTTON_EVENT(0x06),
    BATTERY(0x0B),
    DEVICE_INFO(0x0C),
    DATA_DAYS(0x0F),
    NOTIFICATION(0x12),
    WEATHER(0x1D),
    DAY_HISTORY(0x24),
    DEVICE_NAME(0x2C),
    MUSIC_CONTROL(0x33);

    companion object {
        /** A reply with this bit set means the command failed or had no data. */
        const val FAILURE_FLAG = 0x80

        fun fromCode(code: Int): Opcode? = entries.firstOrNull { it.code == code }
    }
}

/**
 * Notification categories, from the vendor app's CommandManager.MASSAGE_*_ID constants.
 * The watch may show a different icon for each; which icons this firmware actually has is untested.
 */
enum class NotificationType(val code: Int) {
    CALL(1),
    SMS(2),
    WECHAT(3),
    QQ(4),
    MESSENGER(5),
    SKYPE(6),
    TWITTER(7),
    WHATSAPP(8),
    Q365(9),
    ANDDO(10),
    SYSTEM_REMINDER(11),
    INSTAGRAM(12),
    AMAZON(13),
    SNAPCHAT(14),
    GMAIL(15),
    YOUTUBE(16),
    FACEBOOK(17),
    LINKEDIN(18),
    LINE(19),
    VIMEO(20),
    PINTEREST(21),
    KAKAOTALK(23),
    ZALO(24),
    TELEGRAM(25),

    /** What the vendor app sends for any other app. */
    OTHER(100),
}
