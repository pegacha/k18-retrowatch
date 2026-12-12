package io.github.pegacha.retrowatch.protocol

import java.time.DayOfWeek
import java.time.LocalTime

/** A daily period, such as "22:00 to 07:00". It may run past midnight. */
data class TimeWindow(val start: LocalTime, val end: LocalTime)

/**
 * One of the watch's [Alarm.SLOTS] alarms. No [days] means it rings once.
 * A [label] makes it an "event" alarm: the watch shows the text when it rings.
 */
data class Alarm(
    val slot: Int,
    val enabled: Boolean,
    val time: LocalTime,
    val days: Set<DayOfWeek> = emptySet(),
    val label: String = "",
) {
    companion object {
        const val SLOTS = 5
    }
}

/** A buzz after sitting still for a while, within [window], on [days]. */
data class SedentaryReminder(
    val enabled: Boolean,
    val window: TimeWindow,
    val days: Set<DayOfWeek>,
)

/** Reminders at set times of the day, e.g. to drink water. */
data class DailyReminders(val enabled: Boolean, val times: List<LocalTime>)

/** The user's body, which the watch uses for distance and calories, plus the daily step goal. */
data class UserProfile(
    val age: Int,
    val isMale: Boolean,
    val heightCm: Int,
    val weightKg: Int,
    val stepGoal: Int,
)

/** What a live measurement measures, with the vendor app's codes. */
enum class MeasureKind(val code: Int) {
    STOP(0),
    HEART_RATE(1),
    BLOOD_PRESSURE(2),
    BLOOD_OXYGEN(4),
}

/** Menu languages, with the codes the vendor app sends. */
enum class WatchLanguage(val code: Int, val languageTag: String) {
    ENGLISH(0, "en"),
    CHINESE(1, "zh"),
    SPANISH(2, "es"),
    FRENCH(3, "fr"),
    GERMAN(4, "de"),
    JAPANESE(5, "ja"),
    ITALIAN(6, "it"),
    PORTUGUESE(7, "pt"),
    RUSSIAN(8, "ru"),
    ARABIC(9, "ar"),
    TRADITIONAL_CHINESE(10, "zh-TW"),
    KOREAN(11, "ko"),
    THAI(12, "th"),
    POLISH(13, "pl"),
    PERSIAN(14, "fa"),
    DANISH(15, "da"),
    FINNISH(16, "fi"),
    DUTCH(17, "nl"),
    CZECH(18, "cs"),
    ROMANIAN(19, "ro"),
    NORWEGIAN(20, "nn"),
    SWEDISH(21, "sv"),
    SLOVAK(22, "sk"),
    TURKISH(23, "tr"),
    UKRAINIAN(24, "uk"),
    GREEK(25, "el"),
    HUNGARIAN(26, "hu"),
    VIETNAMESE(27, "vi"),
    INDONESIAN(28, "in"),
}
