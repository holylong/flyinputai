package ai.flyinput.keyboard.engine

import org.junit.Assert.assertEquals
import org.junit.Assert.assertTrue
import org.junit.Test
import java.io.ByteArrayInputStream
import java.io.ByteArrayOutputStream
import java.io.DataOutputStream

/** Binary-format + ranking tests for the packaged dictionary engines (pure JVM, no Android). */
class EngineTest {

    private data class W(
        val freq: Int,
        val word: String,
        val syllables: List<String>,
        val variants: List<String>,
    )

    private fun lexicon(vararg words: W): Lexicon {
        val rows = words.sortedBy { it.word.length > 1 }
        val full = mutableListOf<Pair<String, Int>>()
        val initials = mutableListOf<Pair<String, Int>>()
        val digits = mutableListOf<Pair<String, Int>>()
        val bytes = ByteArrayOutputStream()
        val data = DataOutputStream(bytes)
        val offsets = rows.mapIndexed { index, w ->
            val offset = bytes.size()
            data.writeInt(w.freq)
            data.writeByte(w.word.length)
            data.write(w.word.toByteArray())
            data.writeByte(w.variants.size)
            w.variants.forEachIndexed { v, raw ->
                val ref = (index shl 4) or v
                val key = raw.substringBefore('\t')
                val abbr = raw.substringAfter('\t', w.syllables.joinToString("") { it.take(1) })
                data.writeByte(key.length)
                data.writeBytes(key + abbr)
                full.add(key to ref)
                digits.add(Lexicon.t9Of(key) to ref)
                if (abbr.length > 1 && abbr != key) initials.add(abbr to ref)
            }
            offset
        }
        val encoded = ByteArrayOutputStream()
        DataOutputStream(encoded).use { out ->
            out.writeBytes("FID3")
            out.writeInt(rows.size)
            out.writeInt(rows.count { it.word.length == 1 })
            out.writeInt(bytes.size())
            bytes.writeTo(out)
            offsets.forEach(out::writeInt)
            for (index in listOf(full, initials, digits)) {
                out.writeInt(index.size)
                index.sortedBy { it.first }.forEach { out.writeInt(it.second) }
                out.writeInt(0) // fixtures have no wide prefix ranges
            }
        }
        return Lexicon.load(ByteArrayInputStream(encoded.toByteArray()))
    }

    private fun sampleLexicon(): Lexicon = lexicon(
        W(5000, "你", listOf("ni"), listOf("ni")),
        W(5000, "好", listOf("hao"), listOf("hao")),
        W(100, "泥", listOf("ni"), listOf("ni")),
        W(3000, "你好", listOf("ni", "hao"), listOf("nihao\tnh")),
        W(2800, "中国", listOf("zhong", "guo"), listOf("zhongguo\tzg")),
        W(2500, "手机", listOf("shou", "ji"), listOf("shouji\tsj")),
        W(1200, "号码", listOf("hao", "ma"), listOf("haoma\thm")),
    )

    @Test
    fun `full pinyin prefers the longest dictionary word`() {
        val engine = PinyinEngine(sampleLexicon())
        assertEquals("你好", engine.candidates("nihao").first().text)
    }

    @Test
    fun `initial letters resolve to the phrase`() {
        val engine = PinyinEngine(sampleLexicon())
        assertEquals("你好", engine.candidates("nh").first().text)
        assertEquals("手机", engine.candidates("sj").first().text)
    }

    @Test
    fun `partial trailing syllable completes the word`() {
        val engine = PinyinEngine(sampleLexicon())
        assertEquals("中国", engine.candidates("zhongg").first().text)
    }

    @Test
    fun `personal word count boosts a rare word`() {
        val engine = PinyinEngine(sampleLexicon())
        assertEquals("你", engine.candidates("ni").first().text)
        val boosted = engine.candidates("ni") { if (it == "泥") 200 else 0 }
        assertEquals("泥", boosted.first().text)
    }

