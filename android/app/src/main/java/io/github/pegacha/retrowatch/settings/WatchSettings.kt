package io.github.pegacha.retrowatch.settings

import io.github.pegacha.retrowatch.protocol.Alarm
import io.github.pegacha.retrowatch.protocol.SedentaryReminder
import io.github.pegacha.retrowatch.protocol.TimeWindow
import io.github.pegacha.retrowatch.protocol.UserProfile
import io.github.pegacha.retrowatch.protocol.WatchCommands
import io.github.pegacha.retrowatch.protocol.WatchLanguage
import java.time.DayOfWeek
import java.time.LocalTime
import java.util.Locale

/** A switch plus the hours it applies to. */
data class ScheduledSwitch(val enabled: Boolean, val window: TimeWindow)

/** Everything the app can set on the watch. Defaults follow the vendor app's. */
data class WatchSettings(
    val twelveHourClock: Boolean = false,
    val language: WatchLanguage = phoneLanguage(),
    val raiseToWake: ScheduledSwitch = ScheduledSwitch(false, TimeWindow(LocalTime.of(8, 0), LocalTime.of(22, 0))),
    val doNotDisturb: ScheduledSwitch = ScheduledSwitch(false, TimeWindow(LocalTime.of(22, 0), LocalTime.of(7, 0))),
    val sleepTracking: ScheduledSwitch = ScheduledSwitch(true, TimeWindow(LocalTime.of(21, 0), LocalTime.of(9, 0))),
    val sedentaryReminder: SedentaryReminder = SedentaryReminder(
        enabled = false,
        window = TimeWindow(LocalTime.of(9, 0), LocalTime.of(18, 0)),
        days = DayOfWeek.entries.toSet(),
    ),
    val disconnectAlert: Boolean = false,
    val profile: UserProfile = UserProfile(age = 30, isMale = true, heightCm = 170, weightKg = 70, stepGoal = 8000),
    val alarms: List<Alarm> = List(Alarm.SLOTS) { slot -> Alarm(slot, enabled = false, time = LocalTime.of(7, 0)) },
) {
    /** All the packets that put these settings on the watch. */
    fun toPackets(): List<ByteArray> = buildList {
        add(WatchCommands.hourFormat(twelveHourClock))
        add(WatchCommands.language(language))
        add(WatchCommands.raiseToWake(raiseToWake.enabled, raiseToWake.window))
        add(WatchCommands.doNotDisturb(doNotDisturb.enabled, doNotDisturb.window))
        add(WatchCommands.sleepWindow(sleepTracking.enabled, sleepTracking.window))
        add(WatchCommands.sedentaryReminder(sedentaryReminder))
        add(WatchCommands.disconnectAlert(disconnectAlert))
        add(WatchCommands.userProfile(profile))
        alarms.forEach { addAll(WatchCommands.alarm(it)) }
    }

    companion object {
        /** The watch language matching the phone's, or English. */
        fun phoneLanguage(): WatchLanguage {
            val locale = Locale.getDefault()
            return WatchLanguage.entries.firstOrNull { it.languageTag == locale.toLanguageTag() }
                ?: WatchLanguage.entries.firstOrNull { it.languageTag == locale.language }
                ?: WatchLanguage.ENGLISH
        }
    }
}
