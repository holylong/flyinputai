package ai.flyinput.keyboard

import android.app.Application
import androidx.appcompat.app.AppCompatDelegate
import ai.flyinput.keyboard.data.DictRepository
import ai.flyinput.keyboard.data.HistoryStore
import ai.flyinput.keyboard.data.Prefs

class FlyInputApp : Application() {
    // Settings and the IME must share the same word cache, especially after clearing learning.
    val history by lazy { HistoryStore(this) }

    override fun onCreate() {
        super.onCreate()
        AppCompatDelegate.setDefaultNightMode(Prefs(this).themeMode.nightMode)
        // Warm the dictionary so the first keyboard open is instant. Loading is off the main thread.
        DictRepository.loadAsync(this)
    }
}
