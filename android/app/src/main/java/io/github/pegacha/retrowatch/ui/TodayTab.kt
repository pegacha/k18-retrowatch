package io.github.pegacha.retrowatch.ui

import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.size
import androidx.compose.material3.Icon
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.OutlinedButton
import androidx.compose.material3.Text
import androidx.compose.runtime.Composable
import androidx.compose.runtime.getValue
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.res.painterResource
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.unit.dp
import androidx.lifecycle.compose.collectAsStateWithLifecycle
import io.github.pegacha.retrowatch.R
import io.github.pegacha.retrowatch.ble.ConnectionState
import io.github.pegacha.retrowatch.history.HistoryState
import io.github.pegacha.retrowatch.protocol.MeasureKind
import io.github.pegacha.retrowatch.watch.MeasurementState
import io.github.pegacha.retrowatch.watch.WatchStatus
import java.time.format.DateTimeFormatter

/** What the watch recorded: today's activity, measurements, last night and the week. */
@Composable
fun TodayTab(viewModel: MainViewModel, modifier: Modifier) {
    val status by viewModel.watchStatus.collectAsStateWithLifecycle()
    val history by viewModel.history.collectAsStateWithLifecycle()
    val measurement by viewModel.measurement.collectAsStateWithLifecycle()
    val connected = status.connection == ConnectionState.READY

    TabContent(modifier) {
        ActivitySection(status, history)
        MeasureSection(measurement, connected, viewModel::startMeasurement, viewModel::stopMeasurement)
        SleepSection(history)
        WeekSection(history, connected, viewModel::syncHistory)
    }
}

@Composable
private fun ActivitySection(status: WatchStatus, history: HistoryState) {
    val timeFormat = DateTimeFormatter.ofPattern("HH:mm")
    val activity = status.activity
    val health = history.latestHealth

    HighlightCard {
        Row(verticalAlignment = Alignment.CenterVertically, horizontalArrangement = Arrangement.spacedBy(8.dp)) {
            Icon(painterResource(R.drawable.ic_steps), contentDescription = null, modifier = Modifier.size(18.dp))
            Text("Steps today", style = MaterialTheme.typography.labelLarge)
        }
        Text(
            text = activity?.steps?.let { "%,d".format(it) } ?: "-",
            style = MaterialTheme.typography.displayMedium,
            fontWeight = FontWeight.Bold,
        )
        Text(
            text = activity?.let { "%.2f km  ·  %d kcal".format(it.distance / 1000.0, it.calories) } ?: "Waiting for the watch",
            style = MaterialTheme.typography.bodyLarge,
        )
    }

    if (health != null) {
        Section(title = "Last measured", icon = R.drawable.ic_measured) {
            InfoRow("At", health.time.format(timeFormat))
            if (health.heartRate > 0) InfoRow("Heart rate", "${health.heartRate} bpm")
            if (health.systolic > 0) InfoRow("Blood pressure", "${health.systolic}/${health.diastolic}")
            if (health.bloodOxygen > 0) InfoRow("Blood oxygen", "${health.bloodOxygen}%")
        }
    }
}

@Composable
private fun MeasureSection(
    measurement: MeasurementState,
    connected: Boolean,
    onStart: (MeasureKind) -> Unit,
    onStop: () -> Unit,
) {
    val latest = measurement.latest

    Section(title = "Measure now", icon = R.drawable.ic_measure) {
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
private fun SleepSection(history: HistoryState) {
    val sleep = history.lastNight
    val timeFormat = DateTimeFormatter.ofPattern("HH:mm")

    Section(title = "Last night", icon = R.drawable.ic_sleep) {
        if (sleep == null) {
            Text("No sleep recorded. Wear the watch to bed to see it here.")
            return@Section
        }
        InfoRow("Asleep", "${hoursAndMinutes(sleep.asleepMinutes)} (${sleep.start.format(timeFormat)} to ${sleep.end.format(timeFormat)})")
        InfoRow("Deep", hoursAndMinutes(sleep.deepMinutes))
        InfoRow("Light", hoursAndMinutes(sleep.lightMinutes))
        InfoRow("Restless", hoursAndMinutes(sleep.restlessMinutes))
        InfoRow("Awake", hoursAndMinutes(sleep.awakeMinutes))
    }
}

@Composable
private fun WeekSection(history: HistoryState, connected: Boolean, onSync: () -> Unit) {
    val dayFormat = DateTimeFormatter.ofPattern("EEE d MMM")
    val timeFormat = DateTimeFormatter.ofPattern("HH:mm")

    Section(title = "Steps this week", icon = R.drawable.ic_steps) {
        history.week.asReversed().forEach { day ->
            InfoRow(day.date.format(dayFormat), if (day.steps > 0) "${day.steps}" else "-")
        }
        InfoRow("Synced from watch", history.lastSynced?.format(timeFormat) ?: "-")
        OutlinedButton(onClick = onSync, enabled = connected) { Text("Sync now") }
    }
}

private fun hoursAndMinutes(minutes: Int): String = "%dh %02dm".format(minutes / 60, minutes % 60)
