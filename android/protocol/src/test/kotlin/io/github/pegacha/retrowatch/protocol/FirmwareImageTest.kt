package io.github.pegacha.retrowatch.protocol

import org.junit.Assert.assertArrayEquals
import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertTrue
import org.junit.Test

/**
 * The image checks, against pack.py's output for the same synthetic image (expected values
 * computed with firmware/dumper/pack.py), and against a model of the watch's update code.
 */
class FirmwareImageTest {

    @Test
    fun acceptsWhatPackPyMakes() {
        val image = FirmwareImage.from(packed(raw()))

        assertEquals(148, image.size)
        assertEquals("EA B7 B0 8B", image.bytes().takeLast(4).toByteArray().toHex())
        assertTrue(image.isDumper)
        assertTrue(image.isOurs)
        assertTrue(image.hasIdentityBlock)
    }

    @Test
    fun recognisesRetroWatch() {
        val raw = raw()
        "KW18-retro-\u00e5".toByteArray(Charsets.ISO_8859_1).copyInto(raw, 0x40)
        val image = FirmwareImage.from(packed(raw))

        assertFalse(image.isDumper)
        assertTrue(image.isRetroWatch)
        assertTrue(image.isOurs)
        val filled = image.withIdentity("AA:BB:CC:11:22:33", hex(STOCK_DEVICE_INFO))
        assertTrue(ModelWatch().receive(TelinkOta.allPackets(filled.bytes())).accepted)
    }

    @Test
    fun theWatchAcceptsThePackets() {
        val image = FirmwareImage.from(packed(raw()))

        val result = ModelWatch().receive(TelinkOta.allPackets(image.bytes()))

        assertTrue(result.accepted)
        assertEquals('K'.code.toByte(), result.flash[8])
    }

    @Test
    fun refusesADamagedImage() {
        val bytes = packed(raw())
        bytes[0x30] = (bytes[0x30].toInt() xor 1).toByte()

        assertRefused(bytes, "damaged")
        assertFalse(ModelWatch().receive(TelinkOta.allPackets(bytes)).accepted)
    }

    @Test
    fun refusesTheCheckWithoutItsSecondByte() {
        // What pack.py made before 2026-12-14: the KW18 restarted at the first packet.
        val bytes = packed(raw())
        bytes[7] = 0
        assertFalse(ModelWatch().receive(TelinkOta.allPackets(bytes)).accepted)
        assertRefused(bytes, "Byte 7")
    }

    @Test
    fun refusesAnUnpackedBuild() {
        assertRefused(raw(), "no CRC check")
    }

    @Test
    fun refusesSomethingElse() {
        assertRefused(ByteArray(200), "no KNLT")
    }

    @Test
    fun refusesAWrongSizeField() {
        val bytes = packed(raw()) + ByteArray(16)
        assertRefused(bytes, "doesn't match the file")
    }

    @Test
    fun identityMatchesPackPy() {
        val image = FirmwareImage.from(packed(raw()))

        val filled = image.withIdentity("AA:BB:CC:11:22:33", hex(STOCK_DEVICE_INFO), reportedVersion = 1)

        val bytes = filled.bytes()
        assertEquals(
            "01332211ccbbaa0c0100aabbcc1122330018010100000000000000",
            bytes.copyOfRange(0x58, 0x58 + 27).joinToString("") { "%02x".format(it) },
        )
        assertEquals("FC 27 79 4A", bytes.takeLast(4).toByteArray().toHex())
        assertTrue(ModelWatch().receive(TelinkOta.allPackets(bytes)).accepted)
        // The original is left alone.
        assertEquals(0xFF.toByte(), image.bytes()[0x58])
    }

    @Test
    fun identityNeedsTheDeviceInfoReply() {
        val image = FirmwareImage.from(packed(raw()))

        assertRefused({ image.withIdentity("AA:BB:CC:11:22:33", ByteArray(20)) }, "device information")
    }

    /**
     * The real packed dumper, when DUMPER_IMAGE names it (it isn't in the repo: it holds
     * Telink's library code). Run before sending an image to the watch.
     */
    @Test
    fun realDumperImage() {
        val path = System.getenv("DUMPER_IMAGE") ?: return
        val image = FirmwareImage.from(java.io.File(path).readBytes())
        assertTrue(image.isDumper)
        assertTrue(image.hasIdentityBlock)

        val filled = image.withIdentity("AA:BB:CC:11:22:33", hex(STOCK_DEVICE_INFO))
        val result = ModelWatch().receive(TelinkOta.allPackets(filled.bytes()))

        assertTrue(result.accepted)
        println("DUMPER_IMAGE accepted: ${image.size} bytes, ${TelinkOta.dataPackets(filled.bytes()).size} packets")
    }

    // The same synthetic build pack.py was given: counting bytes, a header, the dumper's
    // signature at 0x40 and a blank identity block at 0x50.
    private fun raw(): ByteArray {
        val raw = ByteArray(0x90) { it.toByte() }
        "KNLT".toByteArray().copyInto(raw, 8)
        raw[0x18] = 0x90.toByte(); raw[0x19] = 0; raw[0x1A] = 0; raw[0x1B] = 0
        "KW18-dumper-".toByteArray().copyInto(raw, 0x40)
        "KW18IDNT".toByteArray().copyInto(raw, 0x50)
        for (i in 0x58 until 0x58 + 27) raw[i] = 0xFF.toByte()
        return raw
    }

