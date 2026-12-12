package io.github.pegacha.retrowatch.data

import android.Manifest
import android.content.ComponentName
import android.content.Context
import android.content.pm.PackageManager
import android.os.Build
import android.provider.Settings
import androidx.core.content.ContextCompat
import io.github.pegacha.retrowatch.notifications.NotificationForwarder

/** Runtime permissions the app needs, which differ between Android versions. */
object Permissions {

    val bluetooth: Array<String> =
        if (Build.VERSION.SDK_INT >= Build.VERSION_CODES.S) {
            arrayOf(Manifest.permission.BLUETOOTH_SCAN, Manifest.permission.BLUETOOTH_CONNECT)
        } else {
            arrayOf(Manifest.permission.ACCESS_FINE_LOCATION)
        }

    /** Needed on Android 13+ to show the foreground-service notification. */
    val postNotifications: Array<String> =
        if (Build.VERSION.SDK_INT >= Build.VERSION_CODES.TIRAMISU) {
            arrayOf(Manifest.permission.POST_NOTIFICATIONS)
        } else {
            emptyArray()
        }

    val all: Array<String> = bluetooth + postNotifications

    /** Optional: only the weather needs it, so the weather card asks for it on its own. */
    val location: Array<String> = arrayOf(Manifest.permission.ACCESS_COARSE_LOCATION)

    fun hasBluetooth(context: Context): Boolean = bluetooth.all { isGranted(context, it) }

    fun hasAll(context: Context): Boolean = all.all { isGranted(context, it) }

    fun hasLocation(context: Context): Boolean = location.all { isGranted(context, it) }

    /** "Install unknown apps" for this app, needed to install its own updates. A system setting. */
    fun canInstallUpdates(context: Context): Boolean = context.packageManager.canRequestPackageInstalls()

    /** Notification access is granted in system settings, not through a runtime prompt. */
    fun hasNotificationAccess(context: Context): Boolean {
        val enabledListeners = Settings.Secure.getString(context.contentResolver, "enabled_notification_listeners")
        val ourListener = ComponentName(context, NotificationForwarder::class.java).flattenToString()
        return enabledListeners?.split(":")?.contains(ourListener) == true
    }

    private fun isGranted(context: Context, permission: String): Boolean =
        ContextCompat.checkSelfPermission(context, permission) == PackageManager.PERMISSION_GRANTED
}
