package ai.flyinput.keyboard.ui

import android.os.Bundle
import android.view.Gravity
import android.view.View
import android.widget.LinearLayout
import android.widget.TextView
import androidx.appcompat.app.AppCompatActivity
import androidx.appcompat.app.AppCompatDelegate
import ai.flyinput.keyboard.R
import ai.flyinput.keyboard.data.KeyboardTheme
import ai.flyinput.keyboard.data.Prefs
import ai.flyinput.keyboard.data.ThemeMode
import ai.flyinput.keyboard.ime.CandidateView
import ai.flyinput.keyboard.ime.KeyboardPalette
import ai.flyinput.keyboard.ime.KeyboardView
import ai.flyinput.keyboard.ime.Layouts

/** The sample has no editor connection or history. Only colour and day/night choices are saved. */
class ThemeActivity : AppCompatActivity() {
    private enum class Preview(val title: Int) {
        NINE(R.string.theme_preview_9), FULL(R.string.theme_preview_26), ENGLISH(R.string.theme_preview_en)
    }

    private lateinit var prefs: Prefs
    private lateinit var preview: Preview
    private val density get() = resources.displayMetrics.density

    override fun onCreate(savedInstanceState: Bundle?) {
        super.onCreate(savedInstanceState)
        setContentView(R.layout.activity_theme)
        prefs = Prefs(this)
        preview = Preview.entries.firstOrNull { it.name == savedInstanceState?.getString("preview") }
            ?: when {
                prefs.inputMode == "en" -> Preview.ENGLISH
                prefs.nineKey -> Preview.NINE
                else -> Preview.FULL
            }
        findViewById<View>(R.id.backButton).setOnClickListener { finish() }
        findViewById<View>(R.id.resetTheme).setOnClickListener {
            prefs.keyboardTheme = KeyboardTheme.CLASSIC
            setMode(ThemeMode.SYSTEM)
        }
    }

    override fun onResume() {
        super.onResume()
        // A different colour may have been selected directly in the IME while this screen was away.
        render()
    }

    override fun onSaveInstanceState(outState: Bundle) {
        outState.putString("preview", preview.name)
        super.onSaveInstanceState(outState)
    }

    private fun setMode(mode: ThemeMode) {
        prefs.themeMode = mode
        AppCompatDelegate.setDefaultNightMode(mode.nightMode)
        // Switching from System to an equivalent explicit mode need not recreate this activity.
        render()
    }

    private fun render() {
        val palette = KeyboardPalette.of(this, prefs)
        findViewById<TextView>(R.id.resetTheme).setTextColor(palette.accent)
        segments(R.id.themeModes, palette, ThemeMode.entries, prefs.themeMode, { it.title }, ::setMode)
        findViewById<ThemeGrid>(R.id.themeGrid).bind(prefs.keyboardTheme, palette.isDark) { color ->
            prefs.keyboardTheme = color
            render()
        }
        renderPreview(palette)
    }

    private fun renderPreview(palette: KeyboardPalette) {
        segments(R.id.previewLayouts, palette, Preview.entries, preview, { it.title }) {
            preview = it
            renderPreview(palette)
        }
        val chinese = preview != Preview.ENGLISH
        val nine = preview == Preview.NINE
        val language = getString(if (chinese) R.string.key_lang_zh else R.string.key_lang_en)
        val enter = getString(R.string.key_enter_newline)
        findViewById<View>(R.id.keyboardPreview).apply {
            background = palette.rounded(palette.background, 14f * density)
            clipToOutline = true
        }
        findViewById<CandidateView>(R.id.previewCandidates).apply {
            keyboardSize = prefs.keyboardSize
            setPalette(palette)
            setTools(nine.takeIf { chinese }, allowEmoji = true)
        }
        findViewById<KeyboardView>(R.id.previewKeys).apply {
            setSizing(prefs.keyboardSize, prefs.keyHeightDp)
            setPreviewEnabled(prefs.keyPreview)
            setPalette(palette, chinese)
            setRows(if (nine) Layouts.t9(language, enter)
                else Layouts.letters(false, false, language, enter, chinese))
        }
    }

    private fun <T> segments(
        id: Int, palette: KeyboardPalette, values: List<T>, selected: T,
        title: (T) -> Int, choose: (T) -> Unit,
    ) {
        val group = findViewById<LinearLayout>(id)
        group.removeAllViews()
        group.background = palette.rounded(palette.background, 14f * density)
        for (value in values) {
            val tab = TextView(this).apply {
                setText(title(value))
                textSize = 14f
                gravity = Gravity.CENTER
                minHeight = (48 * density).toInt()
                isFocusable = true
                isSelected = value == selected
                setTextColor(if (isSelected) palette.onAccent else palette.functionText)
                if (isSelected) background = palette.rounded(palette.accent, 10f * density)
                setOnClickListener { if (!isSelected) choose(value) }
            }
            group.addView(tab, LinearLayout.LayoutParams(0, LinearLayout.LayoutParams.MATCH_PARENT, 1f))
        }
    }
}
