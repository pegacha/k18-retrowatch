package io.github.pegacha.retrowatch.phone

import android.app.NotificationChannel
import android.app.NotificationManager
import android.app.PendingIntent
import android.content.Context
import android.content.Intent
import androidx.core.app.NotificationCompat
import androidx.core.app.NotificationManagerCompat
import io.github.pegacha.retrowatch.R
import io.github.pegacha.retrowatch.ui.MainActivity
import io.github.pegacha.retrowatch.watch.WatchManager
import kotlinx.coroutines.CoroutineScope
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.SupervisorJob
import kotlinx.coroutines.launch

/**
 * Posts a phone notification when the watch battery drops to [LOW_PERCENT], once per discharge:
 * it can alert again only after the watch has charged.
 */
class BatteryAlert(
    context: Context,
    watchManager: WatchManager,
    private val optionsStore: PhoneOptionsStore,
) {
    private val appContext = context.applicationContext
    private val scope = CoroutineScope(SupervisorJob() + Dispatchers.Default)
    private var alerted = false

    init {
        appContext.getSystemService(NotificationManager::class.java).createNotificationChannel(
            NotificationChannel(CHANNEL_ID, "Watch battery", NotificationManager.IMPORTANCE_DEFAULT),
        )
        scope.launch {
            watchManager.status.collect { status ->
                val percent = status.batteryPercent ?: return@collect
                when {
                    status.charging || percent >= RESET_PERCENT -> {
                        alerted = false
                        NotificationManagerCompat.from(appContext).cancel(NOTIFICATION_ID)
                    }
                    percent <= LOW_PERCENT && !alerted && optionsStore.options.value.lowBatteryAlert -> {
                        alerted = true
                        notify(percent)
                    }
                }
            }
        }
    }

    private fun notify(percent: Int) {
        val openApp = PendingIntent.getActivity(
            appContext,
            0,
            Intent(appContext, MainActivity::class.java),
            PendingIntent.FLAG_IMMUTABLE,
        )
        val notification = NotificationCompat.Builder(appContext, CHANNEL_ID)
            .setSmallIcon(R.drawable.ic_tab_watch)
            .setContentTitle("Watch battery low")
            .setContentText("$percent% left. Charge it soon.")
            .setContentIntent(openApp)
            .setAutoCancel(true)
            .build()
        // Without the notification permission this silently does nothing.
        if (NotificationManagerCompat.from(appContext).areNotificationsEnabled()) {
            @Suppress("MissingPermission")
            NotificationManagerCompat.from(appContext).notify(NOTIFICATION_ID, notification)
        }
    }

    private companion object {
        const val CHANNEL_ID = "watch_battery"
        const val NOTIFICATION_ID = 3
        const val LOW_PERCENT = 15
        const val RESET_PERCENT = 30
    }
}
