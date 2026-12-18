package io.github.pegacha.retrowatch.protocol

import java.time.DayOfWeek
import java.time.LocalTime
import org.junit.Assert.assertEquals
import org.junit.Test

/** Expected bytes follow the vendor app's CommandManager. */
class SettingsCommandsTest {

    private val night = TimeWindow(LocalTime.of(22, 30), LocalTime.of(7, 0))

    @Test
    fun screenOnTimeIsClampedToWhatTheWatchShows() {
        assertEquals("2A 01 0F", WatchCommands.screenOnTime(15).prefixHex(3))
        assertEquals("2A 01 05", WatchCommands.screenOnTime(2).prefixHex(3))
        assertEquals("2A 01 1E", WatchCommands.screenOnTime(60).prefixHex(3))
    }

    @Test
    fun weekdayAlarm() {
        val alarm = Alarm(
            slot = 1,
            enabled = true,
            time = LocalTime.of(7, 15),
            days = setOf(DayOfWeek.MONDAY, DayOfWeek.FRIDAY, DayOfWeek.SUNDAY),
        )

        val packets = WatchCommands.alarm(alarm)

        assertEquals(1, packets.size)
        //                 slot type h  m  Su Mo Tu We Th Fr Sa once
        assertEquals("0D 01 01 07 0F 01 01 00 00 00 01 00 00", packets[0].prefixHex(13))
    }

    @Test
    fun oneOffAlarmWithLabel() {
        val alarm = Alarm(slot = 0, enabled = true, time = LocalTime.of(18, 0), label = "Pills")

        val packets = WatchCommands.alarm(alarm)

        assertEquals("0D 00 02 12 00 00 00 00 00 00 00 00 01", packets[0].prefixHex(13))
        assertEquals("1C 00 FE FF 00 50 00 69 00 6C 00 6C 00 73 00 00", packets[1].prefixHex(16))
    }

    @Test
    fun disabledAlarmHasTypeZero() {
        val packets = WatchCommands.alarm(Alarm(slot = 4, enabled = false, time = LocalTime.of(6, 0)))

        assertEquals("0D 04 00 06 00", packets[0].prefixHex(5))
    }

    @Test
    fun longAlarmLabelIsCut() {
        val packets = WatchCommands.alarm(Alarm(0, true, LocalTime.NOON, label = "Take the bins out"))

        // 2 header bytes + BOM + 8 characters = 20 bytes, the whole packet.
        assertEquals(20, packets[1].size)
        assertEquals("00 65", packets[1].copyOfRange(18, 20).toHex()) // "e", the 8th character
    }

    @Test
    fun sedentaryReminderDaysStartOnSunday() {
        val reminder = SedentaryReminder(
            enabled = true,
            window = TimeWindow(LocalTime.of(9, 0), LocalTime.of(18, 0)),
            days = setOf(DayOfWeek.SUNDAY, DayOfWeek.MONDAY, DayOfWeek.SATURDAY),
        )

        assertEquals("08 08 07 00 00 09 00 12 00 01 43", WatchCommands.sedentaryReminder(reminder).prefixHex(11))
    }

    @Test
    fun timeWindows() {
        assertEquals("09 00 00 00 00 16 1E 07 00 01", WatchCommands.sleepWindow(true, night).prefixHex(10))
        assertEquals("21 01 16 1E 07 00", WatchCommands.doNotDisturb(true, night).prefixHex(6))
        assertEquals("1B 00 16 1E 07 00", WatchCommands.raiseToWake(false, night).prefixHex(6))
    }

    @Test
    fun userProfile() {
        val profile = UserProfile(age = 30, isMale = false, heightCm = 170, weightKg = 62, stepGoal = 8000)

        assertEquals(
            "02 9E AA 3E 00 00 00 00 00 00 00 00 00 00 1F 40 00 01 00 00",
            WatchCommands.userProfile(profile).toHex(),
        )
    }

    @Test
    fun simpleSwitches() {
        assertEquals("15 01", WatchCommands.hourFormat(twelveHour = true).prefixHex(2))
        assertEquals("1A 07", WatchCommands.language(WatchLanguage.PORTUGUESE).prefixHex(2))
        assertEquals("05 01", WatchCommands.disconnectAlert(true).prefixHex(2))
    }

    @Test
    fun waterRemindersAreSortedWithTheHourTopBitSet() {
        val reminders = DailyReminders(true, listOf(LocalTime.of(14, 30), LocalTime.of(8, 30)))

        assertEquals("27 00 01 88 1E 8E 1E 00", WatchCommands.waterReminders(reminders).prefixHex(8))
    }

    @Test
    fun disabledRemindersSendNoTimes() {
        val reminders = DailyReminders(false, listOf(LocalTime.of(10, 0)))

        assertEquals("27 00 00 00 00", WatchCommands.waterReminders(reminders).prefixHex(5))
        assertEquals("31 01 00 00 00", WatchCommands.breathingReminders(reminders).prefixHex(5))
    }

    @Test
    fun breathingRemindersKeepAtMostFive() {
        val times = (8..20 step 2).map { LocalTime.of(it, 0) } // 7 times
        val packet = WatchCommands.breathingReminders(DailyReminders(true, times))

        assertEquals("31 01 01 88 00 8A 00 8C 00 8E 00 90 00 00", packet.prefixHex(14))
    }

    @Test
    fun heartRateAlarmAndAutoMeasure() {
        assertEquals("32 01 B4", WatchCommands.heartRateAlarm(true, 180).prefixHex(3))
        assertEquals("32 00 00", WatchCommands.heartRateAlarm(false, 180).prefixHex(3))
        assertEquals("19 00 00 00 00 01 1E", WatchCommands.autoMeasure(true, 30).prefixHex(7))
        assertEquals("38 01 05", WatchCommands.liveReadings(true, 5).prefixHex(3))
    }

    private fun ByteArray.prefixHex(length: Int): String = copyOf(length).toHex()
}
