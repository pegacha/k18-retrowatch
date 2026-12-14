package io.github.pegacha.retrowatch.ble

import android.annotation.SuppressLint
import android.bluetooth.BluetoothAdapter
import android.bluetooth.BluetoothDevice
import android.bluetooth.BluetoothGatt
import android.bluetooth.BluetoothGattCallback
import android.bluetooth.BluetoothGattCharacteristic
import android.bluetooth.BluetoothGattDescriptor
import android.bluetooth.BluetoothManager
import android.bluetooth.BluetoothProfile
import android.content.BroadcastReceiver
import android.content.Context
import android.content.Intent
import android.content.IntentFilter
import android.os.Build
import android.util.Log
import androidx.core.content.ContextCompat
import io.github.pegacha.retrowatch.protocol.WatchUuids
import io.github.pegacha.retrowatch.protocol.toHex
import kotlinx.coroutines.CompletableDeferred
import kotlinx.coroutines.CoroutineScope
import kotlinx.coroutines.Job
import kotlinx.coroutines.channels.BufferOverflow
import kotlinx.coroutines.delay
import kotlinx.coroutines.flow.MutableSharedFlow
import kotlinx.coroutines.flow.MutableStateFlow
import kotlinx.coroutines.flow.SharedFlow
import kotlinx.coroutines.flow.StateFlow
import kotlinx.coroutines.flow.asSharedFlow
import kotlinx.coroutines.flow.asStateFlow
import kotlinx.coroutines.launch
import kotlinx.coroutines.sync.Mutex
import kotlinx.coroutines.sync.withLock
import kotlinx.coroutines.withTimeoutOrNull

enum class ConnectionState { DISCONNECTED, BLUETOOTH_OFF, CONNECTING, READY }

/**
 * A GATT connection to one watch.
 *
 * Android allows only one GATT operation at a time, so every read and write goes through
 * [runOperation], which waits for the matching callback before the next operation starts.
 *
 * Callers must hold the Bluetooth connect permission before using this class.
 */
