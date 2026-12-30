package ai.flyinput.desktop

import ai.flyinput.keyboard.engine.PinyinEngine
import org.junit.Assert.*
import org.junit.Test

class InputSessionTest {
    companion object { private val dict = Dictionary() }
    private val session = InputSession(dict)
    private fun type(keys: String) = keys.map { session.press(it.toString()) }.joinToString("") { it ?: error("unhandled") }

    @Test fun spellingInitialsPunctuationAndLiteralEnter() {
        assertEquals("你好，中国。", type("nihao,zg."))
        type("nihaop")
        assertEquals("", session.press("BackSpace"))
        assertEquals("nihao", session.press("Return"))
        assertNull(session.press("Return"))
        assertNull(session.press("BackSpace"))
        assertNull(session.press(" "))
        assertNull(session.press("7"))
    }

    @Test fun nineKeyCanPickYaoWithoutLosingDigitsOrChangingYan() {
        session.press("ToggleLayout")
        type("926")
        assertEquals("要", session.view().words.first())
        assertTrue(session.view().pages > 3)
        assertEquals("", session.press("Tab"))
        assertEquals("yao", session.view().filter)
        assertEquals("妖", session.view().words[6])
        session.filterBy("yan")
        assertFalse(session.view().words.contains("妖"))
        session.filterBy("yao")
        assertEquals("926", session.view().code)
        assertEquals("妖", type("j"))
        assertEquals("你好", type("64426 "))
        session.press("ToggleLanguage")
        session.press("ToggleLanguage")
        assertEquals(Mode.T9, session.mode)
    }

    @Test fun allCandidatesAcrossPagesAreReachableAndPageClicksAreRelative() {
        type("yao")
        val pages = session.view().pages
        val all = mutableListOf<String>()
        repeat(pages) {
            all += session.view().words
            session.press("Page_Down")
        }
        val matches = dict.pinyin.keyboardCandidates("yao", false)
        assertEquals(matches.words, all)
        assertTrue(all.size > 24)
        assertEquals(pages, session.view().page)
        assertNull(session.pick(-1))
        assertNull(session.pick(9))
        assertNull(session.pick(session.view().words.size))
        assertEquals(all.last(), session.pick(session.view().words.lastIndex))
        // A last-page choice may only consume ya. Start the shortcut check from a fresh code.
        assertEquals(matches.remaining(all.last()), session.view().code)
        session.press("Escape")
        assertFalse(session.composing)
        type("yao=")
        assertEquals(all[InputSession.PAGE_SIZE], session.press("1"))
    }

    @Test fun navigationResetAndAssociationDoNotHijackOrdinaryInput() {
        type("nihao ")
        assertEquals("世界", session.view().words.first())
        assertNull(session.press("1"))
        assertTrue(session.view().words.isEmpty())
        type("nihao ")
        session.press("Down")
        assertEquals("世界", session.press(" "))
        type("nihao ")
        assertNull(session.press(" "))
        type("nihao")
        session.press("Right")
        val second = session.view().words[1]
        assertEquals(second, session.press(" "))
        type("ni")
        session.press("Escape")
        assertEquals("", session.view().code)
        assertTrue(session.view().words.isEmpty())
    }

    @Test fun englishPreservesCaseAndSpace() {
        session.press("ToggleLanguage")
        type("Hel")
        assertEquals(listOf("Hel", "Hello", "Help"), session.view().words.take(3))
        assertEquals("Hello", session.press("2"))
        assertEquals("WORLD", type("WOR2"))
        assertEquals("test ", type("test "))
        assertEquals("hello.", type("hello."))
        assertEquals("x-ray=ok ", type("x-ray=ok "))
    }

    @Test fun tabDoesNotLeaveAStaleCodeAtANewCaretPosition() {
        assertNull(session.press("Tab"))
        type("nihao")
        assertEquals("你好", session.press("Tab"))
        assertFalse(session.composing)
        session.press("ToggleLayout")
        type("64426")
        assertEquals("", session.press("Tab"))
        assertEquals("64426", session.view().code)
        assertEquals("你好", session.press(" "))
    }

