package io.github.pegacha.retrowatch.ble

import android.Manifest
import android.annotation.SuppressLint
import android.bluetooth.BluetoothManager
import android.bluetooth.le.BluetoothLeScanner
import android.bluetooth.le.ScanCallback
import android.bluetooth.le.ScanFilter
import android.bluetooth.le.ScanResult
import android.bluetooth.le.ScanSettings
import android.content.Context
import android.content.pm.PackageManager
import android.os.Build
import android.util.Log
import androidx.core.content.ContextCompat
import kotlinx.coroutines.CoroutineScope
import kotlinx.coroutines.Job
import kotlinx.coroutines.delay
import kotlinx.coroutines.launch

/**
 * Looks out for one watch's advertising while it isn't connected, so the app can connect the
 * moment the watch is in range instead of waiting for Android's autoConnect, which can take
 * minutes. The watch advertises all the time, asleep or awake, every 30 to 35 ms, so the
 * low-power scan finds it within a few seconds.
 *
 * Android turns a scan that runs longer than 30 minutes into one that finds nothing by itself,
 * so a long lookout is started afresh every [RESTART_AFTER_MS].
 */
@SuppressLint("MissingPermission")
class WatchLookout(
    private val context: Context,
    private val scope: CoroutineScope,
) {
    private var callback: ScanCallback? = null
    private var restartJob: Job? = null

    /**
     * Starts looking for [address], replacing any earlier lookout, and calls [onSeen] once, the
     * first time the watch is seen. Does nothing without the scan permission.
     */
    @Synchronized
    fun start(address: String, onSeen: () -> Unit) {
        stop()
        val scanner = scanner() ?: return
        if (!mayScan()) return

        val newCallback = object : ScanCallback() {
            override fun onScanResult(callbackType: Int, result: ScanResult) {
                if (!stopIfCurrent(this)) return
                onSeen()
            }

            override fun onScanFailed(errorCode: Int) {
                Log.w(TAG, "Looking for the watch failed: error $errorCode")
                stopIfCurrent(this)
            }
        }
        val filters = listOf(ScanFilter.Builder().setDeviceAddress(address).build())
        val settings = ScanSettings.Builder()
            .setScanMode(ScanSettings.SCAN_MODE_LOW_POWER)
            .build()
        try {
            scanner.startScan(filters, settings, newCallback)
        } catch (e: RuntimeException) {
            Log.w(TAG, "Couldn't start looking for the watch", e)
            return
        }
        callback = newCallback
        restartJob = scope.launch {
            delay(RESTART_AFTER_MS)
            start(address, onSeen)
        }
    }

    @Synchronized
    fun stop() {
        restartJob?.cancel()
        restartJob = null
        val current = callback ?: return
        callback = null
        // Throws if Bluetooth has just been switched off; the scan has ended then anyway.
        try {
            scanner()?.stopScan(current)
        } catch (e: RuntimeException) {
            Log.w(TAG, "Stopping the lookout failed", e)
        }
    }

    /** Stops the lookout if [scan] is still the current one; false if it was already replaced. */
    @Synchronized
    private fun stopIfCurrent(scan: ScanCallback): Boolean {
        if (callback !== scan) return false
        stop()
        return true
    }

    private fun scanner(): BluetoothLeScanner? =
        context.getSystemService(BluetoothManager::class.java)?.adapter?.bluetoothLeScanner

    private fun mayScan(): Boolean {
        val permission = if (Build.VERSION.SDK_INT >= Build.VERSION_CODES.S) {
            Manifest.permission.BLUETOOTH_SCAN
        } else {
            Manifest.permission.ACCESS_FINE_LOCATION
        }
        return ContextCompat.checkSelfPermission(context, permission) == PackageManager.PERMISSION_GRANTED
    }

    private companion object {
        const val TAG = "WatchLookout"
        const val RESTART_AFTER_MS = 25 * 60 * 1000L
    }
}
