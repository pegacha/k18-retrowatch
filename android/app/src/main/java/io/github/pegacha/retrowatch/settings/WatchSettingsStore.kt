package io.github.pegacha.retrowatch.settings

import android.content.Context
import androidx.core.content.edit
import io.github.pegacha.retrowatch.protocol.Alarm
import io.github.pegacha.retrowatch.protocol.SedentaryReminder
import io.github.pegacha.retrowatch.protocol.TimeWindow
import io.github.pegacha.retrowatch.protocol.UserProfile
import io.github.pegacha.retrowatch.protocol.WatchLanguage
import java.time.DayOfWeek
import java.time.LocalTime
import org.json.JSONArray
import org.json.JSONObject

/** Saves the watch settings as one JSON document in shared preferences. */
class WatchSettingsStore(context: Context) {

    private val preferences = context.getSharedPreferences("watch_settings", Context.MODE_PRIVATE)

    /** The saved settings, or null if the user never saved any. */
    fun load(): WatchSettings? {
        val json = preferences.getString(KEY_SETTINGS, null) ?: return null
        return runCatching { fromJson(JSONObject(json)) }.getOrNull()
    }

    fun save(settings: WatchSettings) = preferences.edit { putString(KEY_SETTINGS, toJson(settings).toString()) }

    private fun toJson(settings: WatchSettings) = JSONObject().apply {
        put("twelveHourClock", settings.twelveHourClock)
        put("language", settings.language.name)
        put("raiseToWake", settings.raiseToWake.toJson())
        put("doNotDisturb", settings.doNotDisturb.toJson())
        put("sleepTracking", settings.sleepTracking.toJson())
        put("sedentaryReminder", JSONObject().apply {
            put("enabled", settings.sedentaryReminder.enabled)
            put("window", settings.sedentaryReminder.window.toJson())
            put("days", settings.sedentaryReminder.days.toJson())
        })
        put("disconnectAlert", settings.disconnectAlert)
        put("profile", JSONObject().apply {
            put("age", settings.profile.age)
            put("isMale", settings.profile.isMale)
            put("heightCm", settings.profile.heightCm)
            put("weightKg", settings.profile.weightKg)
            put("stepGoal", settings.profile.stepGoal)
        })
        put("followSleepAsAndroid", settings.followSleepAsAndroid)
        put("alarms", JSONArray(settings.alarms.map { alarm ->
            JSONObject().apply {
                put("enabled", alarm.enabled)
                put("time", alarm.time.toString())
                put("days", alarm.days.toJson())
                put("label", alarm.label)
            }
        }))
    }

    private fun fromJson(json: JSONObject): WatchSettings {
        val sedentary = json.getJSONObject("sedentaryReminder")
        val profile = json.getJSONObject("profile")
        val alarms = json.getJSONArray("alarms")
        return WatchSettings(
            twelveHourClock = json.getBoolean("twelveHourClock"),
            language = WatchLanguage.valueOf(json.getString("language")),
            raiseToWake = json.getJSONObject("raiseToWake").toScheduledSwitch(),
            doNotDisturb = json.getJSONObject("doNotDisturb").toScheduledSwitch(),
            sleepTracking = json.getJSONObject("sleepTracking").toScheduledSwitch(),
            sedentaryReminder = SedentaryReminder(
                enabled = sedentary.getBoolean("enabled"),
                window = sedentary.getJSONObject("window").toTimeWindow(),
                days = sedentary.getJSONArray("days").toDays(),
            ),
            disconnectAlert = json.getBoolean("disconnectAlert"),
            followSleepAsAndroid = json.optBoolean("followSleepAsAndroid", true),
            profile = UserProfile(
                age = profile.getInt("age"),
                isMale = profile.getBoolean("isMale"),
                heightCm = profile.getInt("heightCm"),
                weightKg = profile.getInt("weightKg"),
                stepGoal = profile.getInt("stepGoal"),
            ),
            alarms = (0 until alarms.length()).map { slot ->
                val alarm = alarms.getJSONObject(slot)
                Alarm(
                    slot = slot,
                    enabled = alarm.getBoolean("enabled"),
                    time = LocalTime.parse(alarm.getString("time")),
                    days = alarm.getJSONArray("days").toDays(),
                    label = alarm.getString("label"),
                )
            },
        )
    }

    private fun ScheduledSwitch.toJson() = JSONObject().apply {
        put("enabled", enabled)
        put("window", window.toJson())
    }

    private fun TimeWindow.toJson() = JSONObject().apply {
        put("start", start.toString())
        put("end", end.toString())
    }

    private fun Set<DayOfWeek>.toJson() = JSONArray(map { it.name })

    private fun JSONObject.toScheduledSwitch() =
        ScheduledSwitch(getBoolean("enabled"), getJSONObject("window").toTimeWindow())

    private fun JSONObject.toTimeWindow() =
        TimeWindow(LocalTime.parse(getString("start")), LocalTime.parse(getString("end")))

    private fun JSONArray.toDays(): Set<DayOfWeek> = (0 until length()).map { DayOfWeek.valueOf(getString(it)) }.toSet()

    private companion object {
        const val KEY_SETTINGS = "settings"
    }
}
