package io.github.pegacha.retrowatch.phone

import android.content.Context
import androidx.core.content.edit
import kotlinx.coroutines.flow.MutableStateFlow
import kotlinx.coroutines.flow.StateFlow
import kotlinx.coroutines.flow.asStateFlow

/** What the app does on the phone's side, as opposed to settings stored on the watch. */
data class PhoneOptions(
    /** Keep notifications that Do Not Disturb silences off the watch too. */
    val followDoNotDisturb: Boolean = true,
    /** Show incoming calls on the watch. */
    val forwardCalls: Boolean = true,
    /** Post a phone notification when the watch battery runs low. */
    val lowBatteryAlert: Boolean = true,
)

/** Remembers [PhoneOptions] and publishes changes to them. */
class PhoneOptionsStore(context: Context) {
    private val preferences = context.getSharedPreferences("phone_options", Context.MODE_PRIVATE)

    private val _options = MutableStateFlow(load())
    val options: StateFlow<PhoneOptions> = _options.asStateFlow()

    fun save(options: PhoneOptions) {
        preferences.edit {
            putBoolean(FOLLOW_DND, options.followDoNotDisturb)
            putBoolean(FORWARD_CALLS, options.forwardCalls)
            putBoolean(LOW_BATTERY_ALERT, options.lowBatteryAlert)
        }
        _options.value = options
    }

    private fun load(): PhoneOptions {
        val defaults = PhoneOptions()
        return PhoneOptions(
            followDoNotDisturb = preferences.getBoolean(FOLLOW_DND, defaults.followDoNotDisturb),
            forwardCalls = preferences.getBoolean(FORWARD_CALLS, defaults.forwardCalls),
            lowBatteryAlert = preferences.getBoolean(LOW_BATTERY_ALERT, defaults.lowBatteryAlert),
        )
    }

    private companion object {
        const val FOLLOW_DND = "followDoNotDisturb"
        const val FORWARD_CALLS = "forwardCalls"
        const val LOW_BATTERY_ALERT = "lowBatteryAlert"
    }
}
