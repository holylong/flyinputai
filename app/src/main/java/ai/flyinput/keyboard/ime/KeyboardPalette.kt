package ai.flyinput.keyboard.ime

import android.content.Context
import android.content.res.Configuration
import android.graphics.drawable.GradientDrawable
import ai.flyinput.keyboard.data.KeyboardTheme
import ai.flyinput.keyboard.data.Prefs

/** Shared by the IME, its menu and the preview. Swatches are RGB; drawing uses opaque ARGB. */
class KeyboardPalette private constructor(
    val isDark: Boolean,
    background: Int,
    keys: Int,
    functions: Int,
    pressed: Int,
    text: Int,
    secondary: Int,
    accent: Int,
    english: Int,
    space: Int = keys,
    divider: Int = functions,
    hint: Int = secondary,
    preview: Int = accent,
    previewText: Int = if (isDark) background else 0xFFFFFF,
) {
    val background = opaque(background)
    val keyBg = opaque(keys)
    val functionBg = opaque(functions)
    val spaceBg = opaque(space)
    val keyText = opaque(text)
    val functionText = opaque(secondary)
    val pressedBg = opaque(pressed)
    val accent = opaque(accent)
    private val englishAccent = opaque(english)
    val divider = opaque(divider)
    val previewBg = opaque(preview)
    val previewText = opaque(previewText)
    val hintText = opaque(hint)
    val onAccent = if (isDark) this.background else opaque(0xFFFFFF)

    fun languageColor(chinese: Boolean) = if (chinese) accent else englishAccent

    fun rounded(color: Int, radiusPx: Float) = GradientDrawable().apply {
        setColor(color)
        cornerRadius = radiusPx
    }

    companion object {
        private fun opaque(rgb: Int) = rgb or 0xFF000000.toInt()

        // Preserve the original keyboard for existing installations, including the press bubble.
        private val classic = KeyboardPalette(
            isDark = false, background = 0xEDEFF2, keys = 0xFFFFFF, functions = 0xD5D8DD,
            pressed = 0xCBD0D6, text = 0x16181D, secondary = 0x2A2D33, accent = 0x2F7CF6,
            english = 0x007766, divider = 0xDDE0E5, hint = 0x59616D,
            preview = 0xFFFFFF, previewText = 0x16181D,
        ) to KeyboardPalette(
            isDark = true, background = 0x191A1E, keys = 0x33353B, functions = 0x25272C,
            pressed = 0x4A4E56, text = 0xF1F3F6, secondary = 0xC7CBD1, accent = 0x5AA0FF,
            english = 0x60D5BE, space = 0x2B2D33, divider = 0x2A2C31, hint = 0xB9BFC8,
            preview = 0x3D4048, previewText = 0xFFFFFF,
        )
        private val mint = KeyboardPalette(
            isDark = false, background = 0xD9EEE6, keys = 0xF7FFFB, functions = 0xB2DCCC,
            pressed = 0x94CBB6, text = 0x103B30, secondary = 0x204B40, accent = 0x006A50,
            english = 0x185D94,
        ) to KeyboardPalette(
            isDark = true, background = 0x0D231F, keys = 0x25473F, functions = 0x183730,
            pressed = 0x3B6258, text = 0xE2FFF4, secondary = 0xBDEADA, accent = 0x60E3B6,
            english = 0x8CCBFF,
        )
        private val sakura = KeyboardPalette(
            isDark = false, background = 0xF8E1EA, keys = 0xFFFAFC, functions = 0xEFBED1,
            pressed = 0xE6A0BB, text = 0x451B2D, secondary = 0x5C263E, accent = 0xA62959,
            english = 0x73429F,
        ) to KeyboardPalette(
            isDark = true, background = 0x2C1621, keys = 0x543041, functions = 0x412332,
            pressed = 0x70445B, text = 0xFFF2F7, secondary = 0xF9D2E2, accent = 0xFF9FC6,
            english = 0xC7ADFF,
        )
        private val amber = KeyboardPalette(
            isDark = false, background = 0xFAE9D3, keys = 0xFFFDF6, functions = 0xF4D2A9,
            pressed = 0xE8B47F, text = 0x402716, secondary = 0x58331C, accent = 0x99420A,
            english = 0x8F325F,
        ) to KeyboardPalette(
            isDark = true, background = 0x271C13, keys = 0x4E3928, functions = 0x3D2A1D,
            pressed = 0x69503A, text = 0xFFF6E8, secondary = 0xF2DABE, accent = 0xFFB966,
            english = 0xF79BB6,
        )
        private val lilac = KeyboardPalette(
            isDark = false, background = 0xEAE4FA, keys = 0xFCFAFF, functions = 0xD5C9F4,
            pressed = 0xC0AFE9, text = 0x2A1E46, secondary = 0x3D2B60, accent = 0x6439AE,
            english = 0x185E92,
        ) to KeyboardPalette(
            isDark = true, background = 0x201930, keys = 0x403456, functions = 0x302742,
            pressed = 0x5A4879, text = 0xF7F3FF, secondary = 0xE1D4FC, accent = 0xC3A4FF,
            english = 0x8AD9FB,
        )
        private val graphite = KeyboardPalette(
            isDark = false, background = 0xDDE1E5, keys = 0xFAFBFC, functions = 0xBEC5CC,
            pressed = 0xA9B1BB, text = 0x121619, secondary = 0x232930, accent = 0x38414C,
            english = 0x235A78,
        ) to KeyboardPalette(
            isDark = true, background = 0x000000, keys = 0x222326, functions = 0x141517,
            pressed = 0x45494D, text = 0xFAFAFA, secondary = 0xD0D3D6, accent = 0xE0E4EA,
            english = 0x93CCEE,
        )

        fun of(theme: KeyboardTheme, dark: Boolean): KeyboardPalette {
            val pair = when (theme) {
                KeyboardTheme.CLASSIC -> classic
                KeyboardTheme.MINT -> mint
                KeyboardTheme.SAKURA -> sakura
                KeyboardTheme.AMBER -> amber
                KeyboardTheme.LILAC -> lilac
                KeyboardTheme.GRAPHITE -> graphite
            }
            return if (dark) pair.second else pair.first
        }

        fun of(context: Context, prefs: Prefs): KeyboardPalette {
            val systemDark = context.resources.configuration.uiMode and
                Configuration.UI_MODE_NIGHT_MASK == Configuration.UI_MODE_NIGHT_YES
            return of(prefs.keyboardTheme, prefs.themeMode.isDark(systemDark))
        }
    }
}
