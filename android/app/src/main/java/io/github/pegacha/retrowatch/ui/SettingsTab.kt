package io.github.pegacha.retrowatch.ui

import android.app.TimePickerDialog
import android.content.Intent
import android.net.Uri
import android.provider.Settings
import androidx.compose.foundation.BorderStroke
import androidx.compose.foundation.clickable
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.ExperimentalLayoutApi
import androidx.compose.foundation.layout.FlowRow
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.lazy.LazyColumn
import androidx.compose.foundation.lazy.items
import androidx.compose.foundation.shape.CircleShape
import androidx.compose.foundation.text.KeyboardOptions
import androidx.compose.material3.AlertDialog
import androidx.compose.material3.Button
import androidx.compose.material3.FilterChip
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.OutlinedButton
import androidx.compose.material3.OutlinedTextField
import androidx.compose.material3.Surface
import androidx.compose.material3.Switch
import androidx.compose.material3.Text
import androidx.compose.material3.TextButton
import androidx.compose.runtime.Composable
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.setValue
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.platform.LocalContext
import androidx.compose.ui.text.input.KeyboardType
import androidx.compose.ui.text.style.TextDecoration
import androidx.compose.ui.unit.dp
import androidx.lifecycle.compose.collectAsStateWithLifecycle
import io.github.pegacha.retrowatch.R
import io.github.pegacha.retrowatch.ble.ConnectionState
import io.github.pegacha.retrowatch.protocol.Alarm
import io.github.pegacha.retrowatch.protocol.DailyReminders
import io.github.pegacha.retrowatch.protocol.TimeWindow
import io.github.pegacha.retrowatch.protocol.WatchCommands
import io.github.pegacha.retrowatch.protocol.WatchLanguage
import io.github.pegacha.retrowatch.settings.ScheduledSwitch
import io.github.pegacha.retrowatch.settings.WatchSettings
import io.github.pegacha.retrowatch.update.UpdateState
import java.time.DayOfWeek
import java.time.LocalTime
import java.time.format.DateTimeFormatter
import java.time.format.TextStyle
import java.util.Locale

/**
 * The watch's settings, then the app's own updates. Watch settings stay on the phone until
 * "Save"; the bar offering it only shows while there is something to save.
 */
@Composable
fun SettingsTab(viewModel: MainViewModel, modifier: Modifier, onOpenAppearance: () -> Unit, onOpenFirmware: () -> Unit) {
    val saved by viewModel.watchSettings.collectAsStateWithLifecycle()
    val status by viewModel.watchStatus.collectAsStateWithLifecycle()
    val permissions by viewModel.permissions.collectAsStateWithLifecycle()
    val updates by viewModel.updates.collectAsStateWithLifecycle()
    var draft by remember(saved) { mutableStateOf(saved) }

    Column(modifier) {
        if (draft != saved) {
            SaveBar(
                connected = status.connection == ConnectionState.READY,
                onSave = { viewModel.saveWatchSettings(draft) },
                onDiscard = { draft = saved },
            )
        }
        TabContent(Modifier.weight(1f)) {
            DisplaySection(draft) { draft = it }
            if (status.runningRetroWatch) {
                WatchFaceSection(draft, status.batteryPercent, status.activity?.steps) { draft = it }
            }
            AlarmsSection(draft) { draft = it }
            RemindersSection(draft) { draft = it }
            HealthSection(draft) { draft = it }
            ProfileSection(draft) { draft = it }
            AppearanceSection(onOpenAppearance)
            UpdatesSection(updates, permissions.installUpdates, viewModel::checkForUpdates)
            FirmwareSection(onOpenFirmware)
            AboutSection()
        }
    }
}

@Composable
private fun SaveBar(connected: Boolean, onSave: () -> Unit, onDiscard: () -> Unit) {
    Surface(
        modifier = Modifier.padding(horizontal = 16.dp, vertical = 4.dp),
        shape = CircleShape,
        color = MaterialTheme.colorScheme.primaryContainer,
        border = BorderStroke(1.dp, MaterialTheme.colorScheme.primary.copy(alpha = 0.6f)),
    ) {
        Row(
            modifier = Modifier
                .fillMaxWidth()
                .padding(start = 20.dp, end = 8.dp, top = 4.dp, bottom = 4.dp),
            verticalAlignment = Alignment.CenterVertically,
        ) {
            Text(
                text = if (connected) "Unsaved changes" else "Unsaved changes (sent when the watch connects)",
                modifier = Modifier.weight(1f),
                style = MaterialTheme.typography.bodyMedium,
            )
            TextButton(onClick = onDiscard) { Text("Undo") }
            Button(onClick = onSave) { Text("Save") }
        }
    }
}

