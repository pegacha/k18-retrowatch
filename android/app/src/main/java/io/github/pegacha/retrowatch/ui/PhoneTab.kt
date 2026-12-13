package io.github.pegacha.retrowatch.ui

import android.content.Intent
import android.provider.Settings
import androidx.activity.compose.rememberLauncherForActivityResult
import androidx.compose.material3.Button
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.OutlinedButton
import androidx.compose.material3.Text
import androidx.compose.runtime.Composable
import androidx.compose.runtime.getValue
import androidx.compose.ui.Modifier
import androidx.compose.ui.platform.LocalContext
import androidx.health.connect.client.PermissionController
import androidx.lifecycle.compose.collectAsStateWithLifecycle
import io.github.pegacha.retrowatch.R
import io.github.pegacha.retrowatch.health.HealthConnectExport
import io.github.pegacha.retrowatch.health.HealthConnectState
import java.time.format.DateTimeFormatter

/** What RetroWatch does on the phone: forwarding notifications and copying data to Health Connect. */
@Composable
fun PhoneTab(viewModel: MainViewModel, modifier: Modifier, onChooseNotificationApps: () -> Unit) {
    val permissions by viewModel.permissions.collectAsStateWithLifecycle()
    val healthConnect by viewModel.healthConnect.collectAsStateWithLifecycle()

    TabContent(modifier) {
        NotificationsSection(permissions.notificationAccess, onChooseNotificationApps)
        HealthConnectSection(healthConnect, onPermissionsChanged = viewModel::onResume)
    }
}

@Composable
private fun NotificationsSection(granted: Boolean, onChooseApps: () -> Unit) {
    val context = LocalContext.current

    Section(title = "Notifications", icon = R.drawable.ic_notifications) {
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
private fun HealthConnectSection(healthConnect: HealthConnectState, onPermissionsChanged: () -> Unit) {
    val timeFormat = DateTimeFormatter.ofPattern("HH:mm")
    val requestPermissions = rememberLauncherForActivityResult(
        PermissionController.createRequestPermissionResultContract(),
    ) { onPermissionsChanged() }

    Section(title = "Health Connect", icon = R.drawable.ic_health_connect) {
        when {
            !healthConnect.available -> Text("Health Connect isn't available on this phone.")
            !healthConnect.permitted -> {
                Text("Copy steps, sleep, heart rate, blood pressure and SpO₂ to Health Connect, for other health apps.")
                Button(onClick = { requestPermissions.launch(HealthConnectExport.PERMISSIONS) }) { Text("Connect") }
            }
            else -> {
                Text("On. Watch data is copied after every sync.")
                InfoRow("Last copied", healthConnect.lastExport?.format(timeFormat) ?: "-")
                Text(
                    "To see it in Google Health, open Connections → Partner apps → Sync your favorite health apps there. It reads everything except blood pressure.",
                    style = MaterialTheme.typography.bodySmall,
                    color = MaterialTheme.colorScheme.onSurfaceVariant,
                )
            }
        }
        healthConnect.error?.let { Text("Last copy failed: $it", style = MaterialTheme.typography.bodySmall) }
    }
}