    @Test
    fun `rank combines recency and frequency then returns to dictionary order`() {
        val now = 1_800_000_000_000L
        val day = 86_400_000L
        val words = listOf("食品", "视频", "饰品")
        val raw = PinyinEngine.KeyboardCandidates(words, emptyList(), emptyMap())
        fun ranked(vararg rows: Pair<String, WordUsage>) = raw.personalized(now, mapOf(*rows)::get).words
        assertEquals(words, ranked())
        assertEquals("视频", ranked("视频" to WordUsage(1, now)).first())
        // Recent breaks a tie even when the corpus favours the other spelling.
        assertEquals("饰品", ranked("视频" to WordUsage(2, now - 1000), "饰品" to WordUsage(2, now)).first())
        assertEquals("饰品", ranked("视频" to WordUsage(1, now), "饰品" to WordUsage(8, now - 1000)).first())
        assertEquals("视频", ranked("视频" to WordUsage(1, now), "饰品" to WordUsage(8, now - 20 * day)).first())
        assertEquals("饰品", ranked("饰品" to WordUsage(8, now - 20 * day)).first())
        assertEquals(words, ranked("视频" to WordUsage(1, now - 3 * day), "饰品" to WordUsage(100, now - 365 * day)))
        assertEquals(words, ranked("视频" to WordUsage(1, 0), "饰品" to WordUsage(0, now)))
        assertEquals(WordUsage(1, now).weight(now), WordUsage(1, now + day).weight(now), 0.0)
        assertEquals(words, raw.words)
    }

    @Test
    fun `learning a phrase does not hijack its first syllable or reward its fragments`() {
        val engine = PinyinEngine(sampleLexicon())
        val learned = WordUsage(100, System.currentTimeMillis())
        val ni = engine.keyboardCandidates("ni", false).personalized { if (it == "你好") learned else null }
        assertEquals(listOf("你", "你好"), ni.words.take(2))
        val phrases = engine.keyboardCandidates("nihao", false)
        assertTrue("泥好" in phrases.words)
        assertEquals("你好", phrases.personalized { if (it == "泥") learned else null }.words.first())
        assertEquals("泥好", phrases.personalized { if (it == "泥好") learned else null }.words.first())
    }

    @Test
    fun `all exact dictionary entries survive the sentence limit for full initials and keypad input`() {
        val rows = (0..49).map { i ->
            W(500 - i, "字${'一' + i}", listOf("zi", "yi"), listOf("ziyi\tzy"))
        }
        val engine = PinyinEngine(lexicon(*rows.toTypedArray()))
        val expected = rows.map { it.word }
        for (code in listOf("ziyi", "zy", Lexicon.t9Of("ziyi"))) {
            val matches = engine.keyboardCandidates(code, code.first().isDigit())
            assertEquals(code, expected, matches.words)
            assertEquals("", matches.remaining(expected.last()))
            assertEquals(expected.last(), matches.personalized { word ->
                if (word == expected.last()) WordUsage(1, System.currentTimeMillis()) else null
            }.words.first())
        }
        assertEquals(24, engine.candidates("ziyi", 24).size)
    }

    @Test
    fun `prefix selection consumes only its spelling and never hides a whole result`() {
        val engine = PinyinEngine(sampleLexicon())
        for (t9 in listOf(false, true)) {
            fun key(py: String) = if (t9) Lexicon.t9Of(py) else py
            val hits = engine.keyboardCandidates(key("nihaoma"), t9)
            assertEquals(hits.words.distinct(), hits.words)
            assertEquals(key("ni"), hits.firstSyllable)
            assertTrue(hits.words.containsAll(listOf("你", "泥", "你号码")))
            assertEquals(key("haoma"), hits.remaining("泥"))
            assertEquals("", hits.remaining("你号码"))
            // ma is not a standalone syllable in this fixture, so don't strand it after 你好.
            assertTrue("你好" !in hits.words)
            val phrase = engine.keyboardCandidates(key("nihaoshouji"), t9)
            assertEquals(key("shouji"), phrase.remaining("你好"))
            assertEquals("", phrase.remaining("你好手机"))
        }
    }