@Composable
private fun DisplaySection(settings: WatchSettings, onChange: (WatchSettings) -> Unit) {
    var choosingLanguage by remember { mutableStateOf(false) }

    Section(title = "Display", icon = R.drawable.ic_display) {
        SwitchRow("12-hour clock", settings.twelveHourClock) { onChange(settings.copy(twelveHourClock = it)) }
        Row(
            modifier = Modifier
                .fillMaxWidth()
                .clickable { choosingLanguage = true },
            horizontalArrangement = Arrangement.SpaceBetween,
        ) {
            Text("Language")
            Text(languageName(settings.language))
        }
        ScheduledSwitchRows("Raise to wake", settings.raiseToWake) { onChange(settings.copy(raiseToWake = it)) }
    }

    if (choosingLanguage) {
        LanguageDialog(
            onPick = { language ->
                onChange(settings.copy(language = language))
                choosingLanguage = false
            },
            onDismiss = { choosingLanguage = false },
        )
    }
}

@Composable
private fun AlarmsSection(settings: WatchSettings, onChange: (WatchSettings) -> Unit) {
    Section(title = "Alarms", icon = R.drawable.ic_alarms) {
        settings.ownAlarms.forEach { alarm ->
            AlarmEditor(alarm) { changed ->
                onChange(settings.copy(alarms = settings.alarms.map { if (it.slot == changed.slot) changed else it }))
            }
        }
        SwitchRow("Copy Sleep as Android's next alarm to the watch", settings.followSleepAsAndroid) {
            onChange(settings.copy(followSleepAsAndroid = it))
        }
        Text(
            "Uses the watch's last alarm, so the watch rings even if the phone is out of reach. " +
                "While a Sleep as Android alarm rings, the watch buzzes too, and \"find phone\" " +
                "on the watch snoozes it.",
            style = MaterialTheme.typography.bodySmall,
        )
    }
}

@Composable
private fun AlarmEditor(alarm: Alarm, onChange: (Alarm) -> Unit) {
    Column(verticalArrangement = Arrangement.spacedBy(4.dp)) {
        Row(verticalAlignment = Alignment.CenterVertically) {
            TimeButton(alarm.time) { onChange(alarm.copy(time = it)) }
            Text(
                text = if (alarm.days.isEmpty()) "once" else "repeats",
                modifier = Modifier.weight(1f),
                style = MaterialTheme.typography.bodySmall,
            )
            Switch(checked = alarm.enabled, onCheckedChange = { onChange(alarm.copy(enabled = it)) })
        }
        if (alarm.enabled) {
            DayChips(alarm.days) { onChange(alarm.copy(days = it)) }
            OutlinedTextField(
                value = alarm.label,
                onValueChange = { onChange(alarm.copy(label = it.take(MAX_ALARM_LABEL_CHARS))) },
                label = { Text("Label (optional, $MAX_ALARM_LABEL_CHARS letters)") },
                singleLine = true,
                modifier = Modifier.fillMaxWidth(),
            )
        }
    }
}

@Composable
private fun RemindersSection(settings: WatchSettings, onChange: (WatchSettings) -> Unit) {
    val sedentary = settings.sedentaryReminder

    Section(title = "Reminders", icon = R.drawable.ic_reminders) {
        SwitchRow("Move reminder", sedentary.enabled) {
            onChange(settings.copy(sedentaryReminder = sedentary.copy(enabled = it)))
        }
        if (sedentary.enabled) {
            WindowRow(sedentary.window) { onChange(settings.copy(sedentaryReminder = sedentary.copy(window = it))) }
            DayChips(sedentary.days) { onChange(settings.copy(sedentaryReminder = sedentary.copy(days = it))) }
        }
        ScheduledSwitchRows("Do not disturb", settings.doNotDisturb) { onChange(settings.copy(doNotDisturb = it)) }
        ScheduledSwitchRows("Sleep tracking", settings.sleepTracking) { onChange(settings.copy(sleepTracking = it)) }
        SwitchRow("Buzz when the phone is out of reach", settings.disconnectAlert) {
            onChange(settings.copy(disconnectAlert = it))
        }
    }
}

