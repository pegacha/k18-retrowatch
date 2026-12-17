package io.github.pegacha.retrowatch.protocol

import org.junit.Assert.assertArrayEquals
import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertTrue
import org.junit.Test

/**
 * Carrying on an update after a lost link ([TelinkOta.resumeIndex]), against [ModelWatch]. The
 * watch has received [received] packets; Android had confirmed [confirmed], some of them still
 * in its queue when the link went.
 */
class UpdateResumeTest {

    private val packets = TelinkOta.allPackets(image(0x4000))
    private val complete = ModelWatch().receive(packets)

    @Test
    fun theUninterruptedSendIsAccepted() {
        assertTrue(complete.accepted)
    }

    @Test
    fun carryingOnAfterADropIsAccepted() {
        for (received in listOf(1, 2, 3, 100, 500, packets.size - 3)) {
            for (queued in listOf(0, 1, 20, TelinkOta.RESUME_BACKTRACK - 1)) {
                val result = ModelWatch().receive(resumed(received, received + queued))

                assertTrue("received $received, queued $queued", result.accepted)
                assertArrayEquals("received $received, queued $queued", complete.flash, result.flash)
            }
        }
    }

    @Test
    fun moreLostThanTheBacktrackIsAGapTheWatchRefuses() {
        val result = ModelWatch().receive(resumed(500, 500 + TelinkOta.RESUME_BACKTRACK + 2))

        assertFalse(result.accepted)
    }

    @Test
    fun sendingTheStartPacketAgainWouldBreakIt() {
        val stream = packets.take(500) + listOf(TelinkOta.START) + packets.drop(500)

        assertFalse(ModelWatch().receive(stream).accepted)
    }

    @Test
    fun neverGoesBackToTheStartPacket() {
        assertEquals(1, TelinkOta.resumeIndex(0))
        assertEquals(1, TelinkOta.resumeIndex(1))
        assertEquals(1, TelinkOta.resumeIndex(TelinkOta.RESUME_BACKTRACK))
        assertEquals(36, TelinkOta.resumeIndex(100))
    }

    /** What the watch sees: the packets it got before the drop, then the send carried on. */
    private fun resumed(received: Int, confirmed: Int): List<ByteArray> =
        packets.take(received) + packets.drop(TelinkOta.resumeIndex(confirmed))

    /** A packed image as pack.py makes it: CRC check on, size field, CRC-32 at the end. */
    private fun image(length: Int): ByteArray {
        val raw = ByteArray(length) { (it * 7).toByte() }
        "KNLT".toByteArray().copyInto(raw, 8)
        raw[6] = 0x5D
        raw[7] = 0x02
        val size = raw.size + 4
        for (i in 0 until 4) raw[0x18 + i] = (size shr (8 * i)).toByte()
        val crc = FirmwareImage.telinkCrc32(raw, raw.size)
        return raw + ByteArray(4) { (crc shr (8 * it)).toByte() }
    }
}
