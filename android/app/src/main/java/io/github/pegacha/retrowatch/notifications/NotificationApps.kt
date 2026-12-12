package io.github.pegacha.retrowatch.notifications

import android.content.Context
import android.content.pm.PackageManager
import androidx.core.content.edit
import kotlinx.coroutines.flow.MutableStateFlow
import kotlinx.coroutines.flow.StateFlow
import kotlinx.coroutines.flow.asStateFlow

/** An app that has posted notifications, and whether they go to the watch. */
data class NotificationApp(val packageName: String, val label: String, val forwarded: Boolean)

/**
 * Remembers which apps have posted notifications and which of them the user muted.
 * New apps are forwarded until muted.
 */
class NotificationApps(context: Context) {

    private val packageManager = context.packageManager
    private val preferences = context.getSharedPreferences("notification_apps", Context.MODE_PRIVATE)

    private val _apps = MutableStateFlow(loadApps())

    /** Seen apps, sorted by name. */
    val apps: StateFlow<List<NotificationApp>> = _apps.asStateFlow()

    fun isForwarded(packageName: String): Boolean = packageName !in mutedPackages()

    /** Called for every notification, so the list fills itself. */
    fun recordSeen(packageName: String) {
        val seen = seenPackages()
        if (packageName in seen) return
        preferences.edit { putStringSet(KEY_SEEN, seen + packageName) }
        _apps.value = loadApps()
    }

    fun setForwarded(packageName: String, forwarded: Boolean) {
        val muted = if (forwarded) mutedPackages() - packageName else mutedPackages() + packageName
        preferences.edit { putStringSet(KEY_MUTED, muted) }
        _apps.value = loadApps()
    }

    private fun loadApps(): List<NotificationApp> {
        val muted = mutedPackages()
        return seenPackages()
            .map { NotificationApp(it, labelFor(it), forwarded = it !in muted) }
            .sortedBy { it.label.lowercase() }
    }

    private fun labelFor(packageName: String): String = try {
        packageManager.getApplicationLabel(packageManager.getApplicationInfo(packageName, 0)).toString()
    } catch (_: PackageManager.NameNotFoundException) {
        packageName // uninstalled, or hidden from this app
    }

    // Copies, because SharedPreferences must not see its own sets modified.
    private fun seenPackages(): Set<String> = preferences.getStringSet(KEY_SEEN, emptySet()).orEmpty().toSet()

    private fun mutedPackages(): Set<String> = preferences.getStringSet(KEY_MUTED, emptySet()).orEmpty().toSet()

    private companion object {
        const val KEY_SEEN = "seen"
        const val KEY_MUTED = "muted"
    }
}
