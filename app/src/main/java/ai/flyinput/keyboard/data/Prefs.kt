package ai.flyinput.keyboard.data

import android.content.Context
import android.content.SharedPreferences
import androidx.core.content.edit

/** User settings, persisted in a single SharedPreferences file. */
class Prefs(context: Context) {

    private val sp: SharedPreferences =
        context.applicationContext.getSharedPreferences(FILE, Context.MODE_PRIVATE)

    var soundEnabled: Boolean
        get() = sp.getBoolean("sound", true)
        set(value) = sp.edit().putBoolean("sound", value).apply()

    var vibrateEnabled: Boolean
        get() = sp.getBoolean("vibrate", true)
        set(value) = sp.edit().putBoolean("vibrate", value).apply()

    var keyPreview: Boolean
        get() = sp.getBoolean("preview", true)
        set(value) = sp.edit().putBoolean("preview", value).apply()

    /** 联想 / next-word prediction. */
    var association: Boolean
        get() = sp.getBoolean("association", true)
        set(value) = sp.edit().putBoolean("association", value).apply()

    /** Personal learning: candidate re-ranking and habit modelling from committed text. */
    var learning: Boolean
        get() = sp.getBoolean("learning", true)
        set(value) = sp.edit().putBoolean("learning", value).apply()

    var autoCapitalize: Boolean
        get() = sp.getBoolean("auto_caps", true)
        set(value) = sp.edit().putBoolean("auto_caps", value).apply()

    var keyboardSize: KeyboardSize
        get() = if (sp.getBoolean(KEY_SENIOR, false)) KeyboardSize.SENIOR else KeyboardSize.STANDARD
        set(value) = sp.edit { putBoolean(KEY_SENIOR, value == KeyboardSize.SENIOR) }

    // Keep any pre-1.0.5 custom height with the original layout. Switching never overwrites it.
    private val KeyboardSize.heightKey get() = if (this == KeyboardSize.SENIOR) KEY_HEIGHT else KEY_STANDARD_HEIGHT

    var keyHeightDp: Int
        get() = keyboardSize.let { sp.getInt(it.heightKey, it.defaultKeyHeightDp) }
        set(value) = sp.edit { putInt(keyboardSize.heightKey, value.coerceIn(42, 78)) }

    var themeMode: ThemeMode
        get() = ThemeMode.fromId(sp.getInt(KEY_THEME, ThemeMode.SYSTEM.id))
        set(value) = sp.edit { putInt(KEY_THEME, value.id) }

    var keyboardTheme: KeyboardTheme
        get() = KeyboardTheme.fromId(sp.getString(KEY_KEYBOARD_THEME, null))
        set(value) = sp.edit { putString(KEY_KEYBOARD_THEME, value.id) }

    /** Keep the on-disk values compatible with the original keyboard layout setting. */
    var nineKey: Boolean
        get() = sp.getString(KEY_LAYOUT, "9") != "26"
        set(value) = sp.edit().putString(KEY_LAYOUT, if (value) "9" else "26").apply()

    /** Until the user switches languages, follow Android's selected IME subtype. */
    var inputMode: String?
        get() = sp.getString(KEY_INPUT_MODE, null)
        set(value) = sp.edit().putString(KEY_INPUT_MODE, value).apply()

    var historyEnabled: Boolean
        get() = sp.getBoolean("history", true)
        set(value) = sp.edit().putBoolean("history", value).apply()

    fun registerListener(listener: SharedPreferences.OnSharedPreferenceChangeListener) {
        sp.registerOnSharedPreferenceChangeListener(listener)
    }

    fun unregisterListener(listener: SharedPreferences.OnSharedPreferenceChangeListener) {
        sp.unregisterOnSharedPreferenceChangeListener(listener)
    }

    companion object {
        private const val FILE = "flyinput_prefs"

        const val KEY_SOUND = "sound"
        const val KEY_VIBRATE = "vibrate"
        const val KEY_PREVIEW = "preview"
        const val KEY_SENIOR = "senior_mode"
        const val KEY_STANDARD_HEIGHT = "standard_key_height"
        const val KEY_HEIGHT = "key_height"
        const val KEY_THEME = "theme_mode"
        const val KEY_KEYBOARD_THEME = "keyboard_theme"
        const val KEY_LAYOUT = "keyboard_layout"
        const val KEY_INPUT_MODE = "input_mode"
    }
}
