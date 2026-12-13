package io.github.pegacha.retrowatch.update

import android.app.NotificationChannel
import android.app.NotificationManager
import android.app.PendingIntent
import android.content.BroadcastReceiver
import android.content.Context
import android.content.Intent
import android.content.pm.PackageInstaller
import android.util.Log
import androidx.core.app.NotificationCompat
import androidx.core.content.IntentCompat
import io.github.pegacha.retrowatch.R
import io.github.pegacha.retrowatch.RetroWatchApplication

/**
 * Hears back from the package installer. When Android insists on a confirmation, this posts
 * a notification to tap: the app may be in the background, where it can't open a screen.
 */
class InstallResultReceiver : BroadcastReceiver() {

    override fun onReceive(context: Context, intent: Intent) {
        val status = intent.getIntExtra(PackageInstaller.EXTRA_STATUS, PackageInstaller.STATUS_FAILURE)
        val message = intent.getStringExtra(PackageInstaller.EXTRA_STATUS_MESSAGE)
        val updater = (context.applicationContext as RetroWatchApplication).appUpdater

        when (status) {
            PackageInstaller.STATUS_PENDING_USER_ACTION -> {
                val confirm = IntentCompat.getParcelableExtra(intent, Intent.EXTRA_INTENT, Intent::class.java) ?: return
                showConfirmNotification(context, confirm)
                updater.onInstallNeedsConfirmation()
            }
            PackageInstaller.STATUS_SUCCESS -> Log.i(TAG, "Update installed") // the process is replaced right after
            else -> {
                Log.w(TAG, "Update failed: status $status, $message")
                updater.onInstallFailed(message ?: "status $status")
            }
        }
    }

    private fun showConfirmNotification(context: Context, confirm: Intent) {
        val manager = context.getSystemService(NotificationManager::class.java)
        manager.createNotificationChannel(
            NotificationChannel(CHANNEL_ID, "App updates", NotificationManager.IMPORTANCE_HIGH),
        )
        val tapAction = PendingIntent.getActivity(
            context,
            0,
            confirm.addFlags(Intent.FLAG_ACTIVITY_NEW_TASK),
            PendingIntent.FLAG_UPDATE_CURRENT or PendingIntent.FLAG_IMMUTABLE,
        )
        val notification = NotificationCompat.Builder(context, CHANNEL_ID)
            .setSmallIcon(R.drawable.ic_update)
            .setContentTitle("RetroWatch update ready")
            .setContentText("Tap to install it.")
            .setContentIntent(tapAction)
            .setAutoCancel(true)
            .build()
        manager.notify(NOTIFICATION_ID, notification)
    }

    private companion object {
        const val TAG = "InstallResult"
        const val CHANNEL_ID = "app_updates"
        const val NOTIFICATION_ID = 2
    }
}
