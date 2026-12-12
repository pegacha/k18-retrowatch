package io.github.pegacha.retrowatch.debug

import android.content.BroadcastReceiver
import android.content.Context
import android.content.Intent
import android.util.Log
import io.github.pegacha.retrowatch.RetroWatchApplication

/**
 * Sends raw packets to the watch, for protocol experiments over adb:
 *
 *     adb shell am broadcast -a io.github.pegacha.retrowatch.debug.SEND_RAW --es hex "0F"
 *
 * Several packets can be separated with ";". Each is zero-padded to 20 bytes.
 * Replies show up in logcat under the WatchConnection tag.
 */
class RawCommandReceiver : BroadcastReceiver() {

    override fun onReceive(context: Context, intent: Intent) {
        val hex = intent.getStringExtra("hex") ?: return
        val packets = hex.split(";").map { parseHex(it) }
        Log.i(TAG, "Sending ${packets.size} raw packet(s)")
        (context.applicationContext as RetroWatchApplication).watchManager.sendRaw(packets)
    }

    private fun parseHex(text: String): ByteArray {
        val digits = text.filter { !it.isWhitespace() }
        return ByteArray(PACKET_SIZE).also { packet ->
            digits.chunked(2).take(PACKET_SIZE).forEachIndexed { index, byte -> packet[index] = byte.toInt(16).toByte() }
        }
    }

    private companion object {
        const val TAG = "RawCommand"
        const val PACKET_SIZE = 20
    }
}
