package ai.flyinput.keyboard.data

import androidx.annotation.StringRes
import androidx.appcompat.app.AppCompatDelegate
import ai.flyinput.keyboard.R

/** Keep the original integer values of theme_mode, independent of the keyboard colour. */
enum class ThemeMode(val id: Int, @get:StringRes val title: Int, val nightMode: Int) {
    SYSTEM(0, R.string.settings_theme_system, AppCompatDelegate.MODE_NIGHT_FOLLOW_SYSTEM),
    LIGHT(1, R.string.settings_theme_light, AppCompatDelegate.MODE_NIGHT_NO),
    DARK(2, R.string.settings_theme_dark, AppCompatDelegate.MODE_NIGHT_YES);

    fun isDark(systemDark: Boolean) = this == DARK || (this == SYSTEM && systemDark)

    companion object {
        fun fromId(id: Int) = entries.firstOrNull { it.id == id } ?: SYSTEM
    }
}

/** Persist stable names so reordering the gallery cannot change a saved theme. */
enum class KeyboardTheme(val id: String, @get:StringRes val title: Int) {
    CLASSIC("classic", R.string.theme_classic),
    MINT("mint", R.string.theme_mint),
    SAKURA("sakura", R.string.theme_sakura),
    AMBER("amber", R.string.theme_amber),
    LILAC("lilac", R.string.theme_lilac),
    GRAPHITE("graphite", R.string.theme_graphite);

    companion object {
        fun fromId(id: String?) = entries.firstOrNull { it.id == id } ?: CLASSIC
    }
}