    @Test fun memoryIsOptInSearchableAndPrivateToOneWindow() {
        val history = SessionHistory(dict.lexicon)
        val other = InputSession(dict, history)
        other.press("n"); other.press("i"); other.press(" ")
        assertTrue(history.find("").isEmpty())
        history.enabled = true
        repeat(20) {
            "yao".forEach { key -> other.press(key.toString()) }
            choose(other, "妖")
            other.reset()
        }
        other.press("n"); other.press("i"); other.press(" ")
        assertTrue(history.find("ni").contains("你"))
        assertTrue(history.find("你").contains("你"))
        assertTrue(history.count("妖") > 0)
        type("yao")
        assertEquals("要", session.view().words.first())
        history.enabled = false
        assertEquals(0, history.count("妖"))
        assertTrue(history.find("").isEmpty())
    }

    @Test fun selectedWordMovesToFrontAcrossSpellingsButPreeditAndLiteralsAreNotLearned() {
        val history = SessionHistory(dict.lexicon).apply { enabled = true }
        val editor = InputSession(dict, history)
        fun enter(keys: String) = keys.forEach { editor.press(it.toString()) }
        enter("shipin")
        assertEquals(listOf("食品", "视频"), editor.view().words.take(2))
        editor.press("Escape")
        enter("shipin")
        assertEquals("shipin", editor.press("Return"))
        assertTrue(history.find("").isEmpty())
        enter("shipin")
        assertEquals("视频", editor.pick(1))
        assertEquals(1, history.count("视频"))
        assertEquals(0, history.count("视"))
        for (code in listOf("shipin", "sp")) {
            enter(code)
            assertEquals("视频", editor.view().words.first())
            editor.reset()
        }
        editor.press("ToggleLayout")
        enter("744746")
        assertEquals("视频", editor.press(" "))
        assertEquals(2, history.count("视频"))
        editor.press("ToggleLayout")
        enter("shipin")
        history.enabled = false
        editor.refreshRanking()
        assertEquals("shipin", editor.view().code)
        assertEquals("食品", editor.view().words.first())
    }

    private fun choose(editor: InputSession, word: String) {
        repeat(editor.view().pages) {
            val pos = editor.view().words.indexOf(word)
            if (pos >= 0) {
                assertEquals(word, editor.pick(pos))
                return
            }
            editor.press("Page_Down")
        }
        fail("Couldn't find $word in ${editor.view().code}")
    }

    @Test fun rarePrefixAndTailAreReachableAndAssembledPhraseIsRememberedOnlyAfterConfirmation() {
        val history = SessionHistory(dict.lexicon).apply { enabled = true }
        val editor = InputSession(dict, history)
        fun enter(text: String) = text.forEach { editor.press(it.toString()) }
        enter("nihao")
        assertEquals("你好", editor.view().words.first())
        assertTrue("你" in editor.view().words)
        assertTrue("旎皓" !in dict.pinyin.keyboardCandidates("nihao", false).words)
        choose(editor, "旎")
        assertEquals("hao", editor.view().code)
        assertEquals(1, editor.view().page)
        editor.press("Escape")
        enter("nihao")
        assertEquals("你好", editor.view().words.first())
        assertTrue("旎" in editor.view().words)
        choose(editor, "旎")
        choose(editor, "皓")
        assertFalse(editor.composing)
        enter("nihao")
        assertEquals("旎皓", editor.view().words.first())
        assertEquals("旎皓", editor.press(" "))
        enter("nihao")
        history.enabled = false
        editor.refreshRanking()
        assertEquals("你好", editor.view().words.first())
        assertTrue(history.find("").isEmpty())
    }

