package io.github.pegacha.retrowatch.protocol

import java.time.ZonedDateTime

/** Builds the packets the phone sends to the watch. Every packet is [PACKET_SIZE] bytes. */
object WatchCommands {
    const val PACKET_SIZE = 20
    private const val CHUNK_PAYLOAD_SIZE = 16
    private const val MAX_NOTIFICATION_BYTES = 255

    fun requestDeviceInfo(): ByteArray = packet(Opcode.DEVICE_INFO)

    fun requestCurrentActivity(): ByteArray = packet(Opcode.CURRENT_ACTIVITY)

    fun findWatch(enabled: Boolean): ByteArray = packet(Opcode.FIND_WATCH, if (enabled) 1 else 0)

    /**
     * Sets the watch clock. The watch keeps LOCAL time as seconds since 1970,
     * sent little-endian and followed by a one-byte checksum.
     */
    fun timeSync(now: ZonedDateTime = ZonedDateTime.now()): ByteArray {
        val localSeconds = now.toEpochSecond() + now.offset.totalSeconds
        val timeBytes = IntArray(4) { index -> ((localSeconds shr (8 * index)) and 0xFF).toInt() }
        val checksum = timeBytes.sum() and 0xFF
        return packet(Opcode.TIME_SYNC, *timeBytes, checksum)
    }

    /** A phone notification: one header packet followed by the text, split into chunks. */
    fun notification(type: NotificationType, text: String): List<ByteArray> {
        val content = truncateUtf8(text, MAX_NOTIFICATION_BYTES)
        val chunkCount = maxOf(1, (content.size + CHUNK_PAYLOAD_SIZE - 1) / CHUNK_PAYLOAD_SIZE)
        val messageId = chunkCount + 3 // the vendor app derives the id from the chunk count

        val header = packet(Opcode.NOTIFICATION, messageId, 1, 0, type.code)

        var contentCommand = byteArrayOf(Opcode.NOTIFICATION.code.toByte(), messageId.toByte(), 4) + content
        if (contentCommand.size < PACKET_SIZE) {
            contentCommand = contentCommand.copyOf(PACKET_SIZE)
        } else if (contentCommand.size == PACKET_SIZE) {
            // The vendor app pads to 21 bytes here so the text always goes through the splitter.
            contentCommand = contentCommand.copyOf(PACKET_SIZE + 1)
        }

        return listOf(header) + splitLongCommand(contentCommand)
    }

    /** A zero-padded packet: the opcode, then each payload value as one byte. */
    fun packet(opcode: Opcode, vararg payload: Int): ByteArray {
        require(payload.size < PACKET_SIZE) { "payload too long: ${payload.size} bytes" }
        val packet = ByteArray(PACKET_SIZE)
        packet[0] = opcode.code.toByte()
        payload.forEachIndexed { index, value -> packet[index + 1] = value.toByte() }
        return packet
    }

    /**
     * Splits a command longer than one packet, as the vendor app's CommPacketParser does.
     * Each packet repeats bytes 0 and 1, byte 2 is a sequence number, then up to 16 payload
     * bytes follow, and the last byte is always 0.
     */
    fun splitLongCommand(command: ByteArray): List<ByteArray> {
        if (command.size <= PACKET_SIZE) return listOf(command)

        val opcode = command[0]
        val messageId = command[1]
        val firstSequence = command[2].toInt() and 0xFF
        val payload = command.copyOfRange(3, command.size)
        val chunkCount = (payload.size + CHUNK_PAYLOAD_SIZE - 1) / CHUNK_PAYLOAD_SIZE

        return List(chunkCount) { index ->
            val start = index * CHUNK_PAYLOAD_SIZE
            val chunk = payload.copyOfRange(start, minOf(start + CHUNK_PAYLOAD_SIZE, payload.size))

            val packet = ByteArray(PACKET_SIZE)
            packet[0] = opcode
            packet[1] = messageId
            packet[2] = if (opcode.toInt() == Opcode.DEVICE_NAME.code) {
                index.toByte()
            } else {
                (firstSequence + index).toByte()
            }
            chunk.copyInto(packet, destinationOffset = 3)
            packet
        }
    }

    /** UTF-8 bytes of [text], cut at a character boundary so no character is split. */
    private fun truncateUtf8(text: String, maxBytes: Int): ByteArray {
        val bytes = text.encodeToByteArray()
        if (bytes.size <= maxBytes) return bytes

        var end = maxBytes
        // Step back over UTF-8 continuation bytes (10xxxxxx).
        while (end > 0 && (bytes[end].toInt() and 0xC0) == 0x80) {
            end--
        }
        return bytes.copyOf(end)
    }
}
