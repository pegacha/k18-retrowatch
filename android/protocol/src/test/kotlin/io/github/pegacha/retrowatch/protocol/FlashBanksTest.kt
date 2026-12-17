package io.github.pegacha.retrowatch.protocol

import org.junit.Assert.assertFalse
import org.junit.Assert.assertTrue
import org.junit.Test

/** FlashBanks.looksLikePreviousImage must agree with firmware/common/restore.c. */
class FlashBanksTest {

    private fun header(hex: String): ByteArray =
        hex.also { require(it.length == 64) }.chunked(2).map { it.toInt(16).toByte() }.toByteArray()

    @Test
    fun anImageWithItsBootFlagClearedCounts() {
        // RetroWatch 11 in the second bank after an update moved past it: flag 00, size 0xC914
        val image = header("0e80000000005d02004e4c54c00188005e8000000000000014c9000000000000")
        assertTrue(FlashBanks.looksLikePreviousImage(0x20000, image))
    }

    @Test
    fun aBootableImageDoesNotCount() {
        val image = header("0e800000000000004b4e4c54800188005e80000000000000e4b9010000000000")
        assertFalse(FlashBanks.looksLikePreviousImage(0x20000, image))
    }

    @Test
    fun zerosWithAWildSizeDoNotCount() {
        val zeros = header("000000000000000000000000000000000000000000000000" + "00ffffff00000000")
        assertFalse(FlashBanks.looksLikePreviousImage(0x50000, zeros))
    }

    @Test
    fun zerosWithAWrappingSizeCountedOnlyForOlderFirmware() {
        // The KW18's 0x30000 and 0x50000: RetroWatch 13 counted them, 15 doesn't
        val zeros = header("00000000000000000000000000000000000000000000000000ffffff00000000")
        assertFalse(FlashBanks.looksLikePreviousImage(0x50000, zeros))
        assertTrue(FlashBanks.looksLikePreviousImage(0x50000, zeros, sizeWrapsAround = true))
        assertTrue(FlashBanks.looksLikePreviousImage(0x30000, zeros, sizeWrapsAround = true))
    }

    @Test
    fun zerosWithAPlausibleSizeCount() {
        // The marker test only asks for no bits outside "KNLT", so zeroed data passes it
        val zeros = header("000000000000000000000000000000000000000000000000" + "0030000000000000")
        assertTrue(FlashBanks.looksLikePreviousImage(0x50000, zeros))
    }

    @Test
    fun anImageRunningPastTheEndOfFlashDoesNotCount() {
        val image = header("0e80000000005d02004e4c54c00188005e800000000000000000040000000000")
        assertFalse(FlashBanks.looksLikePreviousImage(0x50000, image))
    }
}