    @Test fun ambiguousSyllablePreservesWholeFirstPageAndAllowsChoosingBothSplits() {
        for ((code, default) in listOf("xian" to "先", "9426" to "小")) {
            val nine = code.first().isDigit()
            session.switchTo(if (nine) Mode.T9 else Mode.PINYIN)
            type(code)
            val whole = if (nine) dict.pinyin.candidatesT9(code) else dict.pinyin.candidates(code)
            assertEquals(whole.take(InputSession.PAGE_SIZE).map { it.text }, session.view().words)
            assertEquals(default, session.press(" "))
            type(code)
            choose(session, "西")
            assertEquals(code.drop(2), session.view().code)
            choose(session, "安")
            assertFalse(session.composing)
            type(code)
            choose(session, "下")
            assertEquals(code.drop(3), session.view().code)
            session.press("Escape")
            type(code)
            choose(session, "先")
            assertFalse(session.composing)
        }
    }

    @Test fun recentFirstCharacterSurvivesLayoutChangeAndWorkerRestartWithoutReplacingThePhrase() {
        val file = java.nio.file.Files.createTempDirectory("flyinput-prefix").resolve("learning.bin")
        fun verify(model: IBusLearning, mode: Mode, code: String) {
            val editor = InputSession(dict, model)
            editor.switchTo(mode)
            code.forEach { editor.press(it.toString()) }
            assertEquals("你好", editor.view().words.first())
            assertTrue(code, "旎" in editor.view().words)
            choose(editor, "旎")
            assertEquals(code.drop(2), editor.view().code)
        }
        try {
            IBusLearning(file).use { model ->
                val editor = InputSession(dict, model)
                "nihao".forEach { editor.press(it.toString()) }
                choose(editor, "旎")
                editor.press("Escape")
                verify(model, Mode.T9, "64426")
            }
            IBusLearning(file).use { model ->
                verify(model, Mode.PINYIN, "nihao")
                model.clear()
                val editor = InputSession(dict, model)
                "nihao".forEach { editor.press(it.toString()) }
                assertFalse("旎" in editor.view().words)
            }
        } finally {
            java.nio.file.Files.deleteIfExists(file)
            java.nio.file.Files.deleteIfExists(file.parent)
        }
    }

    @Test fun prefixWorksOnNineKeysAndPunctuationCommitsTheEntireRemainder() {
        session.press("ToggleLayout")
        type("64426")
        choose(session, "泥")
        assertEquals("426", session.view().code)
        choose(session, "好")
        assertFalse(session.composing)
        session.press("ToggleLayout")
        type("nihaoshijie")
        val index = session.view().words.indexOf("你好")
        assertTrue(index > 0)
        repeat(index) { session.press("Right") }
        assertEquals("你好世界。", session.press("."))
        assertFalse(session.composing)
    }

    @Test fun lastCorrectionBeatsRepeatCountsAndManualPrefixesDoNotSurviveEdits() {
        val history = SessionHistory(dict.lexicon).apply { enabled = true }
        val editor = InputSession(dict, history)
        fun enter(text: String) = text.forEach { editor.press(it.toString()) }
        repeat(5) { enter("yao ") }
        enter("yao")
        choose(editor, "妖")
        enter("yao")
        assertEquals("妖", editor.view().words.first())
        choose(editor, "要")
        enter("yao")
        assertEquals("要", editor.press(" "))
        enter("nihao")
        choose(editor, "旎")
        editor.press("BackSpace")
        assertEquals("ha", editor.view().code)
        enter("o")
        choose(editor, "皓")
        enter("nihao")
        assertEquals("你好", editor.view().words.first())
    }


