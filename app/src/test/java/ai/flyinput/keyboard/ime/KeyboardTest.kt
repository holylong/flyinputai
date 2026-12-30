package ai.flyinput.keyboard.ime

import ai.flyinput.keyboard.data.KeyboardSize
import ai.flyinput.keyboard.engine.Lexicon
import android.text.InputType
import android.view.inputmethod.EditorInfo
import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertTrue
import org.junit.Test

class KeyboardTest {
    @Test
    fun `nine and full layouts keep the same height in both sizes`() {
        val standard = KeyboardSize.STANDARD
        val senior = KeyboardSize.SENIOR
        val nine = Layouts.t9("中", "换行").size
        val full = Layouts.letters(false, false, "中", "换行", true).size
        fun height(size: KeyboardSize, rows: Int) = size.keysHeightDp(rows) + size.candidateHeightDp

        assertEquals(296, height(senior, nine))
        assertEquals(252, height(standard, nine))
        for (size in KeyboardSize.entries) {
            assertEquals(height(size, nine), height(size, full))
            assertTrue(size.candidateHeightDp >= 48)
        }
        assertEquals(1f, senior.labelScale, 0f)
        assertTrue(standard.labelScale < senior.labelScale)
        assertTrue(standard.defaultKeyHeightDp + KeyboardSize.ROW_GAP_DP >= 48)
    }

    @Test
    fun `size shortcut is reversible and custom heights change only the key area`() {
        for (size in KeyboardSize.entries) {
            assertTrue(size.other != size)
            assertEquals(size, size.other.other)
            val custom = size.defaultKeyHeightDp + 6
            assertEquals(size.keysHeightDp(5) + 30, size.keysHeightDp(5, custom))
        }
    }

    @Test
    fun `every printed nine key letter maps back to that key`() {
        val keys = Layouts.t9("中", "换行").flatten()
        val digits = keys.filter { it.chars.singleOrNull()?.isDigit() == true }
        assertEquals("1234567890", digits.joinToString("") { it.chars })
        val groups = digits.filter { it.chars.single() in '2'..'9' }
        assertEquals("ABCDEFGHIJKLMNOPQRSTUVWXYZ", groups.joinToString("") { it.label })
        for (key in groups) {
            assertEquals(KeyAction.CHAR, key.action)
            assertEquals(KeyStyle.T9, key.style)
            assertEquals(key.chars, key.hint)
            assertEquals(key.chars.repeat(key.label.length), Lexicon.t9Of(key.label.lowercase()))
        }
        assertEquals("中", keys.single { it.action == KeyAction.LANG }.label)
        assertTrue(keys.any { it.action == KeyAction.DELETE })
        assertTrue(keys.any { it.action == KeyAction.SPACE })
    }

    @Test
    fun `zero and one are still literal and numeric fields do not have T9 groups`() {
        val keys = Layouts.t9("中", "换行").flatten()
        for (digit in listOf("0", "1")) {
            val key = keys.single { it.chars == digit }
            assertEquals(KeyAction.CHAR, key.action)
            assertEquals(digit, key.label)
            assertEquals("", key.hint)
        }
        assertTrue(Layouts.numeric("完成").flatten().all { it.hint.isEmpty() && it.style != KeyStyle.T9 })
    }

    @Test
    fun `nine key has five direct punctuation keys without leaving the letter page`() {
        val rows = Layouts.t9("中", "换行")
        assertEquals(4, rows.size)
        for ((i, row) in rows.take(3).withIndex()) {
            assertEquals(5, row.size)
            assertEquals(rows.first().map { it.weight }, row.map { it.weight })
            assertEquals((1 + i * 3..3 + i * 3).joinToString(""), row.slice(1..3).joinToString("") { it.chars })
        }
        assertEquals(KeyAction.DELETE, rows.first().last().action)
        for (mark in listOf("，", "。", "？", "！", "、")) {
            val key = rows.flatten().single { it.label == mark }
            assertEquals(KeyAction.CHAR, key.action)
            assertEquals(mark, key.chars)
        }
        val bottom = rows.last()
        assertEquals("，", bottom[bottom.indexOfFirst { it.action == KeyAction.SPACE } - 1].chars)
    }

    @Test
    fun `qwerty language label and punctuation indicate current language`() {
        for (chinese in listOf(true, false)) {
            val label = if (chinese) "中" else "英"
            val keys = Layouts.letters(false, false, label, "换行", chinese).flatten()
            assertEquals(label, keys.single { it.action == KeyAction.LANG }.label)
            for (mark in if (chinese) "，。" else ",.") {
                assertEquals(mark.toString(), keys.single { it.chars == mark.toString() }.label)
            }
            assertEquals(26, keys.count { it.chars.singleOrNull()?.isLetter() == true })
            assertEquals("1234567890", keys.take(10).joinToString("") { it.hint })
            assertTrue(keys.all { it.label.isNotBlank() })
            assertEquals(if (chinese) 0 else 1, keys.count { it.action == KeyAction.SHIFT })
        }
    }