    @Test
    fun `a complete syllable keeps every valid first syllable and its own exact characters`() {
        val engine = PinyinEngine(lexicon(
            W(5000, "先", listOf("xian"), listOf("xian")),
            W(100, "洗", listOf("xi"), listOf("xi", "xian")),
            W(4000, "西", listOf("xi"), listOf("xi")),
            W(4000, "下", listOf("xia"), listOf("xia")),
            W(1000, "安", listOf("an"), listOf("an")),
            W(100, "嗯", listOf("n"), listOf("n")),
            W(2000, "西安", listOf("xi", "an"), listOf("xian\txa")),
        ))
        for (t9 in listOf(false, true)) {
            fun key(py: String) = if (t9) Lexicon.t9Of(py) else py
            val hits = engine.keyboardCandidates(key("xian"), t9)
            assertEquals("先", hits.words.first())
            assertEquals(hits.words.distinct(), hits.words)
            assertTrue(hits.words.containsAll(listOf("先", "洗", "西安", "西", "下")))
            assertEquals(key("an"), hits.remaining("西"))
            assertEquals(key("n"), hits.remaining("下"))
            for (whole in listOf("先", "洗", "西安")) assertEquals("", hits.remaining(whole))
            assertEquals(setOf("先", "洗"), hits.characters.toSet())
            if (t9) assertEquals(hits.characters, hits.byPinyin["xian"])
            assertEquals(listOf(key("xian"), key("xia"), key("xi")), hits.characterKeys)
            val learned = hits.personalized { if (it == "洗") WordUsage(1, System.currentTimeMillis()) else null }
            assertEquals(hits.characterKeys, learned.characterKeys)
            assertEquals("洗", learned.characters.first())
            assertEquals(key("an"), learned.remaining("西"))
        }
    }

    @Test
    fun `each nine key reading remembers its own last correction even after a different reading wins`() {
        val engine = PinyinEngine(lexicon(
            W(5000, "要", listOf("yao"), listOf("yao")),
            W(100, "妖", listOf("yao"), listOf("yao")),
            W(900, "眼", listOf("yan"), listOf("yan")),
        ))
        val raw = engine.keyboardCandidates("926", true)
        val now = 1_800_000_000_000L
        val usage = mapOf("要" to WordUsage(500, now - 2000), "妖" to WordUsage(1, now - 1000),
            "眼" to WordUsage(1, now))
        val corrected = raw.personalized(RecentChoices(), now, usage::get)
        assertEquals("眼", corrected.words.first())
        assertEquals("眼", corrected.characters.first())
        assertEquals(listOf("妖", "要"), corrected.byPinyin["yao"])
        assertEquals(listOf("眼"), corrected.byPinyin["yan"])
        val expired = raw.personalized(RecentChoices(), now + RecentChoices.LIFETIME, usage::get)
        assertEquals("要", expired.byPinyin.getValue("yao").first())
    }

    @Test
    fun `only the last choice for that spelling overrides frequency and it expires`() {
        val engine = PinyinEngine(sampleLexicon())
        val choices = RecentChoices()
        val now = System.currentTimeMillis()
        val stats = mapOf("你" to WordUsage(100, now), "泥" to WordUsage(1, now))
        choices.record("ni", "泥", "", null)
        val ni = engine.keyboardCandidates("ni", false)
        assertEquals("泥", ni.personalized(choices, usage = stats::get).words.first())
        assertEquals("你", ni.personalized(choices, now + 2 * 86_400_000L, stats::get).words.first())
        assertEquals("你好", engine.keyboardCandidates("nihao", false).personalized(choices, usage = stats::get).words.first())
        choices.record("ni", "你", "", null)
        assertEquals("你", ni.personalized(choices, usage = stats::get).words.first())
        choices.clear()
        assertEquals(ni.words, ni.personalized(choices) { null }.words)
    }

    @Test
    fun `lexicon exposes char pinyin for transliteration`() {
        val lex = sampleLexicon()
        assertEquals("ni", lex.charPinyin('你'))
        assertEquals(7, lex.size)
        // single-char initials are not indexed twice
        var hits = 0
        lex.forEachExactInitial("n") { hits++ }
        assertEquals(0, hits)
    }

    @Test
    fun `history pinyin search finds words by spelling`() {
        val lex = sampleLexicon()
        val spelling = buildString {
            for (ch in "你好") append(lex.charPinyin(ch) ?: ch)
        }
        assertEquals("nihao", spelling)
    }

    @Test
    fun `nine key digits decode to words`() {
        val engine = PinyinEngine(sampleLexicon())
        assertEquals("64426", Lexicon.t9Of("nihao"))
        assertEquals("你好", engine.candidatesT9("64426").first().text)
        assertTrue(engine.candidatesT9("6442").any { it.text == "你好" })
        assertEquals("手机", engine.candidatesT9("746854").first().text)
        assertEquals("手机号码", engine.candidatesT9("74685442662").first().text)
    }