    /** pack.py's packing: pad to 16 bytes, turn the CRC check on, append the CRC. */
    private fun packed(raw: ByteArray): ByteArray {
        val padded = raw + ByteArray((16 - raw.size % 16) % 16) { 0xFF.toByte() }
        padded[6] = 0x5D
        padded[7] = 0x02
        val size = padded.size + 4
        for (i in 0 until 4) padded[0x18 + i] = (size shr (8 * i)).toByte()
        val crc = FirmwareImage.telinkCrc32(padded, padded.size)
        return padded + ByteArray(4) { (crc shr (8 * it)).toByte() }
    }

    private fun assertRefused(bytes: ByteArray, reason: String) = assertRefused({ FirmwareImage.from(bytes) }, reason)

    private fun assertRefused(action: () -> Unit, reason: String) {
        try {
            action()
        } catch (e: InvalidImageException) {
            assertTrue("\"${e.message}\" should mention \"$reason\"", e.message!!.contains(reason))
            return
        }
        throw AssertionError("expected the image to be refused: $reason")
    }

    private fun hex(text: String): ByteArray = ByteArray(text.length / 2) { text.substring(2 * it, 2 * it + 2).toInt(16).toByte() }

    private companion object {
        /** The real watch's reply, with its address replaced by the stand-in. */
        const val STOCK_DEVICE_INFO = "0cf60a" + "aabbcc112233" + "00180101" + "00000000000000"
    }
}

/**
 * The watch's update code, modelled on otaWrite() in the 8232 SDK as disassembled. It computes the
 * CRC-32 nibble by nibble with the library's own table, so it shares no code with [FirmwareImage].
 * As in the SDK, the start packet starts the count afresh, and a data packet at or below the last
 * index written is ignored before anything else is checked.
 */
class ModelWatch {
    class Result(val accepted: Boolean, val flash: ByteArray)

    private val halfTable = longArrayOf(
        0x00000000, 0x1DB71064, 0x3B6E20C8, 0x26D930AC, 0x76DC4190, 0x6B6B51F4,
        0x4DB26158, 0x5005713C, 0xEDB88320, 0xF00F9344, 0xD6D6A3E8, 0xCB61B38C,
        0x9B64C2B0, 0x86D3D2D4, 0xA00AE278, 0xBDBDF21C,
    )

    fun receive(packets: List<ByteArray>): Result {
        val flash = mutableListOf<Byte>()
        var started = false
        var checkEnabled = false
        var size = 0L
        var crc = 0xFFFFFFFFL
        var storedCrc: Long? = null
        var lastIndex = -1

        for (packet in packets) {
            val command = u8(packet, 0) or (u8(packet, 1) shl 8)
            if (command == 0xFF01) {
                started = true
                lastIndex = -1
                continue
            }
            if (!started) return Result(false, flash.toByteArray())
            if (command == 0xFF02) {
                val index = u8(packet, 2) or (u8(packet, 3) shl 8)
                val inverse = u8(packet, 4) or (u8(packet, 5) shl 8)
                val ok = index xor inverse == 0xFFFF && index == lastIndex && size != 0L &&
                    (size shr 4).toInt() == lastIndex && (!checkEnabled || storedCrc == crc)
                val bytes = flash.toByteArray()
                if (ok) bytes[8] = 'K'.code.toByte()
                return Result(ok, bytes)
            }

            val index = command
            if (index <= lastIndex) continue
            val data = packet.copyOfRange(2, 18)
            val sent = u8(packet, 18) or (u8(packet, 19) shl 8)
            if (TelinkOta.crc16(packet, 18) != sent || index != lastIndex + 1) return Result(false, flash.toByteArray())
            if (index == 0) {
                // otaWrite+0x15c: 0x5D needs byte 7 = 2; 0 means no check; anything else fails.
                if (u8(data, 6) !in listOf(0x00, 0x5D) || (u8(data, 6) == 0x5D && u8(data, 7) != 0x02)) {
                    return Result(false, flash.toByteArray())
                }
                checkEnabled = u8(data, 6) == 0x5D
            }
            if (index == 1) size = (0 until 4).sumOf { u8(data, 8 + it).toLong() shl (8 * it) }
            if (checkEnabled) {
                if (size == 0L || index < (size shr 4)) {
                    for (byte in data) {
                        for (nibble in listOf(byte.toInt() and 0x0F, (byte.toInt() shr 4) and 0x0F)) {
                            crc = (crc shr 4) xor halfTable[((crc xor nibble.toLong()) and 0x0F).toInt()]
                        }
                    }
                } else if (index.toLong() == size shr 4) {
                    storedCrc = (0 until 4).sumOf { u8(data, it).toLong() shl (8 * it) }
                }
            }
            if (index == 0) data[8] = 0xFF.toByte() // written blank, set only at the end
            flash += data.toList()
            lastIndex = index
        }
        return Result(false, flash.toByteArray())
    }

    private fun u8(bytes: ByteArray, index: Int): Int = bytes[index].toInt() and 0xFF
}
