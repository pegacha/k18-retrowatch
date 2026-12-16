package io.github.pegacha.retrowatch.watch

import android.content.Context
import android.util.Log
import io.github.pegacha.retrowatch.ble.ConnectionState
import io.github.pegacha.retrowatch.ble.WatchConnection
import io.github.pegacha.retrowatch.data.WatchPreferences
import io.github.pegacha.retrowatch.protocol.NotificationType
import io.github.pegacha.retrowatch.protocol.Opcode
import io.github.pegacha.retrowatch.protocol.ReplyParser
import io.github.pegacha.retrowatch.protocol.TelinkOta
import io.github.pegacha.retrowatch.protocol.WatchCommands
import io.github.pegacha.retrowatch.protocol.WatchReply
import io.github.pegacha.retrowatch.protocol.WeatherReport
import java.time.LocalDateTime
import kotlinx.coroutines.CoroutineScope
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.SupervisorJob
import kotlinx.coroutines.delay
import kotlinx.coroutines.flow.MutableSharedFlow
import kotlinx.coroutines.flow.MutableStateFlow
import kotlinx.coroutines.flow.SharedFlow
import kotlinx.coroutines.flow.StateFlow
import kotlinx.coroutines.flow.asSharedFlow
import kotlinx.coroutines.flow.asStateFlow
import kotlinx.coroutines.flow.update
import kotlinx.coroutines.launch

/** Everything the UI shows about the watch. */
data class WatchStatus(
    val savedAddress: String? = null,
    val connection: ConnectionState = ConnectionState.DISCONNECTED,
    val deviceInfo: WatchReply.DeviceInfo? = null,
    val batteryPercent: Int? = null,
    /** Only the watch's own battery reports say this, so it's unknown until one arrives. */
    val charging: Boolean = false,
    val activity: WatchReply.ActivitySummary? = null,
    val lastTimeSync: LocalDateTime? = null,
    /** True while a firmware image is going to the watch; everything else waits. */
    val updating: Boolean = false,
) {
    /**
     * Our dumper firmware reports a version below [DUMPER_VERSION_LIMIT]; the stock firmware's
     * is in the thousands (2806 on the KW18 we have).
     */
    val runningDumper: Boolean
        get() = connection == ConnectionState.READY &&
            deviceInfo != null && deviceInfo.firmwareVersion < DUMPER_VERSION_LIMIT

    companion object {
        const val DUMPER_VERSION_LIMIT = 100
    }
}

/**
 * App-wide owner of the watch connection. The UI, the background service and the
 * notification forwarder all talk to the watch through this class.
 */
