package io.github.pegacha.retrowatch.protocol

import java.io.File
import java.security.MessageDigest
import org.junit.Assert.assertArrayEquals
import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertTrue
import org.junit.Test

/**
 * The stock firmware 2806 packed for the update path (firmware/stock/README.md): the image the
 * app sends to bring the stock firmware back if one of our images is ever stuck. Checked the way
 * the app checks it and sends it, against the model of the watch's update code.
 */
class StockUpdateImageTest {

    private val file = File("../../firmware/stock/kw18-stock-2806-update.bin")

    @Test
    fun theAppAcceptsIt() {
        val image = FirmwareImage.from(file.readBytes())

        assertEquals(STOCK_SIZE + 16, image.size)
        assertFalse(image.isDumper)
        assertFalse(image.hasIdentityBlock)
    }

    @Test
    fun theWatchEndsUpWithTheStockFirmware() {
        val bytes = file.readBytes()

        val result = ModelWatch().receive(TelinkOta.allPackets(bytes))

        assertTrue(result.accepted)
        assertArrayEquals(bytes, result.flash.copyOf(bytes.size))
    }

    @Test
    fun onlyTheHeaderChecksDifferFromTheStockImage() {
        val packed = file.readBytes()
        val stock = File("../../firmware/stock/kw18-stock-2806.bin").readBytes().copyOf(STOCK_SIZE)

        val changed = (0 until STOCK_SIZE).filter { packed[it] != stock[it] }

        // Bytes 6-7 switch the CRC check on, 0x18 is the low byte of the size.
        assertEquals(listOf(6, 7, 0x18), changed)
        assertEquals(STOCK_IMAGE_SHA256, sha256(stock))
    }

    private fun sha256(bytes: ByteArray): String =
        MessageDigest.getInstance("SHA-256").digest(bytes).joinToString("") { "%02x".format(it) }

    private companion object {
        const val STOCK_SIZE = 113_124
        const val STOCK_IMAGE_SHA256 = "33e2cd1dcdbfb288d4b94703fcde841d20450f94d30f2049845612bfcf93639e"
    }
}
