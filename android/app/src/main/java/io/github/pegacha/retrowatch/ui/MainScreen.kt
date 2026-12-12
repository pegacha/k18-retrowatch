package io.github.pegacha.retrowatch.ui

import android.content.Intent
import android.net.Uri
import android.provider.Settings
import androidx.activity.compose.rememberLauncherForActivityResult
import androidx.activity.result.contract.ActivityResultContracts
import androidx.compose.foundation.clickable
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.rememberScrollState
import androidx.compose.foundation.verticalScroll
import androidx.compose.material3.Button
import androidx.compose.material3.Card
import androidx.compose.material3.CircularProgressIndicator
import androidx.compose.material3.ExperimentalMaterial3Api
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.OutlinedButton
import androidx.compose.material3.Scaffold
import androidx.compose.material3.Text
import androidx.compose.material3.TextButton
import androidx.compose.material3.TopAppBar
import androidx.compose.runtime.Composable
import androidx.compose.runtime.getValue
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.platform.LocalContext
import androidx.compose.ui.unit.dp
import androidx.lifecycle.compose.collectAsStateWithLifecycle
import io.github.pegacha.retrowatch.ble.ConnectionState
import io.github.pegacha.retrowatch.ble.FoundWatch
import io.github.pegacha.retrowatch.data.Permissions
import androidx.health.connect.client.PermissionController
import io.github.pegacha.retrowatch.health.HealthConnectExport
import io.github.pegacha.retrowatch.health.HealthConnectState
import io.github.pegacha.retrowatch.history.HistoryState
import io.github.pegacha.retrowatch.protocol.MeasureKind
import io.github.pegacha.retrowatch.protocol.WeatherCondition
import io.github.pegacha.retrowatch.update.UpdateState
import io.github.pegacha.retrowatch.watch.MeasurementState
import io.github.pegacha.retrowatch.watch.WatchStatus
import io.github.pegacha.retrowatch.weather.WeatherState
import java.time.format.DateTimeFormatter

@OptIn(ExperimentalMaterial3Api::class)
@Composable
fun MainScreen(viewModel: MainViewModel, onOpenSettings: () -> Unit, onOpenNotificationApps: () -> Unit) {
    val status by viewModel.watchStatus.collectAsStateWithLifecycle()
    val permissions by viewModel.permissions.collectAsStateWithLifecycle()
    val scan by viewModel.scan.collectAsStateWithLifecycle()
    val weather by viewModel.weather.collectAsStateWithLifecycle()
    val updates by viewModel.updates.collectAsStateWithLifecycle()
    val history by viewModel.history.collectAsStateWithLifecycle()
    val measurement by viewModel.measurement.collectAsStateWithLifecycle()
    val healthConnect by viewModel.healthConnect.collectAsStateWithLifecycle()

    Scaffold(topBar = { TopAppBar(title = { Text("RetroWatch") }) }) { padding ->
        Column(
            modifier = Modifier
                .fillMaxSize()
                .padding(padding)
                .padding(16.dp)
                .verticalScroll(rememberScrollState()),
            verticalArrangement = Arrangement.spacedBy(16.dp),
        ) {
            when {
                !permissions.allGranted -> PermissionsCard(onGranted = viewModel::onResume)

                status.savedAddress == null -> PairingCard(
                    scan = scan,
                    onScan = viewModel::startScan,
                    onPick = viewModel::pair,
                )

                else -> {
                    StatusCard(status = status, onRefresh = viewModel::refresh)
                    Button(onClick = onOpenSettings, modifier = Modifier.fillMaxWidth()) {
                        Text("Watch settings: alarms, reminders, display")
                    }
                    TodayCard(status = status, history = history)
                    MeasureCard(
                        measurement = measurement,
                        connected = status.connection == ConnectionState.READY,
                        onStart = viewModel::startMeasurement,
                        onStop = viewModel::stopMeasurement,
                    )
                    SleepCard(history = history)
                    WeekCard(
                        history = history,
                        connected = status.connection == ConnectionState.READY,
                        onSync = viewModel::syncHistory,
                    )
                    HealthConnectCard(healthConnect = healthConnect, onPermissionsChanged = viewModel::onResume)
                    ActionsCard(
                        enabled = status.connection == ConnectionState.READY,
                        onSyncTime = viewModel::syncTime,
                        onFindWatch = viewModel::findWatch,
                        onTestNotification = viewModel::sendTestNotification,
                    )
                    WeatherCard(
                        weather = weather,
                        locationGranted = permissions.location,
                        connected = status.connection == ConnectionState.READY,
                        onLocationGranted = viewModel::onResume,
                        onSendNow = viewModel::sendWeatherNow,
                    )
                    NotificationAccessCard(granted = permissions.notificationAccess, onChooseApps = onOpenNotificationApps)
                    UpdatesCard(
                        updates = updates,
                        canInstall = permissions.installUpdates,
                        onCheckNow = viewModel::checkForUpdates,
                    )
                    TextButton(onClick = viewModel::forgetWatch) { Text("Forget this watch") }
                }
            }
        }
    }
}