    @Test
    fun `nine key handles collisions and keeps results unique ranked and bounded`() {
        val engine = PinyinEngine(sampleLexicon())
        val hits = engine.candidatesT9("64", 2)
        assertEquals(2, hits.size)
        assertEquals("你", hits.first().text)
        assertTrue(hits.first().score >= hits.last().score)
        assertEquals(hits.size, hits.distinctBy { it.text }.size)
        val learned = engine.candidatesT9("64", 1) { if (it == "泥") 200 else 0 }
        assertEquals(listOf("泥"), learned.map { it.text })
        assertEquals(1, engine.candidatesT9("64426").count { it.text == "你好" })
    }

    @Test
    fun `nine key rejects invalid or excessive codes and nonpositive limits`() {
        val engine = PinyinEngine(sampleLexicon())
        for (code in listOf("", "1", "064", "64a", "64 ", "6".repeat(25))) {
            assertTrue(code, engine.candidatesT9(code).isEmpty())
        }
        assertTrue(engine.candidatesT9("64", 0).isEmpty())
        assertTrue(engine.candidates("ni", -1).isEmpty())
        assertEquals("", Lexicon.t9Of("ni3"))
    }

    @Test
    fun `keyboard keeps exact characters beyond the beam and filters only matching readings`() {
        val rows = (0..39).map { i ->
            W(1000 - i, ('一' + i).toString(), listOf("yan"), listOf("yan"))
        } + listOf(
            W(1, "妖", listOf("yao"), listOf("yao", "jiao")),
            W(5, "咽", listOf("yan"), listOf("yan", "ye")),
            W(6, "幺", listOf("yao"), listOf("yao", "yan")),
            W(100, "妖怪", listOf("yao", "guai"), listOf("yaoguai\tyg")),
            W(30, "羊", listOf("yang"), listOf("yang")),
        )
        val engine = PinyinEngine(lexicon(*rows.toTypedArray()))
        val result = engine.keyboardCandidates("926", t9 = true)
        val top = engine.candidatesT9("926", 24).map { it.text }
        assertEquals(24, top.size)
        assertEquals(top, result.words.take(24))
        assertEquals(result.words.distinct(), result.words)
        assertEquals(43, result.characters.size)
        assertEquals(setOf("yao", "yan"), result.byPinyin.keys)
        assertEquals(listOf("幺", "妖"), result.byPinyin["yao"])
        assertTrue("幺" in result.byPinyin.getValue("yan"))
        assertEquals("妖", result.words.last())
        val recent = result.personalized { if (it == "妖") WordUsage(1, System.currentTimeMillis()) else null }
        assertEquals("妖", recent.words.first())
        assertEquals("妖", recent.characters.first())
        assertEquals("妖", recent.byPinyin.getValue("yao").first())
        assertEquals(result.byPinyin["yan"], recent.byPinyin["yan"])
        assertEquals(result.words.toSet(), recent.words.toSet())
        assertTrue("咽" in engine.keyboardCandidates("yan", t9 = false).words)
        val learned = engine.keyboardCandidates("926", t9 = true) { if (it == "妖") 500 else 0 }
        assertEquals("妖", learned.words.first())
        assertEquals("妖", learned.byPinyin.getValue("yao").first())
        assertTrue(engine.keyboardCandidates("92", t9 = true).characters.isEmpty())
        assertTrue(engine.keyboardCandidates("9264824", t9 = true).characters.isEmpty())
    }

