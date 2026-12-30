package ai.flyinput.keyboard.ui

import android.content.Context
import android.util.AttributeSet
import android.view.Gravity
import android.view.ViewGroup.LayoutParams.MATCH_PARENT
import android.view.ViewGroup.LayoutParams.WRAP_CONTENT
import android.widget.LinearLayout
import android.widget.TextView
import androidx.core.view.isNotEmpty
import ai.flyinput.keyboard.data.KeyboardTheme
import ai.flyinput.keyboard.ime.KeyboardPalette
import kotlin.math.roundToInt

/** Same six keycap samples in Settings and the IME's in-place picker. */
class ThemeGrid @JvmOverloads constructor(context: Context, attrs: AttributeSet? = null) :
    LinearLayout(context, attrs) {

    private fun dp(n: Int) = (n * resources.displayMetrics.density).roundToInt()

    init {
        orientation = VERTICAL
    }

    fun bind(selected: KeyboardTheme, dark: Boolean, choose: (KeyboardTheme) -> Unit) {
        removeAllViews()
        KeyboardTheme.entries.chunked(3).forEachIndexed { index, themes ->
            val row = LinearLayout(context)
            addView(row, LayoutParams(MATCH_PARENT, WRAP_CONTENT).apply {
                if (index > 0) topMargin = dp(10)
            })
            themes.forEachIndexed { column, theme ->
                val palette = KeyboardPalette.of(theme, dark)
                val tile = tile(theme, palette, selected == theme)
                tile.setOnClickListener { choose(theme) }
                row.addView(tile, LayoutParams(0, MATCH_PARENT, 1f).apply {
                    if (column > 0) marginStart = dp(8)
                })
            }
        }
    }

    private fun tile(theme: KeyboardTheme, p: KeyboardPalette, selected: Boolean) =
        LinearLayout(context).apply {
            orientation = VERTICAL
            gravity = Gravity.CENTER
            isFocusable = true
            isSelected = selected
            contentDescription = context.getString(theme.title)
            background = p.rounded(p.background, dp(14).toFloat()).apply {
                if (selected) setStroke(dp(2), p.accent)
            }
            setPadding(dp(8), dp(12), dp(8), dp(9))
            val samples = LinearLayout(context).apply {
                importantForAccessibility = IMPORTANT_FOR_ACCESSIBILITY_NO_HIDE_DESCENDANTS
            }
            fun key(label: String, surface: Int, ink: Int) {
                val key = TextView(context).apply {
                    text = label
                    textSize = 13f
                    setTextColor(ink)
                    gravity = Gravity.CENTER
                    background = p.rounded(surface, dp(5).toFloat())
                }
                samples.addView(key, LayoutParams(0, dp(30), 1f).apply {
                    if (samples.isNotEmpty()) marginStart = dp(3)
                })
            }
            key("A", p.keyBg, p.keyText)
            key("中", p.accent, p.onAccent)
            key("⌫", p.functionBg, p.functionText)
            addView(samples, MATCH_PARENT, WRAP_CONTENT)
            addView(TextView(context).apply {
                text = if (selected) "✓ ${context.getString(theme.title)}" else context.getString(theme.title)
                setTextColor(p.keyText)
                textSize = 13f
                gravity = Gravity.CENTER
                importantForAccessibility = IMPORTANT_FOR_ACCESSIBILITY_NO
            }, LayoutParams(MATCH_PARENT, WRAP_CONTENT).apply { topMargin = dp(7) })
        }
}
