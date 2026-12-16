package io.github.pegacha.retrowatch.protocol

import java.io.File
import org.junit.Assert.assertEquals
import org.junit.Assert.assertThrows
import org.junit.Assert.assertTrue
import org.junit.Test

class FirmwareCatalogTest {

    private val root = File("../..")
    private val catalog = FirmwareCatalog.parse(File(root, "firmware/images/catalog.txt").readText())

    @Test
    fun theCatalogOffersOneOfEachFirmware() {
        assertEquals(setOf(WatchFirmware.STOCK, WatchFirmware.DUMPER, WatchFirmware.RETROWATCH), catalog.map { it.firmware }.toSet())
    }

    @Test
    fun everyImageInTheRepositoryMatchesItsLine() {
        for (entry in catalog) {
            val image = FirmwareCatalog.verify(entry, File(root, entry.path).readBytes())
            assertEquals(entry.size, image.size)
            // Ours go out with a blank identity block: the app fills in the watch's own.
            if (image.isOurs) assertTrue(entry.label, image.hasIdentityBlock)
        }
    }

    @Test
    fun aChangedImageIsRefused() {
        val entry = catalog.first { it.firmware == WatchFirmware.RETROWATCH }
        val bytes = File(root, entry.path).readBytes()
        bytes[0x100] = (bytes[0x100] + 1).toByte()
        assertThrows(CatalogMismatchException::class.java) { FirmwareCatalog.verify(entry, bytes) }
    }

    @Test
    fun theWrongKindIsRefused() {
        val dumper = catalog.first { it.firmware == WatchFirmware.DUMPER }
        val asRetroWatch = dumper.copy(firmware = WatchFirmware.RETROWATCH)
        assertThrows(CatalogMismatchException::class.java) {
            FirmwareCatalog.verify(asRetroWatch, File(root, dumper.path).readBytes())
        }
    }

    @Test
    fun linesThisAppDoesNotKnowAreSkipped() {
        val entries = FirmwareCatalog.parse(
            "# comment\n" +
                "retrowatch 11 100 ${"a".repeat(64)} firmware/images/x.bin\n" +
                "watchface 1 100 ${"b".repeat(64)} firmware/images/y.bin\n" +
                "dumper 1 broken\n",
        )
        assertEquals(1, entries.size)
        assertEquals(11, entries[0].version)
    }
}
