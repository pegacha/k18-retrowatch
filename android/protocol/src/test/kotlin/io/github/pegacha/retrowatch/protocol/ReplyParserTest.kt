package io.github.pegacha.retrowatch.protocol

import java.time.LocalDateTime
import org.junit.Assert.assertEquals
import org.junit.Assert.assertTrue
import org.junit.Test

/** Input bytes are real replies from the watch (firmware 0x0AF6), captured 2026-12-12, with a stand-in MAC address. */
class ReplyParserTest {

    @Test
    fun parsesDeviceInfo() {
        val reply = ReplyParser.parse(bytes("0C F6 0A AA BB CC 11 22 33 00 18 01 01 00 00 00 00 00 00 00"))

        assertEquals(
            WatchReply.DeviceInfo(
                firmwareVersion = 2806,
                macAddress = "AA:BB:CC:11:22:33",
                bandType = 24,
                bleType = 1,
                screenSize = 1,
                supportsCustomDial = false,
            ),
            reply,
        )
    }

    @Test
    fun parsesTimeEcho() {
        val reply = ReplyParser.parse(bytes("01 17 8E 1D 6B 2D 00 00 00 00 00 00 00 00 00 00 00 00 00 00"))

        assertEquals(WatchReply.TimeEcho(LocalDateTime.of(2026, 12, 12, 18, 10, 31)), reply)
    }

    @Test
    fun parsesEmptyActivitySummary() {
        val reply = ReplyParser.parse(bytes("03 64 8E 1D 6B 00 00 00 00 00 00 00 00 00 00 00 00 00 00 00"))

        assertEquals(
            WatchReply.ActivitySummary(
                watchTime = LocalDateTime.of(2026, 12, 12, 18, 11, 48),
                steps = 0,
                distance = 0,
                calories = 0,
                totalSleepMinutes = 0,
                lightSleepMinutes = 0,
                deepSleepMinutes = 0,
            ),
            reply,
        )
    }

    @Test
    fun parsesStepsLittleEndian() {
        // 1234 steps = 0x0004D2 -> D2 04 00
        val reply = ReplyParser.parse(bytes("03 64 8E 1D 6B D2 04 00 00 00 00 00 00 00 00 00 00 00 00 00"))

        assertEquals(1234, (reply as WatchReply.ActivitySummary).steps)
    }

    @Test
    fun unknownOpcodeKeepsRawBytes() {
        val reply = ReplyParser.parse(bytes("7F 01 02"))

        assertTrue(reply is WatchReply.Unknown)
        assertEquals("7F 01 02", (reply as WatchReply.Unknown).hex)
    }

    private fun bytes(hex: String): ByteArray =
        hex.split(" ").map { it.toInt(16).toByte() }.toByteArray()
}