@SuppressLint("MissingPermission")
class WatchConnection(
    private val context: Context,
    private val scope: CoroutineScope,
) {
    private val _state = MutableStateFlow(ConnectionState.DISCONNECTED)
    val state: StateFlow<ConnectionState> = _state.asStateFlow()

    // Roomy, because the dumper firmware streams flash faster than one packet per connection event.
    private val _incomingPackets = MutableSharedFlow<ByteArray>(
        extraBufferCapacity = 256,
        onBufferOverflow = BufferOverflow.DROP_OLDEST,
    )

    /** Raw packets the watch sends on its notify characteristic. */
    val incomingPackets: SharedFlow<ByteArray> = _incomingPackets.asSharedFlow()

    private var gatt: BluetoothGatt? = null
    private val operationLock = Mutex()

    /** The watch to stay connected to, or null after [disconnect]. */
    @Volatile
    private var address: String? = null

    /** The one scheduled reconnection, if any. */
    private var reconnectJob: Job? = null

    /** True from the link coming up until it drops, including while services are being set up. */
    @Volatile
    private var linkUp = false

    @Volatile
    private var pendingOperation: CompletableDeferred<ByteArray?>? = null

    /** Android said the link's send buffer was full when it took the last write. */
    @Volatile
    private var congested = false

    /** Why the last GATT operation failed, for reporting. */
    @Volatile
    private var lastFailure: String? = null

    /** True once the watch has answered the current operation, even with an error. */
    @Volatile
    private var watchAnswered = false

    /** Set when the watch's firmware is about to change, so its service list must be read afresh. */
    @Volatile
    private var refreshServices = false

    /** Failed connection attempts in a row; sets how long to wait before the next one. */
    @Volatile
    private var failedAttempts = 0

    /**
     * Android doesn't report a dropped link when Bluetooth is switched off, so this follows the
     * switch itself: it closes the link when Bluetooth goes off and reconnects when it's back.
     */
    private val bluetoothSwitch = object : BroadcastReceiver() {
        override fun onReceive(context: Context, intent: Intent) {
            when (intent.getIntExtra(BluetoothAdapter.EXTRA_STATE, BluetoothAdapter.ERROR)) {
                BluetoothAdapter.STATE_TURNING_OFF, BluetoothAdapter.STATE_OFF -> {
                    Log.i(TAG, "Bluetooth switched off")
                    closeLink(ConnectionState.BLUETOOTH_OFF)
                }
                BluetoothAdapter.STATE_ON -> {
                    Log.i(TAG, "Bluetooth switched on")
                    failedAttempts = 0
                    address?.let { openConnection(it, autoConnect = false) }
                }
            }
        }
    }

    init {
        ContextCompat.registerReceiver(
            context,
            bluetoothSwitch,
            IntentFilter(BluetoothAdapter.ACTION_STATE_CHANGED),
            ContextCompat.RECEIVER_NOT_EXPORTED,
        )
    }

    /**
     * Connects with autoConnect, so Android reconnects by itself whenever the watch comes back
     * into range. The first connection can take a few seconds longer because of this.
     */
    fun connect(address: String) {
        disconnect()
        this.address = address
        openConnection(address, autoConnect = true)
    }

    /**
     * Drops whatever attempt is waiting and tries directly, which is quicker than autoConnect.
     * Does nothing while the link is up. If this attempt fails, autoConnect takes over again.
     */
    fun connectNow(address: String) {
        if (linkUp) return
        disconnect()
        this.address = address
        failedAttempts = 0
        openConnection(address, autoConnect = false)
    }

    fun disconnect() {
        address = null
        closeLink(ConnectionState.DISCONNECTED)
    }

    /** Ends the current link and any planned reconnection, and reports [newState]. */
    private fun closeLink(newState: ConnectionState) {
        linkUp = false
        reconnectJob?.cancel()
        reconnectJob = null
        gatt?.let { link ->
            // Fails if the Bluetooth service has already stopped; the link is gone then anyway.
            try {
                link.disconnect()
                link.close()
            } catch (e: RuntimeException) {
                Log.w(TAG, "Closing the link failed", e)
            }
        }
        gatt = null
        pendingOperation?.complete(null)
        _state.value = newState
    }

    /** Writes packets to the command characteristic, one after another. */
    suspend fun write(packets: List<ByteArray>): Boolean {
        for (packet in packets) {
            val written = runOperation(gatt) { gatt ->
                val characteristic = commandCharacteristic(gatt) ?: return@runOperation false
                Log.d(TAG, "-> ${packet.toHex()}")
                writeCharacteristic(gatt, characteristic, packet)
            }
            if (written == null) return false
        }
        return true
    }

    /**
     * Writes firmware update packets to the Telink update service, each after Android confirms
     * the last one. When Android confirms with "congested", the packet was taken but its buffer is
     * full, so the next one waits a few connection intervals (Android's notice that the congestion
     * has cleared isn't public). When Android is too busy to take a packet, it's tried again; a
     * packet the watch already has is ignored by it. [onProgress] gets the number written.
     *
     * Android counts a packet as written once it's in the phone's own buffer, so on its own a
     * transfer could run far ahead of the watch. So after packet [firstCheck] and then every
     * [checkEvery] packets, the watch must answer a read. Requests on a link are handled in
     * order, so an answer means it has taken every packet before it without restarting.
     *
     * Returns null when every packet is written, or why it stopped, as when the watch restarts.
     */
    suspend fun writeUpdate(packets: List<ByteArray>, firstCheck: Int, checkEvery: Int, onProgress: (Int) -> Unit): String? {
        packets.forEachIndexed { index, packet ->
            var attempt = 0
            while (true) {
                if (congested) {
                    congested = false
                    delay(CONGESTION_PAUSE_MS)
                }
                val written = runOperation(gatt) { gatt ->
                    val characteristic = gatt.getService(WatchUuids.TELINK_OTA_SERVICE)
                        ?.getCharacteristic(WatchUuids.TELINK_OTA_DATA)
                        ?: return@runOperation false
                    writeCharacteristic(gatt, characteristic, packet)
                }
                if (written != null) {
                    // The vendor app waits 3 s after the start packet before sending data; the
                    // watch sets itself up for the update in that time.
                    if (index == 0 && packets.size > 1) delay(START_PAUSE_MS)
                    break
                }
                val reason = lastFailure ?: "unknown"
                Log.w(TAG, "Update packet ${index + 1} of ${packets.size}: $reason (try ${attempt + 1})")
                // Only a refusal to start is worth retrying; anything else means the link is gone.
                if (reason != REFUSED || ++attempt >= WRITE_ATTEMPTS || !linkUp) {
                    return "packet ${index + 1} of ${packets.size}: $reason"
                }
                delay(RETRY_DELAY_MS)
            }
            val written = index + 1
            val lastPacket = written == packets.size
            if (!lastPacket && (written == firstCheck || (written > firstCheck && (written - firstCheck) % checkEvery == 0))) {
                if (!watchIsAlive()) return "the watch stopped answering after packet $written of ${packets.size}"
            }
            onProgress(written)
        }
        return null
    }

    /**
     * Reads the update characteristic (the Telink code answers without side effects), or the
     * battery level if Android won't read that one. Any answer counts, even "not permitted".
     * True if the watch answered, or if there's nothing it could be asked.
     */
    private suspend fun watchIsAlive(): Boolean {
        val characteristics = listOf(
            WatchUuids.TELINK_OTA_SERVICE to WatchUuids.TELINK_OTA_DATA,
            WatchUuids.BATTERY_SERVICE to WatchUuids.BATTERY_LEVEL,
        )
        for ((service, uuid) in characteristics) {
            runOperation(gatt) { gatt ->
                val characteristic = gatt.getService(service)?.getCharacteristic(uuid) ?: return@runOperation false
                gatt.readCharacteristic(characteristic)
            }
            if (watchAnswered) return true
            if (lastFailure != REFUSED) return false
        }
        Log.w(TAG, "Nothing to read for a check; carrying on without it")
        return linkUp
    }

    /** Asks for the shortest connection interval, for transfers. Android relaxes it again on its own. */
    fun requestFastConnection() {
        gatt?.requestConnectionPriority(BluetoothGatt.CONNECTION_PRIORITY_HIGH)
    }

    /**
     * The next connection reads the watch's services afresh instead of from Android's cache:
     * for when its firmware changes but its address stays the same.
     */
    fun refreshServicesOnNextConnection() {
        refreshServices = true
    }

    /** Battery percentage from the standard Battery Service, or null if it can't be read. */
    suspend fun readBatteryLevel(): Int? {
        val value = runOperation(gatt) { gatt ->
            val characteristic = gatt.getService(WatchUuids.BATTERY_SERVICE)
                ?.getCharacteristic(WatchUuids.BATTERY_LEVEL)
                ?: return@runOperation false
            gatt.readCharacteristic(characteristic)
        }
        return value?.firstOrNull()?.toInt()?.and(0xFF)
    }

    private suspend fun enableNotifications(gatt: BluetoothGatt): Boolean {
        val characteristic = gatt.getService(WatchUuids.COMMAND_SERVICE)
            ?.getCharacteristic(WatchUuids.COMMAND_NOTIFY)
            ?: return false
        val descriptor = characteristic.getDescriptor(WatchUuids.CLIENT_CHARACTERISTIC_CONFIG) ?: return false

        gatt.setCharacteristicNotification(characteristic, true)
        val written = runOperation(gatt) { writeDescriptor(it, descriptor, BluetoothGattDescriptor.ENABLE_NOTIFICATION_VALUE) }
        return written != null
    }

    /**
     * Starts one GATT operation on [target] and waits for its callback. [start] returns false if
     * Android refused to start it. Returns the callback's value, or null on failure or timeout.
     *
     * The connection is passed in rather than read from [gatt] because, when the link is still up,
     * Android can report the connection before connectGatt() has returned and [gatt] is set.
     */
    private suspend fun runOperation(target: BluetoothGatt?, start: (BluetoothGatt) -> Boolean): ByteArray? = operationLock.withLock {
        val currentGatt = target ?: return@withLock null
        val result = CompletableDeferred<ByteArray?>()
        pendingOperation = result

        // Android throws if its Bluetooth service stopped meanwhile, as when Bluetooth is switched off.
        val started = try {
            start(currentGatt)
        } catch (e: RuntimeException) {
            Log.w(TAG, "GATT operation failed", e)
            false
        }
        if (!started) {
            pendingOperation = null
            watchAnswered = false
            lastFailure = REFUSED
            return@withLock null
        }

        lastFailure = null
        watchAnswered = false
        val value = withTimeoutOrNull(OPERATION_TIMEOUT_MS) { result.await() }
        if (value == null && lastFailure == null) lastFailure = if (linkUp) "no confirmation from Android" else "the link dropped"
        pendingOperation = null
        value
    }

    private fun finishOperation(value: ByteArray?) {
        pendingOperation?.complete(value)
    }

    private fun commandCharacteristic(gatt: BluetoothGatt): BluetoothGattCharacteristic? =
        gatt.getService(WatchUuids.COMMAND_SERVICE)?.getCharacteristic(WatchUuids.COMMAND_WRITE)

    // The watch only accepts write-without-response on its command characteristic.
    @Suppress("DEPRECATION")
    private fun writeCharacteristic(
        gatt: BluetoothGatt,
        characteristic: BluetoothGattCharacteristic,
        value: ByteArray,
    ): Boolean {
        val writeType = BluetoothGattCharacteristic.WRITE_TYPE_NO_RESPONSE
        return if (Build.VERSION.SDK_INT >= Build.VERSION_CODES.TIRAMISU) {
            gatt.writeCharacteristic(characteristic, value, writeType) == BluetoothGatt.GATT_SUCCESS
        } else {
            characteristic.writeType = writeType
            characteristic.value = value
            gatt.writeCharacteristic(characteristic)
        }
    }

    @Suppress("DEPRECATION")
    private fun writeDescriptor(gatt: BluetoothGatt, descriptor: BluetoothGattDescriptor, value: ByteArray): Boolean {
        return if (Build.VERSION.SDK_INT >= Build.VERSION_CODES.TIRAMISU) {
            gatt.writeDescriptor(descriptor, value) == BluetoothGatt.GATT_SUCCESS
        } else {
            descriptor.value = value
            gatt.writeDescriptor(descriptor)
        }
    }

    private fun openConnection(address: String, autoConnect: Boolean) {
        val adapter = context.getSystemService(BluetoothManager::class.java)?.adapter ?: return
        if (!adapter.isEnabled) {
            // Picked up again when Bluetooth is switched on.
            _state.value = ConnectionState.BLUETOOTH_OFF
            return
        }
        val device = adapter.getRemoteDevice(address)

        _state.value = ConnectionState.CONNECTING
        gatt = device.connectGatt(context, autoConnect, gattCallback, BluetoothDevice.TRANSPORT_LE)
    }

    /**
     * Opens a fresh connection after a wait that grows with each failure in a row. Only one
     * reconnection is ever scheduled: a new one replaces the old.
     */
    private fun reconnectAfterBackoff() {
        val waitMs = minOf(FIRST_RETRY_DELAY_MS shl minOf(failedAttempts, 5), MAX_RETRY_DELAY_MS)
        failedAttempts++
        Log.i(TAG, "Reconnecting in $waitMs ms")
        reconnectJob?.cancel()
        reconnectJob = scope.launch {
            delay(waitMs)
            address?.let { openConnection(it, autoConnect = true) }
        }
    }

    private val gattCallback = object : BluetoothGattCallback() {

        override fun onConnectionStateChange(gatt: BluetoothGatt, status: Int, newState: Int) {
            Log.i(TAG, "Connection state $newState (status $status)")
            when (newState) {
                BluetoothProfile.STATE_CONNECTED -> {
                    linkUp = true
                    _state.value = ConnectionState.CONNECTING
                    if (refreshServices) {
                        refreshServices = false
                        clearServiceCache(gatt)
                    }
                    gatt.discoverServices()
                }
                BluetoothProfile.STATE_DISCONNECTED -> {
                    linkUp = false
                    congested = false
                    // 8 means the watch went silent; 19 means it ended the connection itself.
                    lastFailure = "the link dropped (Android status $status)"
                    finishOperation(null)
                    // A dropped connection object is closed, never reused: reusing it piles up
                    // connection requests that all fail together.
                    gatt.close()
                    if (this@WatchConnection.gatt === gatt) {
                        this@WatchConnection.gatt = null
                        if (address != null) {
                            _state.value = ConnectionState.CONNECTING
                            reconnectAfterBackoff()
                        }
                    }
                }
            }
        }

        override fun onServicesDiscovered(gatt: BluetoothGatt, status: Int) {
            if (status != BluetoothGatt.GATT_SUCCESS) {
                Log.w(TAG, "Service discovery failed: $status")
                gatt.disconnect()
                return
            }
            scope.launch {
                if (enableNotifications(gatt)) {
                    failedAttempts = 0
                    _state.value = ConnectionState.READY
                } else {
                    Log.w(TAG, "Could not enable notifications; is this a KW18 watch?")
                    gatt.disconnect()
                }
            }
        }

        override fun onDescriptorWrite(gatt: BluetoothGatt, descriptor: BluetoothGattDescriptor, status: Int) {
            finishOperation(if (status == BluetoothGatt.GATT_SUCCESS) ByteArray(0) else null)
        }

        override fun onCharacteristicWrite(
            gatt: BluetoothGatt,
            characteristic: BluetoothGattCharacteristic,
            status: Int,
        ) {
            // Congested: the packet was taken, but the next one has to wait (onConnectionCongested).
            if (status == BluetoothGatt.GATT_CONNECTION_CONGESTED) congested = true
            val written = status == BluetoothGatt.GATT_SUCCESS || status == BluetoothGatt.GATT_CONNECTION_CONGESTED
            if (!written) lastFailure = "Android reported status $status"
            finishOperation(if (written) ByteArray(0) else null)
        }


        // Android 13+ delivers the value as a parameter.
        override fun onCharacteristicRead(
            gatt: BluetoothGatt,
            characteristic: BluetoothGattCharacteristic,
            value: ByteArray,
            status: Int,
        ) {
            watchAnswered = true
            finishOperation(if (status == BluetoothGatt.GATT_SUCCESS) value else null)
        }

        // Android 12 and older.
        @Deprecated("Replaced on Android 13 by the overload with a value parameter")
        @Suppress("DEPRECATION")
        override fun onCharacteristicRead(
            gatt: BluetoothGatt,
            characteristic: BluetoothGattCharacteristic,
            status: Int,
        ) {
            watchAnswered = true
            finishOperation(if (status == BluetoothGatt.GATT_SUCCESS) characteristic.value else null)
        }

        // Android 13+.
        override fun onCharacteristicChanged(
            gatt: BluetoothGatt,
            characteristic: BluetoothGattCharacteristic,
            value: ByteArray,
        ) {
            handleIncoming(characteristic, value)
        }

        // Android 12 and older.
        @Deprecated("Replaced on Android 13 by the overload with a value parameter")
        @Suppress("DEPRECATION")
        override fun onCharacteristicChanged(gatt: BluetoothGatt, characteristic: BluetoothGattCharacteristic) {
            handleIncoming(characteristic, characteristic.value ?: return)
        }
    }

    /**
     * Android has no public call for this; BluetoothGatt.refresh() is the hidden one firmware
     * update tools use. If it's missing, discovery may return the old firmware's services.
     */
    private fun clearServiceCache(gatt: BluetoothGatt) {
        try {
            val refresh = gatt.javaClass.getMethod("refresh")
            Log.i(TAG, "Service cache cleared: ${refresh.invoke(gatt)}")
        } catch (e: ReflectiveOperationException) {
            Log.w(TAG, "Couldn't clear the service cache", e)
        }
    }

    private fun handleIncoming(characteristic: BluetoothGattCharacteristic, value: ByteArray) {
        if (characteristic.uuid != WatchUuids.COMMAND_NOTIFY) return
        Log.d(TAG, "<- ${value.toHex()}")
        _incomingPackets.tryEmit(value.copyOf())
    }

    private companion object {
        const val TAG = "WatchConnection"
        const val OPERATION_TIMEOUT_MS = 5_000L
        const val REFUSED = "Android refused to start the write"
        const val START_PAUSE_MS = 3_000L
        const val WRITE_ATTEMPTS = 20
        const val RETRY_DELAY_MS = 15L
        /** A few connection intervals at the 7.5-15 ms the transfer asks for. */
        const val CONGESTION_PAUSE_MS = 60L
        const val FIRST_RETRY_DELAY_MS = 1_000L
        const val MAX_RETRY_DELAY_MS = 30_000L
    }
}
