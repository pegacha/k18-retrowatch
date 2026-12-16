package io.github.pegacha.retrowatch.protocol

import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertTrue
import org.junit.Test

class WatchFirmwareTest {

    @Test
    fun theVersionTellsTheFirmwareApart() {
        assertEquals(WatchFirmware.STOCK, WatchFirmware.fromVersion(2806))
        assertEquals(WatchFirmware.STOCK, WatchFirmware.fromVersion(100))
        assertEquals(WatchFirmware.DUMPER, WatchFirmware.fromVersion(1))
        assertEquals(WatchFirmware.RETROWATCH, WatchFirmware.fromVersion(10))
        assertEquals(WatchFirmware.RETROWATCH, WatchFirmware.fromVersion(99))
    }

    @Test
    fun onlyOurImagesAnswerMaintenanceCommands() {
        assertFalse(WatchFirmware.STOCK.isOurs)
        assertTrue(WatchFirmware.DUMPER.isOurs)
        assertTrue(WatchFirmware.RETROWATCH.isOurs)
    }
}