@Composable
private fun HealthSection(settings: WatchSettings, onChange: (WatchSettings) -> Unit) {
    val heartRate = settings.heartRateAlarm

    Section(title = "Health", icon = R.drawable.ic_health) {
        DailyRemindersEditor("Drink water", settings.waterReminders, WatchCommands.MAX_WATER_REMINDERS) {
            onChange(settings.copy(waterReminders = it))
        }
        DailyRemindersEditor("Take a breath", settings.breathingReminders, WatchCommands.MAX_BREATHING_REMINDERS) {
            onChange(settings.copy(breathingReminders = it))
        }
        SwitchRow("High heart rate alert", heartRate.enabled) {
            onChange(settings.copy(heartRateAlarm = heartRate.copy(enabled = it)))
        }
        if (heartRate.enabled) {
            Text("Buzz above:", style = MaterialTheme.typography.bodySmall)
            ChoiceChips(HEART_RATE_LIMITS, heartRate.limitBpm, label = { "$it bpm" }) {
                onChange(settings.copy(heartRateAlarm = heartRate.copy(limitBpm = it)))
            }
        }
        SwitchRow("Measure heart rate, blood pressure and SpO₂ every half hour", settings.autoMeasure) {
            onChange(settings.copy(autoMeasure = it))
        }
    }
}

/** A switch, then the reminder times: tap one to change it, × to remove it, + to add one. */
@OptIn(ExperimentalLayoutApi::class)
@Composable
private fun DailyRemindersEditor(label: String, reminders: DailyReminders, maxTimes: Int, onChange: (DailyReminders) -> Unit) {
    SwitchRow(label, reminders.enabled) { onChange(reminders.copy(enabled = it)) }
    if (!reminders.enabled) return

    FlowRow(verticalArrangement = Arrangement.Center) {
        reminders.times.sorted().forEach { time ->
            Row(verticalAlignment = Alignment.CenterVertically) {
                TimeButton(time) { picked -> onChange(reminders.copy(times = (reminders.times - time + picked).distinct())) }
                TextButton(onClick = { onChange(reminders.copy(times = reminders.times - time)) }) { Text("×") }
            }
        }
        if (reminders.times.size < maxTimes) {
            TextButton(onClick = { onChange(reminders.copy(times = reminders.times + LocalTime.NOON)) }) { Text("+ Add") }
        }
    }
}

@OptIn(ExperimentalLayoutApi::class)
@Composable
private fun <T> ChoiceChips(choices: List<T>, selected: T, label: (T) -> String, onPick: (T) -> Unit) {
    FlowRow(horizontalArrangement = Arrangement.spacedBy(4.dp)) {
        choices.forEach { choice ->
            FilterChip(selected = choice == selected, onClick = { onPick(choice) }, label = { Text(label(choice)) })
        }
    }
}

@Composable
private fun ProfileSection(settings: WatchSettings, onChange: (WatchSettings) -> Unit) {
    val profile = settings.profile

    Section(title = "You", icon = R.drawable.ic_profile) {
        Text(
            "The watch uses these to work out distance and calories.",
            style = MaterialTheme.typography.bodySmall,
        )
        Row(horizontalArrangement = Arrangement.spacedBy(8.dp)) {
            FilterChip(selected = profile.isMale, onClick = { onChange(settings.copy(profile = profile.copy(isMale = true))) }, label = { Text("Male") })
            FilterChip(selected = !profile.isMale, onClick = { onChange(settings.copy(profile = profile.copy(isMale = false))) }, label = { Text("Female") })
        }
        NumberField("Age", profile.age) { onChange(settings.copy(profile = profile.copy(age = it))) }
        NumberField("Height (cm)", profile.heightCm) { onChange(settings.copy(profile = profile.copy(heightCm = it))) }
        NumberField("Weight (kg)", profile.weightKg) { onChange(settings.copy(profile = profile.copy(weightKg = it))) }
        NumberField("Daily step goal", profile.stepGoal) { onChange(settings.copy(profile = profile.copy(stepGoal = it))) }
    }
}