@Composable
private fun PermissionsCard(onGranted: () -> Unit) {
    val launcher = rememberLauncherForActivityResult(ActivityResultContracts.RequestMultiplePermissions()) {
        onGranted()
    }

    SectionCard(title = "Permissions needed") {
        Text("RetroWatch needs Bluetooth access to find and talk to your watch, and permission to show a notification while it stays connected.")
        Button(onClick = { launcher.launch(Permissions.all) }) { Text("Grant permissions") }
    }
}

@Composable
private fun PairingCard(scan: ScanState, onScan: () -> Unit, onPick: (FoundWatch) -> Unit) {
    SectionCard(title = "Pair your watch") {
        Text("Wake the watch and make sure no other app is connected to it.")

        Row(verticalAlignment = Alignment.CenterVertically, horizontalArrangement = Arrangement.spacedBy(12.dp)) {
            Button(onClick = onScan, enabled = !scan.isScanning) { Text("Find my watch") }
            if (scan.isScanning) CircularProgressIndicator()
        }

        scan.error?.let { Text(it, color = MaterialTheme.colorScheme.error) }

        scan.foundWatches.forEach { watch ->
            Text(
                text = "${watch.name}  ·  ${watch.address}  ·  ${watch.signalStrength} dBm",
                modifier = Modifier
                    .fillMaxWidth()
                    .clickable { onPick(watch) }
                    .padding(vertical = 12.dp),
            )
        }

        if (!scan.isScanning && scan.foundWatches.isEmpty() && scan.error == null) {
            Text("No watch found yet.", style = MaterialTheme.typography.bodySmall)
        }
    }
}

@Composable
private fun StatusCard(status: WatchStatus, onRefresh: () -> Unit) {
    val timeFormat = DateTimeFormatter.ofPattern("yyyy-MM-dd HH:mm:ss")

    SectionCard(title = "Watch") {
        InfoRow("Status", connectionLabel(status.connection))
        InfoRow("Address", status.savedAddress ?: "-")
        InfoRow("Firmware", status.deviceInfo?.let { "${it.firmwareVersion} (0x%04X)".format(it.firmwareVersion) } ?: "-")
        InfoRow("Battery", status.batteryPercent?.let { if (status.charging) "$it%, charging" else "$it%" } ?: "-")
        InfoRow("Clock set to", status.lastTimeSync?.format(timeFormat) ?: "-")
        OutlinedButton(onClick = onRefresh, enabled = status.connection == ConnectionState.READY) {
            Text("Refresh")
        }
    }
}

@Composable
private fun TodayCard(status: WatchStatus, history: HistoryState) {
    val timeFormat = DateTimeFormatter.ofPattern("HH:mm")
    val activity = status.activity
    val health = history.latestHealth

    SectionCard(title = "Today") {
        InfoRow("Steps", activity?.steps?.toString() ?: "-")
        InfoRow("Distance", activity?.let { "${it.distance} m" } ?: "-")
        InfoRow("Calories", activity?.let { "${it.calories} kcal" } ?: "-")
        if (health != null) {
            Text("Last measured at ${health.time.format(timeFormat)}", style = MaterialTheme.typography.bodySmall)
            if (health.heartRate > 0) InfoRow("Heart rate", "${health.heartRate} bpm")
            if (health.systolic > 0) InfoRow("Blood pressure", "${health.systolic}/${health.diastolic}")
            if (health.bloodOxygen > 0) InfoRow("Blood oxygen", "${health.bloodOxygen}%")
        }
    }
}

