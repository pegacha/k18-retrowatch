package io.github.pegacha.retrowatch.protocol

import org.junit.Assert.assertArrayEquals
import org.junit.Assert.assertEquals
import org.junit.Assert.assertTrue
import org.junit.Test

/** Packets laid out as firmware/common/maintenance.c and firmware/dumper/dump_service.c build them. */
class DumperTest {

    @Test
    fun updatePacketsMatchTheVendorApp() {
        // CRC values computed with firmware/dumper/test/test_pack.py.
        val packets = TelinkOta.dataPackets(ByteArray(16) { it.toByte() } + ByteArray(1))

        assertEquals("00 00 00 01 02 03 04 05 06 07 08 09 0A 0B 0C 0D 0E 0F 7B F3", packets[0].toHex())
        assertEquals("01 00 00" + " FF".repeat(15) + " " + crcHex(packets[1]), packets[1].toHex())
        assertEquals(0x0FD3, TelinkOta.crc16(byteArrayOf(0x34, 0x12) + ByteArray(16) { 0xFF.toByte() }))
    }

    @Test
    fun anUpdateIsSentAsTheVendorAppSendsIt() {
        val packets = TelinkOta.allPackets(ByteArray(0x1234))

        assertEquals("01 FF", packets.first().toHex())
        assertEquals((0x1234 + 15) / 16 + 3, packets.size)
        assertTrue(packets.drop(1).dropLast(2).all { it.size == 20 })
        assertEquals("02 FF 23 01 DC FE", packets[packets.size - 2].toHex())
        assertEquals("02 FF", packets.last().toHex())
    }

    @Test
    fun statusReply() {
        val packet = bytes("60 02 00 01 01 00 00 02 00 00 00 00 A0 01 78 56 34 12 00 01")

        val status = ReplyParser.parse(packet) as DumperReply.Status

        assertEquals(RestoreState.DONE, status.state)
        assertEquals(RestoreError.OK, status.error)
        assertTrue(status.resumed)
        assertEquals(0x20000, status.ownBank)
        assertEquals(0, status.stockBank)
        assertEquals(0x1A000, status.stockSize)
        assertEquals(0x12345678, status.backupCrc)
        assertEquals(false, status.updateAllowed)
        assertEquals(1, status.protocolVersion)
    }

    @Test
    fun keptRetroWatchStatus() {
        // State 4 (kept), byte 18: can go back and can keep, updates closed; protocol version 2.
        val status = ReplyParser.parse(bytes("60 04 00 00 01 00 00 02 00 00 00 E4 B9 01 78 56 34 12 06 02")) as DumperReply.Status

        assertTrue(status.kept)
        assertTrue(status.canGoBack)
        assertTrue(status.canKeep)
        assertEquals(false, status.updateAllowed)
        assertEquals(false, status.onTrial)
        assertEquals(2, status.protocolVersion)
    }

    @Test
    fun retroWatchUpdateReplies() {
        val keep = ReplyParser.parse(bytes("6B 00" + " 00".repeat(18))) as DumperReply.KeepResult
        assertEquals(RestoreError.OK, keep.error)

        val back = ReplyParser.parse(bytes("6C 10" + " 00".repeat(18))) as DumperReply.GoBackResult
        assertEquals(RestoreError.NO_PREVIOUS_COPY, back.error)

        val erasing = ReplyParser.parse(bytes("6D 00 02 0B 1C" + " 00".repeat(15))) as DumperReply.UpdatePreparation
        assertEquals(DumperReply.UpdatePreparation(RestoreError.OK, UpdateGate.PREPARING, 11, 28), erasing)
        assertEquals(false, erasing.ready)
        val ready = ReplyParser.parse(bytes("6D 00 01 1C 1C" + " 00".repeat(15))) as DumperReply.UpdatePreparation
        assertTrue(ready.ready)

        val refused = ReplyParser.parse(bytes("ED 01" + " 00".repeat(18))) as DumperReply.Refused
        assertEquals(DumperCommands.UPDATE, refused.opcode)
    }