@Composable
private fun UpdatesSection(updates: UpdateState, canInstall: Boolean, onCheckNow: () -> Unit) {
    val context = LocalContext.current
    val timeFormat = DateTimeFormatter.ofPattern("HH:mm")

    Section(title = "App updates", icon = R.drawable.ic_update) {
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

/** Credits, including the attribution the app icon's licence requires. */
@Composable
private fun AppearanceSection(onOpen: () -> Unit) {
    Section(title = "Appearance", icon = R.drawable.ic_display) {
        Text("Theme, colours and the moving background of this app.")
        OutlinedButton(onClick = onOpen) { Text("Customise") }
    }
}

@Composable
private fun FirmwareSection(onOpen: () -> Unit) {
    Section(title = "Watch firmware", icon = R.drawable.ic_update) {
        Text("Back up the watch's own firmware with our dumper, and probe the board while it runs. Experimental.")
        OutlinedButton(onClick = onOpen) { Text("Open") }
    }
}

@Composable
private fun AboutSection() {
    Section(title = "About", icon = R.drawable.ic_about) {
        Text("RetroWatch is an unofficial app for the KW18 watch. It isn't made by or linked to the watch's maker.")
        CreditLink(APP_ICON_CREDIT, APP_ICON_CREDIT_LINK)
        CreditLink(ICONS_CREDIT, ICONS_CREDIT_LINK)
    }
}

@Composable
private fun CreditLink(text: String, url: String) {
    val context = LocalContext.current

    Text(
        text = text,
        modifier = Modifier.clickable { context.startActivity(Intent(Intent.ACTION_VIEW, Uri.parse(url))) },
        style = MaterialTheme.typography.bodySmall,
        color = MaterialTheme.colorScheme.primary,
        textDecoration = TextDecoration.Underline,
    )
}

/** Icon credits, worded as Flaticon asks. The README lists every icon used. */
private const val APP_ICON_CREDIT = "App icon: Casio icons created by juicy_fish - Flaticon"
private const val APP_ICON_CREDIT_LINK = "https://www.flaticon.com/free-icons/casio"
private const val ICONS_CREDIT = "Other icons created by juicy_fish - Flaticon"
private const val ICONS_CREDIT_LINK = "https://www.flaticon.com/authors/juicy-fish"

@Composable
private fun ScheduledSwitchRows(label: String, value: ScheduledSwitch, onChange: (ScheduledSwitch) -> Unit) {
    SwitchRow(label, value.enabled) { onChange(value.copy(enabled = it)) }
    if (value.enabled) {
        WindowRow(value.window) { onChange(value.copy(window = it)) }
    }
}

@Composable
private fun WindowRow(window: TimeWindow, onChange: (TimeWindow) -> Unit) {
    Row(verticalAlignment = Alignment.CenterVertically) {
        Text("From")
        TimeButton(window.start) { onChange(window.copy(start = it)) }
        Text("to")
        TimeButton(window.end) { onChange(window.copy(end = it)) }
    }
}

@Composable
private fun TimeButton(time: LocalTime, onPick: (LocalTime) -> Unit) {
    val context = LocalContext.current
    TextButton(onClick = {
        TimePickerDialog(context, { _, hour, minute -> onPick(LocalTime.of(hour, minute)) }, time.hour, time.minute, true).show()
    }) {
        Text(time.format(TIME_FORMAT), style = MaterialTheme.typography.titleMedium)
    }
}

@OptIn(ExperimentalLayoutApi::class)
@Composable
private fun DayChips(days: Set<DayOfWeek>, onChange: (Set<DayOfWeek>) -> Unit) {
    FlowRow(horizontalArrangement = Arrangement.spacedBy(4.dp)) {
        DayOfWeek.entries.forEach { day ->
            FilterChip(
                selected = day in days,
                onClick = { onChange(if (day in days) days - day else days + day) },
                label = { Text(day.getDisplayName(TextStyle.SHORT, Locale.getDefault())) },
            )
        }
    }
}

@Composable
private fun NumberField(label: String, value: Int, onChange: (Int) -> Unit) {
    OutlinedTextField(
        value = value.toString(),
        onValueChange = { text -> text.filter(Char::isDigit).take(6).toIntOrNull()?.let(onChange) },
        label = { Text(label) },
        singleLine = true,
        keyboardOptions = KeyboardOptions(keyboardType = KeyboardType.Number),
        modifier = Modifier.fillMaxWidth(),
    )
}

@Composable
private fun LanguageDialog(onPick: (WatchLanguage) -> Unit, onDismiss: () -> Unit) {
    AlertDialog(
        onDismissRequest = onDismiss,
        title = { Text("Watch language") },
        text = {
            LazyColumn {
                items(WatchLanguage.entries) { language ->
                    Text(
                        text = languageName(language),
                        modifier = Modifier
                            .fillMaxWidth()
                            .clickable { onPick(language) }
                            .padding(vertical = 12.dp),
                    )
                }
            }
        },
        confirmButton = { TextButton(onClick = onDismiss) { Text("Cancel") } },
    )
}

/** The language's own name, e.g. "Português". */
private fun languageName(language: WatchLanguage): String {
    val locale = Locale.forLanguageTag(language.languageTag)
    return locale.getDisplayName(locale).replaceFirstChar { it.titlecase(locale) }
}

private val TIME_FORMAT: DateTimeFormatter = DateTimeFormatter.ofPattern("HH:mm")
private const val MAX_ALARM_LABEL_CHARS = 8
private val HEART_RATE_LIMITS = (90..180 step 10).toList() // the vendor app's choices
