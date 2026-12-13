package io.github.pegacha.retrowatch.appearance

import android.content.Context
import android.content.SharedPreferences
import androidx.core.content.edit
import kotlinx.coroutines.flow.MutableStateFlow
import kotlinx.coroutines.flow.StateFlow
import kotlinx.coroutines.flow.asStateFlow

/** Remembers [Appearance] and publishes changes to it. */
class AppearanceStore(context: Context) {
    private val preferences = context.getSharedPreferences("appearance", Context.MODE_PRIVATE)

    private val _appearance = MutableStateFlow(load())
    val appearance: StateFlow<Appearance> = _appearance.asStateFlow()

    fun save(appearance: Appearance) {
        preferences.edit {
            putString(THEME_MODE, appearance.themeMode.name)
            putString(COLOR_STYLE, appearance.colorStyle.name)
            val accent = appearance.accent
            if (accent != null) putInt(ACCENT, accent) else remove(ACCENT)
            putBoolean(PURE_BLACK, appearance.pureBlack)
            putBoolean(OUTLINES, appearance.outlines)
            putString(BACKGROUND, appearance.background.name)
            putBoolean(PARALLAX, appearance.parallax)
        }
        _appearance.value = appearance
    }

    private fun load(): Appearance {
        val defaults = Appearance()
        return Appearance(
            themeMode = preferences.enum(THEME_MODE, defaults.themeMode),
            colorStyle = preferences.enum(COLOR_STYLE, defaults.colorStyle),
            accent = if (preferences.contains(ACCENT)) preferences.getInt(ACCENT, 0) else null,
            pureBlack = preferences.getBoolean(PURE_BLACK, defaults.pureBlack),
            outlines = preferences.getBoolean(OUTLINES, defaults.outlines),
            background = preferences.enum(BACKGROUND, defaults.background),
            parallax = preferences.getBoolean(PARALLAX, defaults.parallax),
        )
    }

    private inline fun <reified T : Enum<T>> SharedPreferences.enum(key: String, default: T): T =
        enumValues<T>().firstOrNull { it.name == getString(key, null) } ?: default

    private companion object {
        const val THEME_MODE = "themeMode"
        const val COLOR_STYLE = "colorStyle"
        const val ACCENT = "accent"
        const val PURE_BLACK = "pureBlack"
        const val OUTLINES = "outlines"
        const val BACKGROUND = "background"
        const val PARALLAX = "parallax"
    }
}
