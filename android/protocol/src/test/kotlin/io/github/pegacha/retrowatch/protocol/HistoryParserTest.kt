package io.github.pegacha.retrowatch.protocol

import java.time.LocalDateTime
import org.junit.Assert.assertEquals
import org.junit.Assert.assertTrue
import org.junit.Test

/** Input bytes are real replies from the watch (firmware 0x0AF6), captured 2026-12-12. */
class HistoryParserTest {

    @Test
    fun parsesDataDaysMask() {
        assertEquals(WatchReply.DataDays(listOf(0)), ReplyParser.parse(bytes("0F 01 00 00 00")))
        assertEquals(WatchReply.DataDays(listOf(1, 8, 31)), ReplyParser.parse(bytes("0F 02 01 00 80")))
    }

    @Test
    fun parsesStepRecord() {
        val record = ReplyParser.parse(bytes("24 2C 96 1D 6B 24 00 16 00 02 00 00 00 00 00 00 00 00 00 00"))
            as WatchReply.HistoryRecord

        assertEquals(LocalDateTime.of(2026, 12, 12, 18, 45), record.slotStart)
        assertEquals(36, record.steps)
        assertEquals(22, record.distance)
        assertEquals(2, record.calories)
        assertTrue(record.sleepByMinute.isEmpty())
    }

    @Test
    fun parsesHealthReadings() {
        val record = ReplyParser.parse(bytes("24 24 8F 1D 6B 00 00 00 00 00 00 00 00 00 00 00 55 76 49 62"))
            as WatchReply.HistoryRecord

        assertEquals(85, record.heartRate)
        assertEquals(118, record.systolic)
        assertEquals(73, record.diastolic)
        assertEquals(98, record.bloodOxygen)
    }

    @Test
    fun theLastSlotEndsTheDay() {
        val record = ReplyParser.parse(bytes("24 7C DC 1D 6B 00 00 00 00 00 00 00 00 00 00 00 00 00 00 00"))
            as WatchReply.HistoryRecord

        assertTrue(record.isLastOfDay)
    }

    @Test
    fun decodesSleepTwoBitsPerMinute() {
        // 0xE4 = 11 10 01 00: minutes 1-4 are awake, light, restless, deep.
        val record = ReplyParser.parse(bytes("24 7C DC 1D 6B 00 00 00 00 00 00 E4 FF 00 15 00 00 00 00 00"))
            as WatchReply.HistoryRecord

        val expected = listOf(SleepState.AWAKE, SleepState.LIGHT, SleepState.RESTLESS, SleepState.DEEP) +
            List(4) { SleepState.DEEP } + List(4) { SleepState.AWAKE } + List(3) { SleepState.LIGHT }
        assertEquals(expected, record.sleepByMinute)
    }

    @Test
    fun parsesLiveMeasurement() {
        // Captured from the KW18 while it was measuring.
        assertEquals(WatchReply.Measurement(70, 110, 69, 98), ReplyParser.parse(bytes("38 01 05 46 6E 45 62")))
    }

    @Test
    fun highBitRepliesAreFailures() {
        assertEquals(WatchReply.Failure(0x24), ReplyParser.parse(bytes("A4 FF")))
        assertEquals(WatchReply.Failure(0x17), ReplyParser.parse(bytes("97")))
    }

    @Test
    fun parsesPushedBatteryAndMusicKeys() {
        assertEquals(WatchReply.BatteryLevel(39, charging = false), ReplyParser.parse(bytes("0B 27")))
        assertEquals(WatchReply.BatteryLevel(38, charging = true), ReplyParser.parse(bytes("0B 26 01")))
        assertEquals(WatchReply.MusicControl(MusicKey.NEXT), ReplyParser.parse(bytes("33 03")))
    }

    private fun bytes(hex: String): ByteArray =
        hex.split(" ").map { it.toInt(16).toByte() }.toByteArray().copyOf(20)

    @Test
    fun parsesRejectCall() {
        assertEquals(WatchReply.RejectCall, ReplyParser.parse(bytes("1F")))
    }
}
