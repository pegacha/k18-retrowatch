package io.github.pegacha.retrowatch.protocol

/** First byte of every packet. Values come from the vendor app (see the BLE Protocol note). */
enum class Opcode(val code: Int) {
    TIME_SYNC(0x01),
    CURRENT_ACTIVITY(0x03),
    FIND_WATCH(0x04),
    BUTTON_EVENT(0x06),
    DEVICE_INFO(0x0C),
    NOTIFICATION(0x12),
    DEVICE_NAME(0x2C),
    MUSIC_CONTROL(0x33);

    companion object {
        fun fromCode(code: Int): Opcode? = entries.firstOrNull { it.code == code }
    }
}

/** Notification categories the watch knows; it may show a different icon for each. */
enum class NotificationType(val code: Int) {
    CALL(1),
    SMS(2),
    WECHAT(3),
    QQ(4),
    FACEBOOK(5),
    TWITTER(6),
    WHATSAPP(8),
    INSTAGRAM(12),
    YOUTUBE(16),
}