    @Test
    fun `packaged keyboard offers yao and all exact single characters on nine and full keys`() {
        val lex = java.io.File("src/main/assets/dict/dict.bin").inputStream().use { Lexicon.load(it) }
        val engine = PinyinEngine(lex)
        val result = engine.keyboardCandidates("926", t9 = true)
        assertEquals("要", result.words.first())
        assertEquals(engine.candidatesT9("926", 24).map { it.text }, result.words.take(24))
        assertTrue("妖" in result.words.take(24))
        assertTrue("妖" in result.byPinyin.getValue("yao").take(10))
        assertTrue("妖" !in result.byPinyin.getValue("yan"))
        assertTrue("妖" in engine.keyboardCandidates("yao", t9 = false).characters)
        assertEquals("你好", engine.keyboardCandidates("64426", t9 = true).words.first())
        assertEquals("wu", lex.charPinyin('妩'))

        val byReading = mutableMapOf<String, MutableSet<String>>()
        for (index in 0 until lex.size) {
            val entry = lex.entry(index)
            if (entry.word.length == 1) for (reading in entry.variants) {
                byReading.getOrPut(reading) { mutableSetOf() }.add(entry.word)
            }
        }
        for ((digits, readings) in byReading.keys.groupBy(Lexicon::t9Of)) {
            val nine = engine.keyboardCandidates(digits, t9 = true)
            assertEquals(digits, nine.words.distinct(), nine.words)
            assertEquals(digits, readings.flatMap { byReading.getValue(it) }.toSet(), nine.characters.toSet())
            assertTrue(digits, nine.words.containsAll(nine.characters))
            for (reading in readings) {
                val full = engine.keyboardCandidates(reading, t9 = false)
                assertEquals(reading, byReading[reading], full.characters.toSet())
                assertTrue(reading, full.words.containsAll(full.characters))
                assertEquals(reading, byReading[reading], nine.byPinyin.getValue(reading).toSet())
            }
        }
    }

    @Test
    fun `packaged dictionary resolves real keypad phrases and predicted continuations`() {
        val dir = java.io.File("src/main/assets/dict")
        val lex = dir.resolve("dict.bin").inputStream().use { Lexicon.load(it) }
        val engine = PinyinEngine(lex)
        assertTrue(lex.size >= 360_000)
        for ((digits, text) in mapOf("64426" to "你好", "746854" to "手机", "94664486" to "中国",
            "74685442662" to "手机号码", "64426744543" to "你好世界")) {
            val hits = engine.candidatesT9(digits, 24)
            assertEquals(digits, text, hits.first().text)
            assertEquals(hits.size, hits.distinctBy { it.text }.size)
            assertTrue(hits.zipWithNext().all { (a, b) -> a.score >= b.score })
        }
        assertEquals("你好", engine.candidates("nihao").first().text)
        assertEquals("中国", engine.candidates("zg").first().text)
        assertEquals("nihao", "你好".map { lex.charPinyin(it) }.joinToString(""))
        val assoc = dir.resolve("bigram.bin").inputStream().use { Associator.load(it) }
        assertEquals("世界", assoc.next("你好").first())
        assertEquals(listOf("号码", "支付"), assoc.next("手机", 2))
        assertTrue("大学" in assoc.next("北京"))
        val english = dir.resolve("en.bin").inputStream().use { EnglishEngine.load(it) }
        assertEquals(listOf("hello", "help"), english.complete("Hel", 2))
        assertEquals("world", english.complete("wor", 1).single())
        assertTrue(english.contains("keyboard"))
        assertEquals("with", english.complete("w", 1).single())
        assertTrue(english.complete("wor", -1).isEmpty())
    }


    @Test
    fun `recent correction beats frequency after restart but incomplete matches cannot take over`() {
        val now = 1_800_000_000_000L
        val stats = mapOf("你" to WordUsage(500, now - 1000), "泥" to WordUsage(1, now),
            "你好" to WordUsage(800, now + 100))
        val engine = PinyinEngine(sampleLexicon())
        for (key in listOf("ni", "64")) {
            val raw = engine.keyboardCandidates(key, key == "64")
            val recent = RecentChoices() // No in-memory spelling after restarting.
            val ranked = raw.personalized(recent, now, stats::get)
            assertEquals("泥", ranked.words.first())
            assertEquals("泥", ranked.characters.first())
            if (key == "64") assertEquals("泥", ranked.byPinyin.getValue("ni").first())
            assertEquals("你", raw.personalized(recent, now + 86_400_000L, stats::get).words.first())
        }
    }

