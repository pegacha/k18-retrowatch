package io.github.pegacha.retrowatch.protocol

/**
 * Packets for the Telink update service, as the vendor app sends them and as the 8232 SDK's
 * update code (otaWrite) checks them. All go to [WatchUuids.TELINK_OTA_DATA], write without
 * response, one after another:
 *
 * 1. [START]: without it the watch abandons the update at the first data packet.
 * 2. [dataPackets]: `index(2) data(16) crc16(2)`, indexes counting up from 0 with no gaps.
 * 3. [endPacket]: the watch checks the size and CRC-32, sets the boot flag if they are right,
 *    and restarts straight away either way.
 * 4. [FINISH]: the vendor app sends it once the end packet is written. The watch has restarted
 *    by then, so it never arrives; it's sent anyway, to match the vendor app exactly.
 *
 * The SDK gives the transfer a time limit from [START]. When it runs out, the KW18's stock
 * firmware stays on its update screen instead of restarting; an end packet gets it out.
 *
 * A dropped link doesn't end the update on the watch: it keeps the last index it wrote. A data
 * packet at or below that index is ignored, the next one is written, and only a gap (or a bad
 * CRC-16) makes it erase what it got and restart with the old firmware. So a send can carry on
 * after a reconnection from a little before the last packet Android confirmed ([resumeIndex]),
 * as long as [START] isn't sent again: that would start the count afresh.
 */
object TelinkOta {
    const val DATA_SIZE = 16
    val START: ByteArray = byteArrayOf(0x01, 0xFF.toByte())
    val FINISH: ByteArray = byteArrayOf(0x02, 0xFF.toByte())

    /** The image in 16-byte packets; the last one padded with 0xFF, as the vendor app does. */
    fun dataPackets(image: ByteArray): List<ByteArray> {
        val count = (image.size + DATA_SIZE - 1) / DATA_SIZE
        return List(count) { index ->
            val packet = ByteArray(2 + DATA_SIZE + 2) { 0xFF.toByte() }
            packet[0] = index.toByte()
            packet[1] = (index shr 8).toByte()
            val start = index * DATA_SIZE
            val end = minOf(start + DATA_SIZE, image.size)
            image.copyInto(packet, destinationOffset = 2, startIndex = start, endIndex = end)
            val crc = crc16(packet, 2 + DATA_SIZE)
            packet[18] = crc.toByte()
            packet[19] = (crc shr 8).toByte()
            packet
        }
    }

    /** `02 FF index ~index`, naming the last data packet. */
    fun endPacket(lastIndex: Int): ByteArray {
        val inverted = lastIndex.inv()
        return byteArrayOf(
            0x02, 0xFF.toByte(),
            lastIndex.toByte(), (lastIndex shr 8).toByte(),
            inverted.toByte(), (inverted shr 8).toByte(),
        )
    }

    /**
     * Packets Android may have confirmed without the watch having them yet: its controller
     * queues a few. Going back this far costs a second at most, since repeats are ignored.
     */
    const val RESUME_BACKTRACK = 64

    /**
     * Where to carry on an update after a lost link, as an index into [allPackets], given how
     * many packets Android confirmed. Never 0: [START] must not go again.
     */
    fun resumeIndex(confirmed: Int): Int = maxOf(1, confirmed - RESUME_BACKTRACK)

    /** Every packet of one update, start to finish, as the vendor app sends them. */
    fun allPackets(image: ByteArray): List<ByteArray> {
        val data = dataPackets(image)
        return listOf(START) + data + listOf(endPacket(data.lastIndex), FINISH)
    }

    /** CRC-16 with the reflected polynomial 0xA001, starting from 0xFFFF. */
    fun crc16(bytes: ByteArray, length: Int = bytes.size): Int {
        var crc = 0xFFFF
        for (i in 0 until length) {
            var value = bytes[i].toInt() and 0xFF
            repeat(8) {
                crc = if ((crc xor value) and 1 != 0) (crc shr 1) xor 0xA001 else crc shr 1
                value = value shr 1
            }
        }
        return crc
    }
}
