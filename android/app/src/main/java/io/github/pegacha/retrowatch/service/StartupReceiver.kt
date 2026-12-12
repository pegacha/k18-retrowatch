package io.github.pegacha.retrowatch.service

import android.content.BroadcastReceiver
import android.content.Context
import android.content.Intent
import io.github.pegacha.retrowatch.RetroWatchApplication
import io.github.pegacha.retrowatch.data.Permissions

/**
 * Brings the watch connection back after the phone restarts or the app updates itself
 * (an update stops the running app, service included).
 */
class StartupReceiver : BroadcastReceiver() {

    override fun onReceive(context: Context, intent: Intent) {
        val action = intent.action
        if (action != Intent.ACTION_BOOT_COMPLETED && action != Intent.ACTION_MY_PACKAGE_REPLACED) return

        val application = context.applicationContext as RetroWatchApplication
        if (application.preferences.savedWatchAddress != null && Permissions.hasAll(context)) {
            WatchService.start(context)
        }
    }
}
