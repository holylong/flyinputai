package ai.flyinput.keyboard.ime

import ai.flyinput.keyboard.data.KeyboardTheme
import ai.flyinput.keyboard.data.ThemeMode
import kotlin.math.pow
import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertNotEquals
import org.junit.Assert.assertTrue
import org.junit.Test

class ThemeTest {
    @Test
    fun `old installations retain their night preference and classic keyboard`() {
        assertEquals(ThemeMode.SYSTEM, ThemeMode.fromId(0))
        assertEquals(ThemeMode.LIGHT, ThemeMode.fromId(1))
        assertEquals(ThemeMode.DARK, ThemeMode.fromId(2))
        assertEquals(ThemeMode.SYSTEM, ThemeMode.fromId(-1))
        val classic = KeyboardTheme.fromId(null)
        assertEquals(KeyboardTheme.CLASSIC, classic)
        assertEquals(classic, KeyboardTheme.fromId("unknown"))
        assertEquals(0xFF2F7CF6.toInt(), KeyboardPalette.of(classic, false).accent)
        assertEquals(0xFF191A1E.toInt(), KeyboardPalette.of(classic, true).background)
    }

    @Test
    fun `only system mode follows device night mode`() {
        for (night in listOf(false, true)) {
            assertEquals(night, ThemeMode.SYSTEM.isDark(night))
            assertFalse(ThemeMode.LIGHT.isDark(night))
            assertTrue(ThemeMode.DARK.isDark(night))
        }
    }

    @Test
    fun `each theme round trips by persistent id and has distinct day and night swatches`() {
        val backgrounds = mutableSetOf<Int>()
        for (theme in KeyboardTheme.entries) {
            assertEquals(theme, KeyboardTheme.fromId(theme.id))
            for (night in listOf(false, true)) {
                val p = KeyboardPalette.of(theme, night)
                assertEquals(night, p.isDark)
                assertTrue(backgrounds.add(p.background))
                assertEquals(p.accent, p.languageColor(true))
                assertNotEquals(p.accent, p.languageColor(false))
                assertNotEquals(p.keyBg, p.pressedBg)
            }
        }
    }

    @Test
    fun `text is readable on keys candidates menus and press bubbles`() {
        for (theme in KeyboardTheme.entries) for (night in listOf(false, true)) {
            val p = KeyboardPalette.of(theme, night)
            fun check(ink: Int, surface: Int, minimum: Double = 4.5) {
                assertEquals(255, ink ushr 24)
                assertEquals(255, surface ushr 24)
                val a = luminance(ink) + 0.05
                val b = luminance(surface) + 0.05
                val ratio = maxOf(a, b) / minOf(a, b)
                assertTrue("$theme night=$night ${ink.toUInt().toString(16)} on ${surface.toUInt().toString(16)}: $ratio", ratio >= minimum)
            }
            for (surface in listOf(p.background, p.keyBg, p.pressedBg)) {
                check(p.keyText, surface)
                check(p.functionText, surface)
            }
            check(p.hintText, p.keyBg)
            check(p.functionText, p.functionBg)
            check(p.functionText, p.spaceBg)
            check(p.previewText, p.previewBg)
            check(p.onAccent, p.languageColor(false))
            // The existing bright blue classic swatch predates the new themes.
            val accentMinimum = if (theme == KeyboardTheme.CLASSIC && !night) 3.0 else 4.5
            check(p.onAccent, p.accent, accentMinimum)
            check(p.accent, p.background, accentMinimum)
        }
    }

    private fun luminance(rgb: Int): Double {
        fun linear(shift: Int): Double {
            val value = ((rgb ushr shift) and 255) / 255.0
            return if (value <= 0.04045) value / 12.92 else ((value + 0.055) / 1.055).pow(2.4)
        }
        return 0.2126 * linear(16) + 0.7152 * linear(8) + 0.0722 * linear(0)
    }
}