@Composable
private fun MeasureCard(
    measurement: MeasurementState,
    connected: Boolean,
    onStart: (MeasureKind) -> Unit,
    onStop: () -> Unit,
) {
    val latest = measurement.latest

    SectionCard(title = "Measure now") {
        if (measurement.running != null) {
            Text("Keep the watch still on your wrist… ${measurement.secondsLeft} s")
            OutlinedButton(onClick = onStop) { Text("Stop") }
        } else {
            Row(horizontalArrangement = Arrangement.spacedBy(8.dp)) {
                OutlinedButton(onClick = { onStart(MeasureKind.HEART_RATE) }, enabled = connected) { Text("Heart rate") }
                OutlinedButton(onClick = { onStart(MeasureKind.BLOOD_PRESSURE) }, enabled = connected) { Text("Pressure") }
                OutlinedButton(onClick = { onStart(MeasureKind.BLOOD_OXYGEN) }, enabled = connected) { Text("SpO₂") }
            }
        }
        if (latest != null) {
            if (latest.heartRate > 0) InfoRow("Heart rate", "${latest.heartRate} bpm")
            if (latest.systolic > 0) InfoRow("Blood pressure", "${latest.systolic}/${latest.diastolic}")
            if (latest.bloodOxygen > 0) InfoRow("Blood oxygen", "${latest.bloodOxygen}%")
        }
    }
}

@Composable
private fun SleepCard(history: HistoryState) {
    val sleep = history.lastNight
    val timeFormat = DateTimeFormatter.ofPattern("HH:mm")

    SectionCard(title = "Last night") {
        if (sleep == null) {
            Text("No sleep recorded. Wear the watch to bed to see it here.")
            return@SectionCard
        }
        InfoRow("Asleep", "${hoursAndMinutes(sleep.asleepMinutes)} (${sleep.start.format(timeFormat)} to ${sleep.end.format(timeFormat)})")
        InfoRow("Deep", hoursAndMinutes(sleep.deepMinutes))
        InfoRow("Light", hoursAndMinutes(sleep.lightMinutes))
        InfoRow("Restless", hoursAndMinutes(sleep.restlessMinutes))
        InfoRow("Awake", hoursAndMinutes(sleep.awakeMinutes))
    }
}

@Composable
private fun WeekCard(history: HistoryState, connected: Boolean, onSync: () -> Unit) {
    val dayFormat = DateTimeFormatter.ofPattern("EEE d MMM")
    val timeFormat = DateTimeFormatter.ofPattern("HH:mm")

    SectionCard(title = "Steps this week") {
        history.week.asReversed().forEach { day ->
            InfoRow(day.date.format(dayFormat), if (day.steps > 0) "${day.steps}" else "-")
        }
        InfoRow("Synced from watch", history.lastSynced?.format(timeFormat) ?: "-")
        OutlinedButton(onClick = onSync, enabled = connected) { Text("Sync now") }
    }
}

private fun hoursAndMinutes(minutes: Int): String = "%dh %02dm".format(minutes / 60, minutes % 60)

@Composable
private fun HealthConnectCard(healthConnect: HealthConnectState, onPermissionsChanged: () -> Unit) {
    val timeFormat = DateTimeFormatter.ofPattern("HH:mm")
    val requestPermissions = rememberLauncherForActivityResult(
        PermissionController.createRequestPermissionResultContract(),
    ) { onPermissionsChanged() }

    SectionCard(title = "Health Connect") {
        when {
            !healthConnect.available -> Text("Health Connect isn't available on this phone.")
            !healthConnect.permitted -> {
                Text("Copy steps, sleep, heart rate, blood pressure and SpO₂ to Health Connect, for other health apps.")
                Button(onClick = { requestPermissions.launch(HealthConnectExport.PERMISSIONS) }) { Text("Connect") }
            }
            else -> {
                Text("On. Watch data is copied after every sync.")
                InfoRow("Last copied", healthConnect.lastExport?.format(timeFormat) ?: "-")
            }
        }
        healthConnect.error?.let { Text("Last copy failed: $it", style = MaterialTheme.typography.bodySmall) }
    }
}

