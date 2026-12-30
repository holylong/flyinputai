package ai.flyinput.desktop

import ai.flyinput.keyboard.engine.Associator
import ai.flyinput.keyboard.engine.EnglishEngine
import ai.flyinput.keyboard.engine.Lexicon
import ai.flyinput.keyboard.engine.PinyinEngine
import ai.flyinput.keyboard.engine.RecentChoices
import ai.flyinput.keyboard.engine.WordUsage

/** Shared immutable indexes. No focus, composition or personal data in the dictionary. */
internal class Dictionary {
    private fun resource(name: String) = checkNotNull(javaClass.getResourceAsStream("/dict/$name.bin")) {
        "Missing dictionary: $name.bin"
    }

    val lexicon = resource("dict").use(Lexicon::load)
    val pinyin = PinyinEngine(lexicon)
    val english = resource("en").use(EnglishEngine::load)
    val associations = resource("bigram").use(Associator::load)
}

internal interface SelectionHistory {
    val recent: RecentChoices?
    fun usage(word: String): WordUsage?
    fun record(word: String)
}

/** Optional, bounded history for the standalone editor only. Never persisted or shared with IBus. */
internal class SessionHistory(private val lexicon: Lexicon) : SelectionHistory {
    private val entries = linkedMapOf<String, WordUsage>()
    private val choices = RecentChoices()
    override val recent get() = choices.takeIf { enabled }
    var enabled = false
        set(value) {
            if (!value) {
                entries.clear()
                choices.clear()
            }
            field = value
        }

    override fun usage(word: String) = entries[word]
    fun count(word: String) = entries[word]?.count ?: 0

    override fun record(word: String) {
        if (!enabled) return
        entries[word] = WordUsage((entries.remove(word)?.count ?: 0) + 1, System.currentTimeMillis())
        if (entries.size > 300) entries.remove(entries.keys.first())
    }

    fun find(query: String): List<String> {
        val text = query.trim().lowercase()
        return entries.keys.reversed().filter { word ->
            text in word.lowercase() || text in word.map { lexicon.charPinyin(it) ?: it }.joinToString("")
        }
    }
}