    @Test
    fun `a learned phrase prefix stays on page one and still consumes only its own spelling`() {
        val rows = (0..20).map { i ->
            W(500 - i, "字${'一' + i}", listOf("zi", "yi"), listOf("ziyi\tzy"))
        }
        val engine = PinyinEngine(lexicon(*(rows + W(100, "好", listOf("hao"), listOf("hao"))).toTypedArray()))
        val raw = engine.keyboardCandidates("ziyihao", false)
        val choice = rows.last().word
        assertTrue(choice !in raw.words.take(9))
        val recent = RecentChoices()
        recent.record("ziyihao", choice, "hao", null)
        val ranked = raw.personalized(recent) { null }
        assertEquals(raw.words.first(), ranked.words.first())
        assertTrue(choice in ranked.words.take(5))
        assertEquals("hao", ranked.remaining(choice))
        assertEquals(raw.words.size, ranked.words.distinct().size)
        assertEquals(raw.words.toSet(), ranked.words.toSet())
        recent.clear()
        assertEquals(raw.words, raw.personalized(recent) { null }.words)
    }

    @Test
    fun `packaged vocabulary covers everyday terms and technical phrases without bogus readings`() {
        val lex = java.io.File("src/main/assets/dict/dict.bin").inputStream().use { Lexicon.load(it) }
        val engine = PinyinEngine(lex)
        for ((key, word) in mapOf(
            "weixin" to "微信", "weixinzhifu" to "微信支付", "biaoqingbao" to "表情包",
            "ciku" to "词库", "cihuibiao" to "词汇表", "shurufa" to "输入法",
            "jianpan" to "键盘", "liaotian" to "聊天", "kuai" to "快",
            "zhinengshouji" to "智能手机", "damoxing" to "大模型",
            "minglinghang" to "命令行", "yuyinzhuanwenzi" to "语音转文字",
            "tanchuchuangkou" to "弹出窗口", "feiyushurufa" to "飞语输入法",
            "zhonghuarenmingongheguo" to "中华人民共和国",
        )) {
            val exact = mutableSetOf<String>()
            lex.forEachExact(key) { exact.add(lex.word(it)) }
            assertTrue("$word absent from full spelling index", word in exact)
            assertEquals(key, word, engine.keyboardCandidates(key, false).words.first())
            assertTrue(key, word in engine.keyboardCandidates(Lexicon.t9Of(key), true).words)
        }
        for ((key, wrong) in mapOf("ciku" to "司库", "jianpan" to "肩膀")) {
            lex.forEachExact(key) { assertTrue(lex.word(it) != wrong) }
        }
        assertEquals("微信", engine.keyboardCandidates("wx", false).words.first())
        assertEquals("微信", engine.keyboardCandidates("weix", false).words.first())
        assertEquals("中国", engine.keyboardCandidates("zhongg", false).words.first())
        assertTrue("玥" in engine.keyboardCandidates("yue", false).characters)
    }

    @Test
    fun `english completion returns ranked prefixes`() {
        val bos = ByteArrayOutputStream()
        val out = DataOutputStream(bos)
        out.write("FIE1".toByteArray(Charsets.US_ASCII))
        val words = listOf("hello", "helmet", "help", "world")
        out.writeInt(words.size)
        words.forEach { out.writeUTF(it) }
        out.flush()
        val engine = EnglishEngine.load(ByteArrayInputStream(bos.toByteArray()))
        assertEquals(listOf("hello", "helmet", "help"), engine.complete("hel"))
        assertTrue(engine.contains("World"))
    }

    @Test
    fun `personal model outranks the corpus association`() {
        val bos = ByteArrayOutputStream()
        val out = DataOutputStream(bos)
        out.write("FIB1".toByteArray(Charsets.US_ASCII))
        out.writeInt(1)
        out.writeUTF("手机")
        out.writeByte(2)
        out.writeUTF("号码")
        out.writeInt(120)
        out.writeUTF("手机壳")
        out.writeInt(30)
        out.flush()
        val assoc = Associator.load(ByteArrayInputStream(bos.toByteArray()))

        assertEquals(listOf("号码", "手机壳"), assoc.next("手机"))

        assoc.user = object : UserModel {
            override fun wordCount(word: String): Int = 0
            override fun nextWords(prev: String, limit: Int): List<String> =
                if (prev == "手机") listOf("支付") else emptyList()
        }
        assertEquals(listOf("支付", "号码", "手机壳"), assoc.next("手机"))
        assertEquals(emptyList<String>(), assoc.next(""))
    }
}
