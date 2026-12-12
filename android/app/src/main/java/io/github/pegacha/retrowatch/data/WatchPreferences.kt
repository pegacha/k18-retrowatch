package io.github.pegacha.retrowatch.data

import android.content.Context
import androidx.core.content.edit

/** Remembers which watch the user paired with the app. */
class WatchPreferences(context: Context) {

    private val preferences = context.getSharedPreferences("watch", Context.MODE_PRIVATE)

    var savedWatchAddress: String?
        get() = preferences.getString(KEY_ADDRESS, null)
        set(value) = preferences.edit { putString(KEY_ADDRESS, value) }

    private companion object {
        const val KEY_ADDRESS = "address"
    }
}