@Composable
private fun ActionsCard(
    enabled: Boolean,
    onSyncTime: () -> Unit,
    onFindWatch: (Boolean) -> Unit,
    onTestNotification: () -> Unit,
) {
    SectionCard(title = "Try it") {
        Button(onClick = onSyncTime, enabled = enabled) { Text("Set watch clock to phone time") }
        Row(horizontalArrangement = Arrangement.spacedBy(8.dp)) {
            OutlinedButton(onClick = { onFindWatch(true) }, enabled = enabled) { Text("Vibrate") }
            OutlinedButton(onClick = { onFindWatch(false) }, enabled = enabled) { Text("Stop") }
        }
        OutlinedButton(onClick = onTestNotification, enabled = enabled) { Text("Send test notification") }
    }
}

@Composable
private fun WeatherCard(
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

    SectionCard(title = "Weather") {
        if (!locationGranted) {
            Text("Allow approximate location so RetroWatch can send the forecast for where you are. It is updated every hour while the watch is connected.")
            Button(onClick = { launcher.launch(Permissions.location) }) { Text("Allow location") }
            return@SectionCard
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

@Composable
private fun UpdatesCard(updates: UpdateState, canInstall: Boolean, onCheckNow: () -> Unit) {
    val context = LocalContext.current
    val timeFormat = DateTimeFormatter.ofPattern("HH:mm")

    SectionCard(title = "App updates") {
        InfoRow("Installed", "build ${updates.installedBuild}")
        InfoRow("Last checked", updates.lastChecked?.format(timeFormat) ?: "-")
        Text(updates.message, style = MaterialTheme.typography.bodyMedium)
        if (!canInstall) {
            Text("Allow RetroWatch to install apps so it can update itself.")
            Button(onClick = {
                val intent = Intent(Settings.ACTION_MANAGE_UNKNOWN_APP_SOURCES, Uri.parse("package:${context.packageName}"))
                context.startActivity(intent)
            }) { Text("Allow updates") }
        }
        OutlinedButton(onClick = onCheckNow) { Text("Check now") }
    }
}

@Composable
private fun NotificationAccessCard(granted: Boolean, onChooseApps: () -> Unit) {
    val context = LocalContext.current

    SectionCard(title = "Notification forwarding") {
        if (granted) {
            Text("On. New phone notifications are sent to the watch.")
            OutlinedButton(onClick = onChooseApps) { Text("Choose apps") }
        } else {
            Text("Off. Allow RetroWatch to read notifications so it can forward them to the watch.")
            Button(onClick = { context.startActivity(Intent(Settings.ACTION_NOTIFICATION_LISTENER_SETTINGS)) }) {
                Text("Open notification access settings")
            }
        }
    }
}

@Composable
private fun SectionCard(title: String, content: @Composable () -> Unit) {
    Card(modifier = Modifier.fillMaxWidth()) {
        Column(modifier = Modifier.padding(16.dp), verticalArrangement = Arrangement.spacedBy(8.dp)) {
            Text(title, style = MaterialTheme.typography.titleMedium)
            content()
        }
    }
}

@Composable
private fun InfoRow(label: String, value: String) {
    Row(modifier = Modifier.fillMaxWidth(), horizontalArrangement = Arrangement.SpaceBetween) {
        Text(label, style = MaterialTheme.typography.bodyMedium)
        Text(value, style = MaterialTheme.typography.bodyMedium)
    }
}

private fun connectionLabel(state: ConnectionState): String = when (state) {
    ConnectionState.DISCONNECTED -> "Disconnected"
    ConnectionState.CONNECTING -> "Connecting…"
    ConnectionState.READY -> "Connected"
}
