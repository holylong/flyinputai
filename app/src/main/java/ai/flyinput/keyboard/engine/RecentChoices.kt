package ai.flyinput.keyboard.engine

/** Live corrections and inferred joins stay in memory. Android can also recall a confirmed
 * choice for this code, without saving a spelling or the editor's unfinished suffix. */
class RecentChoices internal constructor(
    internal val lifetime: Long,
    private val recall: ((String) -> Choice?)?,
) {
    constructor() : this(LIFETIME, null)

    internal data class Choice(val word: String, val time: Long)
    private val choices = linkedMapOf<String, Choice>()
    private var generation = 0L

    /** Owned by one editor. A finished selection is eligible to form one short pair with the
     * next selection. An unfinished one is valid only while the original suffix is untouched. */
    class Part internal constructor(
        internal val code: String,
        internal val pieceCode: String,
        internal val word: String,
        internal val remaining: String,
        internal val manual: Boolean,
        internal val time: Long,
        internal val generation: Long,
    ) {
        fun finished() = remaining.isEmpty()
        fun assembled(lastPiece: String) = word.takeIf { finished() && it != lastPiece }
    }

    @Synchronized internal fun choice(code: String, now: Long): Choice? =
        (choices[code] ?: recall?.invoke(code))?.takeIf { now - it.time < lifetime }

    internal fun last(code: String, now: Long) = choice(code, now)?.word

    @Synchronized internal fun preferredPrefix(input: String, prefixes: Map<String, Int>, now: Long): Choice? {
        if (prefixes.isEmpty() || choices.isEmpty()) return null
        var latest: Choice? = null
        for (cut in input.length - 1 downTo 1) {
            val selected = choices[input.take(cut)] ?: continue
            if (prefixes[selected.word] != cut || now - selected.time >= lifetime) continue
            if (latest == null || selected.time > latest.time) latest = selected
        }
        return latest
    }

    @Synchronized fun clear() {
        choices.clear()
        generation++
    }

    private fun put(key: String, text: String, now: Long) {
        choices.remove(key)
        choices[key] = Choice(text, now)
        if (choices.size > 256) choices.remove(choices.keys.first())
    }

    // A continuation only belongs to its own preceding word, never to an unrelated pinyin code.
    @Synchronized fun recordNext(previous: String, word: String) {
        if (previous.isNotEmpty() && word.isNotEmpty()) put(".$previous", word, System.currentTimeMillis())
    }

    fun next(previous: String) = last(".$previous", System.currentTimeMillis())

    /** Record a confirmed pick. Manually composed phrases may be outside the dictionary and
     * sentence beam. Only add alternate spellings when their readings agree with what was typed. */
    @Synchronized fun record(
        input: String, word: String, remaining: String, previous: Part?,
        manual: Boolean = false, lexicon: Lexicon? = null,
    ): Part? {
        if (input.length <= remaining.length || !input.endsWith(remaining) ||
            word.isEmpty() || !word.all { it in '\u3400'..'\u9fff' }) return null
        val now = System.currentTimeMillis()
        val code = input.dropLast(remaining.length)
        put(code, word, now)
        val prior = previous?.takeIf { it.generation == generation }
        val partial = prior?.takeIf { !it.finished() && it.remaining == input }
        val current = Part(partial?.code.orEmpty() + code, code, partial?.word.orEmpty() + word,
            remaining, manual || partial != null, now, generation)
        if (!current.finished()) return current

        if (partial != null) {
            rememberPhrase(current.code, current.word, lexicon, now)
        } else if (prior != null && prior.finished() && now - prior.time in 0..15_000L &&
            (manual || prior.manual) && prior.word.length + word.length <= 6 &&
            prior.code.first().isDigit() == code.first().isDigit()) {
            // Also handle two separately committed chunks. Do not infer phrases from a run
            // of space-key defaults or replace an explicit choice with an inferred join.
            val joined = prior.code + code
            if (last(joined, now) == null) rememberPhrase(joined, prior.word + word, lexicon, now)
        }
        return current
    }

    private fun rememberPhrase(code: String, phrase: String, lexicon: Lexicon?, now: Long) {
        put(code, phrase, now)
        if (lexicon == null) return
        val syllables = phrase.map { lexicon.charPinyin(it) ?: return }
        val full = syllables.joinToString("")
        val digits = Lexicon.t9Of(full)
        val initials = syllables.joinToString("") { it.take(1) }
        if (code != full && code != digits && code != initials) return
        for (alias in listOf(full, digits, initials)) {
            if (last(alias, now) == null) put(alias, phrase, now)
        }
    }

    internal companion object {
        const val LIFETIME = 86_400_000L
    }
}