class WatchManager(
    context: Context,
    private val preferences: WatchPreferences,
) {
    private val scope = CoroutineScope(SupervisorJob() + Dispatchers.Default)
    private val connection = WatchConnection(context.applicationContext, scope)

    private val _status = MutableStateFlow(WatchStatus(savedAddress = preferences.savedWatchAddress))
    val status: StateFlow<WatchStatus> = _status.asStateFlow()

    private val _replies = MutableSharedFlow<WatchReply>(extraBufferCapacity = 256)

    /** Every decoded packet from the watch, for the classes that react to them (history, phone events). */
    val replies: SharedFlow<WatchReply> = _replies.asSharedFlow()

    val isConnected: Boolean get() = connection.state.value == ConnectionState.READY

    /** The watch's last reply to `0C`, as it sent it: the dumper copies it. */
    @Volatile
    var deviceInfoPacket: ByteArray? = null
        private set

    init {
        scope.launch {
            connection.state.collect { state ->
                if (state != ConnectionState.READY) deviceInfoPacket = null
                _status.update {
                    // The battery level and device info are read afresh on every connection: an old
                    // one would look current, and the firmware may have changed in between.
                    if (state == ConnectionState.READY) {
                        it.copy(connection = state)
                    } else {
                        it.copy(connection = state, batteryPercent = null, deviceInfo = null)
                    }
                }
                if (state == ConnectionState.READY) onWatchReady()
            }
        }
        scope.launch {
            connection.incomingPackets.collect { packet ->
                if (packet.isNotEmpty() && packet[0].toInt() == Opcode.DEVICE_INFO.code) deviceInfoPacket = packet
                handleReply(ReplyParser.parse(packet))
            }
        }
    }

    /** Pairs the app with a watch and remembers it for next time. */
    fun pair(address: String) {
        preferences.savedWatchAddress = address
        _status.update { WatchStatus(savedAddress = address) }
        connection.connect(address)
    }

    /** Connects to the remembered watch, if there is one. */
    fun connectToSavedWatch() {
        val address = preferences.savedWatchAddress ?: return
        if (connection.state.value == ConnectionState.DISCONNECTED) {
            connection.connect(address)
        }
    }

    /** Reads the watch's current figures, or if it isn't connected, tries to connect right away. */
    fun refresh() {
        if (isConnected) {
            refreshActivity()
            refreshBattery()
        } else {
            preferences.savedWatchAddress?.let(connection::connectNow)
        }
    }

    fun forgetWatch() {
        connection.disconnect()
        preferences.savedWatchAddress = null
        _status.value = WatchStatus()
    }

    fun disconnect() = connection.disconnect()

    fun syncTime() = send(listOf(WatchCommands.timeSync()))

    fun findWatch(enabled: Boolean) = send(listOf(WatchCommands.findWatch(enabled)))

    fun refreshActivity() = send(listOf(WatchCommands.requestCurrentActivity()))

    fun refreshBattery() {
        if (_status.value.updating) return // nothing else goes to the watch during an update
        scope.launch {
            val level = connection.readBatteryLevel()
            if (level != null) _status.update { it.copy(batteryPercent = level) }
        }
    }

    fun sendNotification(type: NotificationType, text: String) =
        send(WatchCommands.notification(type, text))

    fun sendWeather(report: WeatherReport) = send(WatchCommands.weather(report))

    /** For protocol experiments (the debug build's RawCommandReceiver). */
    fun sendRaw(packets: List<ByteArray>) = send(packets)

    /** Sends packets and waits until they are written. Returns false if not connected. */
    suspend fun sendAndWait(packets: List<ByteArray>): Boolean =
        isConnected && !_status.value.updating && connection.write(packets)

    /**
     * Sends one command to our dumper firmware. Refused unless the watch is running it: the stock
     * firmware has never been tried with these opcodes.
     */
    suspend fun sendDumperCommand(packet: ByteArray): Boolean =
        _status.value.runningDumper && !_status.value.updating && connection.write(listOf(packet))

    /**
     * Sends a whole firmware update (see TelinkOta). Everything else the app would send waits
     * until it's over. The watch restarts at the end, pass or fail, so the next connection reads
     * its services afresh. Returns null when every packet went out, or why it stopped.
     */
    suspend fun sendFirmwareUpdate(packets: List<ByteArray>, onProgress: (Int) -> Unit): String? {
        if (!isConnected) return "not connected"
        _status.update { it.copy(updating = true) }
        try {
            connection.refreshServicesOnNextConnection()
            // The vendor app's closing 02 FF follows the end packet, which has already restarted
            // the watch; it's sent like the vendor app sends it, and its fate doesn't matter.
            val finish = packets.lastOrNull()?.takeIf { it.contentEquals(TelinkOta.FINISH) }
            val stopped = connection.writeUpdate(if (finish != null) packets.dropLast(1) else packets, onProgress)
            if (stopped != null || finish == null) return stopped
            connection.writeUpdate(listOf(finish)) {}
            onProgress(packets.size)
            return null
        } finally {
            _status.update { it.copy(updating = false) }
        }
    }

    /**
     * Ends an update the watch started but never finished, so it restarts. The stock firmware
     * keeps showing its update screen after a transfer stops; this gets it out. The end packet
     * restarts the watch whatever it says, and the new firmware is only switched on when every
     * packet of the image arrived, so the watch comes back with the firmware it had.
     * Returns null when the packet went out, or why it didn't.
     */
    suspend fun cancelWatchUpdate(): String? {
        if (!isConnected) return "not connected"
        if (_status.value.updating) return "a transfer is still running"
        connection.refreshServicesOnNextConnection()
        return connection.writeUpdate(listOf(TelinkOta.endPacket(0))) {}
    }

    private fun send(packets: List<ByteArray>) {
        if (connection.state.value != ConnectionState.READY || _status.value.updating) {
            Log.d(TAG, "Not connected or updating; dropping ${packets.size} packet(s)")
            return
        }
        scope.launch { connection.write(packets) }
    }

    /** Bluetooth events, newest last, for reading on the phone. */
    val linkLog: StateFlow<List<String>> get() = connection.log.lines

    /** For long reads from the dumper. */
    fun requestFastConnection() = connection.requestFastConnection()

    /** Runs after every (re)connection: set the clock, then read what the watch reports. */
    private suspend fun onWatchReady() {
        connection.write(listOf(WatchCommands.timeSync()))
        // The watch sometimes drops a reply when commands arrive back to back.
        delay(COMMAND_SPACING_MS)
        connection.write(listOf(WatchCommands.requestDeviceInfo()))
        delay(COMMAND_SPACING_MS)
        connection.write(listOf(WatchCommands.requestCurrentActivity()))
        refreshBattery()
    }

    private fun handleReply(reply: WatchReply) {
        Log.d(TAG, "Reply: $reply")
        when (reply) {
            is WatchReply.TimeEcho -> _status.update { it.copy(lastTimeSync = reply.watchTime) }
            is WatchReply.DeviceInfo -> _status.update { it.copy(deviceInfo = reply) }
            is WatchReply.ActivitySummary -> _status.update { it.copy(activity = reply) }
            is WatchReply.BatteryLevel -> _status.update { it.copy(batteryPercent = reply.percent, charging = reply.charging) }
            else -> Unit // handled by the classes listening to [replies]
        }
        _replies.tryEmit(reply)
    }

    private companion object {
        const val TAG = "WatchManager"
        const val COMMAND_SPACING_MS = 500L
    }
}
