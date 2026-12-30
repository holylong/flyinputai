package ai.flyinput.keyboard.data

import ai.flyinput.keyboard.engine.Lexicon
import ai.flyinput.keyboard.engine.PinyinEngine
import ai.flyinput.keyboard.engine.RecentChoices
import ai.flyinput.keyboard.engine.WordUsage
import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertNull
import org.junit.Assert.assertTrue
import org.junit.Test
import java.io.File

class SpellingMemoryTest {
    private val now = 1_800_000_000_000L

    @Test fun `same code restores a completion ahead of an often used exact match after restart`() {
        val lexicon = File("src/main/assets/dict/dict.bin").inputStream().use { Lexicon.load(it) }
        val engine = PinyinEngine(lexicon)
        for ((code, word) in listOf("744746" to "事情", "shipin" to "视频号", "64426" to "你好吗", "nihao" to "你好吗")) {
            val raw = engine.keyboardCandidates(code, code.first().isDigit())
            val default = raw.words.first()
            assertTrue(code, word in raw.words)
            assertEquals("", raw.remaining(word))
            val usage = mapOf(default to WordUsage(500, now - 1), word to WordUsage(1, now))
            val memory = SpellingMemory()
            // Frequency alone should not promote longer completions over exact matches.
            assertEquals(code, default, raw.personalized(memory.recent, now, usage::get).words.first())
            val part = memory.recent.record(code, word, "", null, manual = true)!!
            val pick = SpellingMemory.confirmed(word, part).single()
            assertTrue(pick.key!!.matches(Regex("[0-9a-f]{64}")))
            val restarted = SpellingMemory()
            restarted.restore(pick.key, pick.word, now)
            val hits = raw.personalized(restarted.recent, now + 2 * RecentChoices.LIFETIME, usage::get)
            assertEquals(code, word, hits.words.first())
            assertEquals(hits.words.distinct(), hits.words)
            assertEquals("", hits.remaining(word))
            assertEquals(default, raw.personalized(restarted.recent, now + SpellingMemory.WINDOW, usage::get).words.first())
            restarted.clear()
            assertEquals(default, raw.personalized(restarted.recent, now, usage::get).words.first())
        }
    }

    @Test fun `latest correction wins once and preceding homophones remain in recency order`() {
        val raw = PinyinEngine.KeyboardCandidates(listOf("食品", "视频", "饰品"), emptyList(), emptyMap(), input = "shipin")
        val memory = SpellingMemory()
        val stats = mapOf("食品" to WordUsage(800, now - 60), "视频" to WordUsage(1, now), "饰品" to WordUsage(1, now - 1))
        val hits = raw.personalized(memory.recent, now, stats::get)
        assertEquals(listOf("视频", "饰品", "食品"), hits.words)
        // Two picks with the same millisecond timestamp must follow the last explicit choice.
        val key = SpellingMemory.confirmed("视频", memory.recent.record("shipin", "视频", "", null)).single().key!!
        val restarted = SpellingMemory()
        restarted.restore(key, "视频", now)
        restarted.restore(key, "食品", now)
        assertEquals("食品", raw.personalized(restarted.recent, now, stats::get).words.first())
        val anotherLayout = stats + ("饰品" to WordUsage(2, now + 1))
        assertEquals("饰品", raw.personalized(restarted.recent, now + 1, anotherLayout::get).words.first())
    }

    @Test fun `partial picks save only consumed keys and fully confirmed phrases can escape the beam`() {
        val live = SpellingMemory()
        val first = live.recent.record("nihao", "旎", "hao", null, manual = true)!!
        val left = SpellingMemory.confirmed("旎", first).single()
        val restarted = SpellingMemory()
        restarted.restore(left.key!!, left.word, now)
        assertEquals("旎", restarted.recent.last("ni", now))
        assertNull(restarted.recent.last("nihao", now))
        assertNull(restarted.recent.last("hao", now))
        val second = live.recent.record("hao", "皓", "", first)!!
        val pieces = SpellingMemory.confirmed("皓", second)
        assertEquals(listOf("皓", "旎皓"), pieces.map { it.word })
        pieces.forEach { restarted.restore(it.key!!, it.word, now + 1) }
        assertEquals("皓", restarted.recent.last("hao", now + 1))
        val raw = PinyinEngine.KeyboardCandidates(listOf("你好"), emptyList(), emptyMap(), input = "nihao")
        assertEquals(listOf("旎皓", "你好"), raw.personalized(restarted.recent, now + 1) { null }.words)
        live.clear()
        val afterClear = live.recent.record("hao", "皓", "", first)!!
        assertEquals("皓", SpellingMemory.confirmed("皓", afterClear).single().word)
    }

    @Test fun `predictions literals and inferred joins do not generate persistent spelling choices`() {
        val recent = SpellingMemory().recent
        assertNull(SpellingMemory.confirmed("世界", null).single().key)
        assertNull(recent.record("nihao", "nihao", "", null))
        assertNull(recent.record("nihao", "你", "changed", null))
        val first = recent.record("ni", "旎", "", null, manual = true)!!
        val next = recent.record("hao", "皓", "", first)!!
        assertFalse(SpellingMemory.confirmed("皓", next).any { it.word == "旎皓" })
    }

    @Test fun `memory is bounded and refreshing a code protects it from eviction`() {
        val memory = SpellingMemory()
        fun key(code: String) = SpellingMemory.confirmed("词", RecentChoices().record(code, "词", "", null)).single().key!!
        val first = key("ci")
        memory.restore(first, "词", now)
        memory.restore(key("24"), "词", now)
        repeat(SpellingMemory.LIMIT - 2) { memory.restore("key$it", "字", now) }
        memory.restore(first, "次", now + 1)
        memory.restore(key("zi"), "字", now + 2)
        assertEquals("次", memory.recent.last("ci", now + 3))
        assertNull(memory.recent.last("24", now + 3))
        assertEquals("字", memory.recent.last("zi", now + 3))
    }
}
