package ai.flyinput.keyboard.ui

import android.content.Context
import android.content.Intent
import android.database.ContentObserver
import android.os.Bundle
import android.os.Handler
import android.os.Looper
import android.provider.Settings
import android.view.View
import android.view.inputmethod.InputMethodManager
import android.widget.EditText
import android.widget.TextView
import androidx.appcompat.app.AppCompatActivity
import androidx.core.content.ContextCompat
import ai.flyinput.keyboard.BuildConfig
import ai.flyinput.keyboard.FlyInputApp
import ai.flyinput.keyboard.R
import ai.flyinput.keyboard.data.DictRepository

/** Setup / status screen: enable the IME, pick it, and try typing right here. */
class MainActivity : AppCompatActivity() {

    private lateinit var statusText: TextView
    private lateinit var statusDetail: TextView
    private lateinit var dictStatus: TextView
    private lateinit var testInput: EditText

    private val dictListener: () -> Unit = { runOnUiThread { updateDictStatus() } }
    // The system IME picker is an overlay. Selecting a keyboard need not resume this activity.
    private val imeObserver = object : ContentObserver(Handler(Looper.getMainLooper())) {
        override fun onChange(selfChange: Boolean) = refreshStatus()
    }

    override fun onCreate(savedInstanceState: Bundle?) {
        super.onCreate(savedInstanceState)
        setContentView(R.layout.activity_main)

        statusText = findViewById(R.id.statusText)
        statusDetail = findViewById(R.id.statusDetail)
        dictStatus = findViewById(R.id.dictStatus)
        testInput = findViewById(R.id.testInput)

        findViewById<View>(R.id.enableButton).setOnClickListener { openImeSettings() }
        findViewById<View>(R.id.selectButton).setOnClickListener { showImePicker() }
        findViewById<View>(R.id.themeButton).setOnClickListener {
            startActivity(Intent(this, ThemeActivity::class.java))
        }
        findViewById<View>(R.id.historyCard).setOnClickListener {
            startActivity(Intent(this, HistoryActivity::class.java))
        }
        findViewById<View>(R.id.settingsCard).setOnClickListener {
            startActivity(Intent(this, SettingsActivity::class.java))
        }
        findViewById<View>(R.id.aboutCard).setOnClickListener {
            startActivity(Intent(this, AboutActivity::class.java))
        }

        findViewById<TextView>(R.id.versionText).text =
            getString(R.string.about_version, BuildConfig.VERSION_NAME, BuildConfig.VERSION_CODE)

        // Warm the dictionary (no-op when the app already loaded it) and refresh this screen.
        DictRepository.loadAsync(this)
        DictRepository.addListener(dictListener)

        testInput.setOnClickListener { focusForTyping() }
    }

    override fun onResume() {
        super.onResume()
        // Observe changes only; enabled keyboards are read via InputMethodManager.
        for (setting in listOf(Settings.Secure.DEFAULT_INPUT_METHOD, Settings.Secure.ENABLED_INPUT_METHODS)) {
            contentResolver.registerContentObserver(Settings.Secure.getUriFor(setting), false, imeObserver)
        }
        refreshStatus()
        updateDictStatus()
    }

    override fun onPause() {
        contentResolver.unregisterContentObserver(imeObserver)
        super.onPause()
    }

    override fun onDestroy() {
        DictRepository.removeListener(dictListener)
        super.onDestroy()
    }

    private fun refreshStatus() {
        val imm = getSystemService(Context.INPUT_METHOD_SERVICE) as InputMethodManager
        val enabled = imm.enabledInputMethodList.any { it.packageName == packageName }
        val current = Settings.Secure.getString(contentResolver, Settings.Secure.DEFAULT_INPUT_METHOD)
        val selected = current != null && current.startsWith("$packageName/")
        updateUsageHint(selected)

        when {
            selected -> {
                statusText.setText(R.string.main_status_enabled)
                statusText.setTextColor(ContextCompat.getColor(this, R.color.success))
                statusDetail.setText(R.string.main_status_selected)
            }
            enabled -> {
                statusText.setText(R.string.main_status_enabled)
                statusText.setTextColor(ContextCompat.getColor(this, R.color.success))
                statusDetail.setText(R.string.main_status_not_selected)
            }
            else -> {
                statusText.setText(R.string.main_status_disabled)
                statusText.setTextColor(ContextCompat.getColor(this, R.color.warn))
                statusDetail.setText(R.string.main_status_not_selected)
            }
        }
    }

    private fun updateUsageHint(selected: Boolean) {
        val (count, _) = (application as FlyInputApp).history.stats()
        val hint = getString(if (selected) R.string.main_guide_active else R.string.main_guide)
        findViewById<TextView>(R.id.guideText).text = if (count > 0) {
            getString(R.string.history_stats, count) + " · " + hint
        } else {
            hint
        }
    }

    private fun updateDictStatus() {
        dictStatus.text = when {
            DictRepository.isReady -> getString(
                R.string.main_dict_ready,
                DictRepository.lexicon?.size ?: 0,
                DictRepository.loadMillis,
            )
            DictRepository.loadError != null -> getString(
                R.string.main_dict_error,
                DictRepository.loadError,
            )
            else -> getString(R.string.main_dict_loading)
        }
    }

    private fun openImeSettings() {
        try {
            startActivity(Intent(Settings.ACTION_INPUT_METHOD_SETTINGS))
        } catch (_: Exception) {
            showImePicker()
        }
    }

    private fun showImePicker() {
        val imm = getSystemService(Context.INPUT_METHOD_SERVICE) as InputMethodManager
        imm.showInputMethodPicker()
    }

    private fun focusForTyping() {
        testInput.requestFocus()
        val imm = getSystemService(Context.INPUT_METHOD_SERVICE) as InputMethodManager
        imm.showSoftInput(testInput, InputMethodManager.SHOW_IMPLICIT)
    }
}