    @Test fun correctionSurvivesWorkerRestartEvenWhenTheOldWordWasUsedMuchMore() {
        val directory = java.nio.file.Files.createTempDirectory("flyinput-learning")
        val file = directory.resolve("learning.bin")
        try {
            IBusLearning(file).use { model ->
                val editor = InputSession(dict, model)
                repeat(8) { "shipin ".forEach { editor.press(it.toString()) } }
                "shipin".forEach { editor.press(it.toString()) }
                choose(editor, "视频")
                assertEquals(8, model.usage("食品")?.count)
                assertEquals(1, model.usage("视频")?.count)
                "sp".forEach { editor.press(it.toString()) }
                assertEquals("视频", editor.view().words.first())
                choose(editor, "食品")
                "shipin".forEach { editor.press(it.toString()) }
                assertEquals("食品", editor.view().words.first())
                choose(editor, "视频")
                "nihao".forEach { editor.press(it.toString()) }
                choose(editor, "旎")
                choose(editor, "皓")
                assertEquals(1, model.usage("旎皓")?.count)
            }
            val serialized = java.nio.file.Files.readAllBytes(file).toString(Charsets.UTF_8)
            assertFalse("旎皓" in serialized || "nihao" in serialized)
            IBusLearning(file).use { model ->
                val editor = InputSession(dict, model)
                "nihao".forEach { editor.press(it.toString()) }
                assertEquals("旎皓", editor.view().words.first())
                editor.reset()
                for (code in listOf("shipin", "sp", "744746")) {
                    if (code.first().isDigit()) editor.press("ToggleLayout")
                    code.forEach { editor.press(it.toString()) }
                    assertEquals(code, "视频", editor.view().words.first())
                    editor.reset()
                }
                model.clear()
                editor.switchTo(Mode.PINYIN)
                "shipin".forEach { editor.press(it.toString()) }
                assertEquals("食品", editor.view().words.first())
            }
        } finally {
            file.toFile().delete()
            directory.toFile().delete()
        }
    }

    @Test fun aPairOfSeparatePicksCanTeachAnUnknownNameButNeverAcrossEditorBoundaries() {
        val history = SessionHistory(dict.lexicon).apply { enabled = true }
        val editor = InputSession(dict, history)
        fun enter(keys: String) = keys.forEach { editor.press(it.toString()) }
        enter("ni")
        choose(editor, "旎")
        editor.reset()
        enter("hao")
        choose(editor, "皓")
        enter("nihao")
        assertEquals("你好", editor.view().words.first())
        editor.reset()
        history.enabled = false
        history.enabled = true
        enter("ni")
        choose(editor, "旎")
        enter("hao")
        choose(editor, "皓")
        for (code in listOf("nihao", "nh", "64426")) {
            if (code.first().isDigit()) editor.press("ToggleLayout")
            enter(code)
            assertEquals(code, "旎皓", editor.view().words.first())
            editor.reset()
        }
        history.enabled = false
        enter("64426")
        assertEquals("你好", editor.view().words.first())
    }

    @Test fun pickingAnAssociationChangesOnlyTheOrderForItsPrecedingWord() {
        val history = SessionHistory(dict.lexicon).apply { enabled = true }
        val editor = InputSession(dict, history)
        fun greet() = "nihao ".forEach { editor.press(it.toString()) }
        greet()
        val raw = editor.view().words
        assertEquals("世界", raw.first())
        choose(editor, "吗")
        greet()
        assertEquals("吗", editor.view().words.first())
        assertEquals(raw.toSet(), editor.view().words.toSet())
        assertEquals(-1, editor.view().selected)
        assertNull(editor.press(" "))
        type("nihao ")
        assertEquals(raw, session.view().words)
        history.enabled = false
        greet()
        assertEquals(raw, editor.view().words)
    }

    @Test fun compositionBoundPreservesTheOverflowKey() {
        session.press("ToggleLayout")
        type("6".repeat(PinyinEngine.MAX_T9_LENGTH))
        assertTrue(type("4").isNotEmpty())
        assertEquals("4", session.view().code)
        assertEquals("4", session.press("ToggleLayout"))
        assertTrue(session.view().words.isEmpty())
    }
}