    @Test
    fun flashDataAndCrc() {
        val data = ReplyParser.parse(bytes("61 10 32 07 " + "AB ".repeat(16))) as DumperReply.FlashData
        assertEquals(0x073210, data.address)
        assertArrayEquals(ByteArray(16) { 0xAB.toByte() }, data.data)

        val crc = ReplyParser.parse(bytes("62 00 F0 07 00 10 00 EF BE AD DE 00 00 00 00 00 00 00 00 00")) as DumperReply.FlashCrc
        assertEquals(DumperReply.FlashCrc(0x07F000, 0x1000, 0xDEADBEEF.toInt()), crc)
    }

    @Test
    fun probeReplies() {
        val pins = ReplyParser.parse(bytes("64 01 02 03 04 05 11 12 13 14 15 21 22 23 24 25 00 00 00 00")) as DumperReply.Pins
        assertEquals(DumperReply.PortState(0x11, 0x12, 0x13, 0x14, 0x15), pins.ports[1])

        val change = ReplyParser.parse(bytes("6A 80 00 01 10 27 00 00 00 00 00 00 00 00 00 00 00 00 00 00")) as DumperReply.PinsChanged
        assertEquals(listOf(0x80, 0, 1), change.levels)
        assertEquals(10_000L, change.timeMs)

        val scan = ReplyParser.parse(bytes("66 02 18 6A 00 00 00 00 00 00 00 00 00 00 00 00 00 00 00 00")) as DumperReply.I2cDevices
        assertEquals(listOf(0x18, 0x6A), scan.addresses)

        val read = ReplyParser.parse(bytes("67 18 0F 02 33 44 00 00 00 00 00 00 00 00 00 00 00 00 00 00")) as DumperReply.I2cData
        assertEquals(DumperReply.I2cData(0x18, 0x0F, listOf(0x33, 0x44)), read)

        val ids = ReplyParser.parse(bytes("69 C8 60 13 16 53 01 02 03 04 05 06 07 08 09 0A 0B 0C 0D 0E")) as DumperReply.ChipIds
        assertEquals(0x5316, ids.chipId)
        assertEquals(512 * 1024, ids.flashSize)
        assertEquals("0102030405060708090a0b0c0d0e", ids.flashUniqueId.lowercase())
    }

    @Test
    fun refusalsKeepTheirReason() {
        val refused = ReplyParser.parse(bytes("E6 03" + " 00".repeat(18))) as DumperReply.Refused
        assertEquals(DumperCommands.I2C_SCAN, refused.opcode)
        assertEquals("no answer", refused.probeError)
        // The stock firmware's own failures are untouched.
        assertEquals(WatchReply.Failure(Opcode.DAY_HISTORY.code), ReplyParser.parse(bytes("A4 00")))
    }

    @Test
    fun commands() {
        assertEquals("61 00 F0 07 00 01" + " 00".repeat(14), DumperCommands.readFlash(0x07F000, 256).toHex())
        assertEquals("62 00 F0 07 00 10 00" + " 00".repeat(13), DumperCommands.flashCrc(0x07F000, 0x1000).toHex())
        assertEquals("67 0C 0D 18 0F 02" + " 00".repeat(14), DumperCommands.i2cRead(12, 13, 0x18, 0x0F, 2).toHex())
        assertEquals("PC7", DumperCommands.pinName(DumperCommands.SWS_PIN))
        assertEquals("PA0", DumperCommands.pinName(0))
    }

    private fun crcHex(packet: ByteArray): String {
        val crc = TelinkOta.crc16(packet, 18)
        return "%02X %02X".format(crc and 0xFF, crc shr 8)
    }

    private fun bytes(hex: String): ByteArray =
        hex.trim().split(" ").filter { it.isNotEmpty() }.map { it.toInt(16).toByte() }.toByteArray()
}
