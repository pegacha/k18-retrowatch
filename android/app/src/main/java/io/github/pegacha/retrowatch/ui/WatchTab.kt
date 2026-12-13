package io.github.pegacha.retrowatch.ui

import androidx.activity.compose.rememberLauncherForActivityResult
import androidx.activity.result.contract.ActivityResultContracts
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Row
import androidx.compose.material3.Button
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.OutlinedButton
import androidx.compose.material3.Text
import androidx.compose.material3.TextButton
import androidx.compose.runtime.Composable
import androidx.compose.runtime.getValue
import androidx.compose.ui.Modifier
import androidx.compose.ui.unit.dp
import androidx.lifecycle.compose.collectAsStateWithLifecycle
import io.github.pegacha.retrowatch.R
import io.github.pegacha.retrowatch.ble.ConnectionState
import io.github.pegacha.retrowatch.data.Permissions
import io.github.pegacha.retrowatch.protocol.WeatherCondition
import io.github.pegacha.retrowatch.watch.WatchStatus
import io.github.pegacha.retrowatch.weather.WeatherState
import java.time.format.DateTimeFormatter

/** The watch itself: connection, quick actions and the weather it shows. */
@Composable
fun WatchTab(viewModel: MainViewModel, modifier: Modifier) {
    val status by viewModel.watchStatus.collectAsStateWithLifecycle()
    val permissions by viewModel.permissions.collectAsStateWithLifecycle()
    val weather by viewModel.weather.collectAsStateWithLifecycle()
    val connected = status.connection == ConnectionState.READY

    TabContent(modifier) {
        StatusSection(status, connected, viewModel::refresh)
        ActionsSection(connected, viewModel::syncTime, viewModel::findWatch, viewModel::sendTestNotification)
        WeatherSection(weather, permissions.location, connected, viewModel::onResume, viewModel::sendWeatherNow)
        TextButton(onClick = viewModel::forgetWatch) { Text("Forget this watch") }
    }
}

@Composable
private fun StatusSection(status: WatchStatus, connected: Boolean, onRefresh: () -> Unit) {
    val timeFormat = DateTimeFormatter.ofPattern("yyyy-MM-dd HH:mm:ss")

    Section(title = "Connection", icon = R.drawable.ic_connection) {
        InfoRow("Status", connectionLabel(status.connection))
        InfoRow("Battery", status.batteryPercent?.let { if (status.charging) "$it%, charging" else "$it%" } ?: "-")
        InfoRow("Firmware", status.deviceInfo?.let { "${it.firmwareVersion} (0x%04X)".format(it.firmwareVersion) } ?: "-")
        InfoRow("Address", status.savedAddress ?: "-")
        InfoRow("Clock set to", status.lastTimeSync?.format(timeFormat) ?: "-")
        OutlinedButton(onClick = onRefresh, enabled = connected) { Text("Refresh") }
    }
}

@Composable
private fun ActionsSection(
    connected: Boolean,
    onSyncTime: () -> Unit,
    onFindWatch: (Boolean) -> Unit,
    onTestNotification: () -> Unit,
) {
    Section(title = "Try it", icon = R.drawable.ic_try_it) {
        Row(horizontalArrangement = Arrangement.spacedBy(8.dp)) {
            OutlinedButton(onClick = { onFindWatch(true) }, enabled = connected) { Text("Vibrate") }
            OutlinedButton(onClick = { onFindWatch(false) }, enabled = connected) { Text("Stop") }
        }
        OutlinedButton(onClick = onTestNotification, enabled = connected) { Text("Send test notification") }
        OutlinedButton(onClick = onSyncTime, enabled = connected) { Text("Set watch clock to phone time") }
    }
}

@Composable
private fun WeatherSection(
    weather: WeatherState,
    locationGranted: Boolean,
    connected: Boolean,
    onLocationGranted: () -> Unit,
    onSendNow: () -> Unit,
) {
    val launcher = rememberLauncherForActivityResult(ActivityResultContracts.RequestMultiplePermissions()) {
        onLocationGranted()
    }
    val timeFormat = DateTimeFormatter.ofPattern("HH:mm")

    Section(title = "Weather", icon = R.drawable.ic_weather) {
        if (!locationGranted) {
            Text("Allow approximate location so RetroWatch can send the forecast for where you are. It is updated every hour while the watch is connected.")
            Button(onClick = { launcher.launch(Permissions.location) }) { Text("Allow location") }
            return@Section
        }

        val report = weather.lastReport
        InfoRow("Place", weather.place?.city?.ifEmpty { "Unknown town" } ?: "Finding…")
        InfoRow("Now", report?.let { "${it.temperatureCelsius}° ${conditionLabel(it.condition)}, ${it.humidityPercent}% humidity" } ?: "-")
        InfoRow("Today", report?.let { "${it.today.lowCelsius}° to ${it.today.highCelsius}°" } ?: "-")
        InfoRow("Sent to watch", weather.lastSent?.format(timeFormat) ?: "-")
        weather.error?.let { Text("Last update failed: $it", color = MaterialTheme.colorScheme.error) }
        OutlinedButton(onClick = onSendNow, enabled = connected) { Text("Send weather now") }
        weather.creditLine?.let { Text(it, style = MaterialTheme.typography.bodySmall) }
    }
}

private fun conditionLabel(condition: WeatherCondition): String =
    condition.name.lowercase().replace('_', ' ')

private fun connectionLabel(state: ConnectionState): String = when (state) {
    ConnectionState.DISCONNECTED -> "Disconnected"
    ConnectionState.BLUETOOTH_OFF -> "Bluetooth is off"
    ConnectionState.CONNECTING -> "Connecting…"
    ConnectionState.READY -> "Connected"
}
