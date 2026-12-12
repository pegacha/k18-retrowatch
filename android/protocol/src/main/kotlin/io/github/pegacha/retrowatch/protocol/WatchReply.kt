package io.github.pegacha.retrowatch.protocol

import java.time.LocalDateTime
import java.time.ZoneOffset

/** A packet received from the watch, decoded. */
sealed interface WatchReply {

    /** The watch confirms the time it was set to (its local time). */
    data class TimeEcho(val watchTime: LocalDateTime) : WatchReply

    data class DeviceInfo(
        val firmwareVersion: Int,
        val macAddress: String,
        val bandType: Int,
        val bleType: Int,
        val screenSize: Int,
        val supportsCustomDial: Boolean,
    ) : WatchReply

    /** Today's totals. Units are as the vendor app labels them. */
    data class ActivitySummary(
        val watchTime: LocalDateTime,
        val steps: Int,
        val distance: Int,
        val calories: Int,
        val totalSleepMinutes: Int,
        val lightSleepMinutes: Int,
        val deepSleepMinutes: Int,
    ) : WatchReply

    data class FindPhone(val start: Boolean) : WatchReply

    data object CameraShutter : WatchReply

    data class MusicControl(val key: Int) : WatchReply

    data class Unknown(val hex: String) : WatchReply
}

object ReplyParser {

    fun parse(packet: ByteArray): WatchReply {
        if (packet.isEmpty()) return WatchReply.Unknown("")

        return when (Opcode.fromCode(packet.byteAt(0))) {
            Opcode.TIME_SYNC -> WatchReply.TimeEcho(readWatchTime(packet, 1))
            Opcode.DEVICE_INFO -> parseDeviceInfo(packet)
            Opcode.CURRENT_ACTIVITY -> parseActivitySummary(packet)
            Opcode.BUTTON_EVENT -> parseButtonEvent(packet)
            Opcode.MUSIC_CONTROL -> WatchReply.MusicControl(packet.byteAt(1))
            else -> WatchReply.Unknown(packet.toHex())
        }
    }

    private fun parseDeviceInfo(packet: ByteArray) = WatchReply.DeviceInfo(
        firmwareVersion = readLittleEndian(packet, 1, 2),
        macAddress = packet.copyOfRange(3, 9).joinToString(":") { "%02X".format(it) },
        bandType = (packet.byteAt(9) shl 8) or packet.byteAt(10),
        bleType = packet.byteAt(11),
        screenSize = packet.byteAt(12),
        supportsCustomDial = packet.byteAt(16) == 1,
    )

    private fun parseActivitySummary(packet: ByteArray) = WatchReply.ActivitySummary(
        watchTime = readWatchTime(packet, 1),
        steps = readLittleEndian(packet, 5, 3),
        distance = readLittleEndian(packet, 8, 3),
        calories = readLittleEndian(packet, 11, 3),
        totalSleepMinutes = readLittleEndian(packet, 14, 2),
        lightSleepMinutes = readLittleEndian(packet, 16, 2),
        deepSleepMinutes = readLittleEndian(packet, 18, 2),
    )

    private fun parseButtonEvent(packet: ByteArray): WatchReply = when (packet.byteAt(1)) {
        1 -> WatchReply.FindPhone(start = packet.byteAt(2) == 1)
        2 -> WatchReply.CameraShutter
        else -> WatchReply.Unknown(packet.toHex())
    }

    /** The watch counts local time in seconds since 1970, so decode it without any zone shift. */
    private fun readWatchTime(packet: ByteArray, offset: Int): LocalDateTime {
        val seconds = readLittleEndian(packet, offset, 4).toLong() and 0xFFFFFFFFL
        return LocalDateTime.ofEpochSecond(seconds, 0, ZoneOffset.UTC)
    }

    private fun readLittleEndian(packet: ByteArray, offset: Int, length: Int): Int {
        var value = 0
        for (index in length - 1 downTo 0) {
            value = (value shl 8) or packet.byteAt(offset + index)
        }
        return value
    }

    private fun ByteArray.byteAt(index: Int): Int = if (index < size) this[index].toInt() and 0xFF else 0
}

fun ByteArray.toHex(): String = joinToString(" ") { "%02X".format(it) }