    @Test
    fun `letter modes share a centered long space and a stationary language key`() {
        val nine = Layouts.t9("中", "搜索")
        for (page in listOf(nine, Layouts.letters(false, false, "中", "搜索", true),
            Layouts.letters(true, false, "英", "搜索", false))) {
            val bottom = page.last()
            assertEquals(listOf(KeyAction.SYMBOLS, KeyAction.NUMBERS, KeyAction.CHAR, KeyAction.SPACE,
                KeyAction.CHAR, KeyAction.LANG, KeyAction.ENTER), bottom.map { it.action })
            assertEquals(nine.last().map { it.weight }, bottom.map { it.weight })
            assertEquals(bottom.take(3).sumOf { it.weight.toDouble() }, bottom.takeLast(3).sumOf { it.weight.toDouble() }, 0.01)
            assertTrue(bottom[3].weight >= 0.3 * bottom.sumOf { it.weight.toDouble() })
            assertEquals("搜索", bottom.last().label)
        }
    }

    @Test
    fun `123 pad mirrors T9 and only offers return for a manually opened pad`() {
        val manual = Layouts.numeric("发送", field = false, chinese = true)
        val nine = Layouts.t9("中", "发送")
        assertEquals(4, manual.size)
        for (r in 0..2) {
            assertEquals(nine[r].map { it.weight }, manual[r].map { it.weight })
            assertEquals(nine[r].slice(1..3).map { it.chars }, manual[r].slice(1..3).map { it.chars })
        }
        assertTrue(manual.last().any { it.action == KeyAction.LETTERS })
        assertEquals("0", manual.last()[2].chars)
        assertFalse(Layouts.numeric("完成").flatten().any { it.action == KeyAction.LETTERS })
        assertFalse(Layouts.letters(false, false, null, "完成", false).flatten().any { it.action == KeyAction.LANG })
    }

    @Test
    fun `panels stay four rows high with whole emoji and working navigation`() {
        val characters = mutableSetOf<String>()
        for (page in listOf(Page.SYMBOLS, Page.EMOJI)) {
            for (i in 0 until Layouts.panelCount(page)) {
                val rows = Layouts.panel(page, i, true, "完成")
                assertEquals(4, rows.size)
                assertEquals("完成", rows.last().last().label)
                assertEquals(1, rows.last().count { it.action == KeyAction.NEXT_PANEL })
                assertEquals(KeyAction.LETTERS, rows.last().first().action)
                for (row in rows.take(3)) {
                    assertEquals(if (page == Page.EMOJI) 7 else 8, row.size)
                    for (key in row) {
                        assertFalse(key.chars.isBlank())
                        assertEquals(key.chars, key.chars.toByteArray().decodeToString())
                        characters.add(key.chars)
                    }
                }
            }
        }
        assertTrue(characters.containsAll(listOf("？", "、", "@", "\\", "❤️‍🔥", "✌️")))
    }

    @Test
    fun `password and numeric fields never compose or personalize`() {
        val passwordTypes = listOf(
            InputType.TYPE_CLASS_TEXT or InputType.TYPE_TEXT_VARIATION_PASSWORD,
            InputType.TYPE_CLASS_TEXT or InputType.TYPE_TEXT_VARIATION_VISIBLE_PASSWORD,
            InputType.TYPE_CLASS_TEXT or InputType.TYPE_TEXT_VARIATION_WEB_PASSWORD,
            InputType.TYPE_CLASS_NUMBER or InputType.TYPE_NUMBER_VARIATION_PASSWORD,
        )
        for (type in passwordTypes) assertTrue(EditorPolicy(type, 0).password)
        for (type in passwordTypes + listOf(InputType.TYPE_CLASS_PHONE, InputType.TYPE_CLASS_NUMBER,
            InputType.TYPE_CLASS_DATETIME, InputType.TYPE_NULL)) {
            val policy = EditorPolicy(type, EditorInfo.IME_ACTION_DONE)
            assertTrue(policy.direct)
            assertFalse(policy.allowPersonalization)
        }
    }

    @Test
    fun `private editors allow pinyin without storing text or looking up history`() {
        val input = InputType.TYPE_CLASS_TEXT or InputType.TYPE_TEXT_FLAG_MULTI_LINE
        val policy = EditorPolicy(input, EditorInfo.IME_ACTION_SEARCH or EditorInfo.IME_FLAG_NO_PERSONALIZED_LEARNING)
        assertFalse(policy.direct)
        assertFalse(policy.allowPersonalization)
        assertTrue(EditorPolicy(input, EditorInfo.IME_ACTION_SEARCH).allowPersonalization)
    }
}
