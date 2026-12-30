package ai.flyinput.keyboard.engine

import kotlin.math.ln
import kotlin.math.min

/** Full pinyin, initial-letter abbreviations and 9-key codes share a word-level beam search. */
class PinyinEngine(private val lex: Lexicon) {

    data class Candidate(val text: String, val score: Double, val completion: Boolean = false)

    class KeyboardCandidates(
        private val whole: List<String>,
        val characters: List<String>,
        val byPinyin: Map<String, List<String>>,
        private val completions: Set<String> = emptySet(),
        private val prefixes: Map<String, Int> = emptyMap(),
        private val input: String = "",
        private val preferredPrefix: String? = null,
        private val lexicon: Lexicon? = null,
        // Exact single-character key first, then each viable first syllable, longest first.
        val characterKeys: List<String> = emptyList(),
    ) {
        val words: List<String> = if (prefixes.isEmpty()) whole else buildList {
            // Don't push common whole-key hits out of the decoder's top results (e.g. 妖 at 926).
            // Otherwise offer both phrases and single characters on the first page.
            val lead = if (characters.isEmpty()) 5 else KEYBOARD_BEAM
            addAll(whole.take(lead))
            if (preferredPrefix != null) add(minOf(size, 3), preferredPrefix)
            val preview = linkedSetOf<String>()
            if (characters.isNotEmpty()) {
                // A long list for xia + n must not bury every xi + an choice hundreds of rows down.
                val shown = IntArray(input.length)
                for ((word, cut) in prefixes) {
                    if (word != preferredPrefix && shown[cut]++ < 9) preview.add(word)
                }
            } else {
                val available = prefixes.keys.asSequence().filter { it != preferredPrefix }
                available.filter { it.length > 1 }.take(2).toCollection(preview)
                val slots = if (preferredPrefix == null) 4 else 3
                available.filter { it.length == 1 }.take(slots - preview.size).toCollection(preview)
            }
            addAll(preview)
            addAll(whole.drop(lead))
            prefixes.keys.filterTo(this) { it != preferredPrefix && it !in preview }
        }

        val firstSyllable: String? get() = characterKeys.firstOrNull { it != input }

        /** Consume the matched key, not a spelling guessed from the glyph's primary reading. */
        fun remaining(word: String): String = prefixes[word]?.let { input.drop(it) }.orEmpty()

        fun personalized(now: Long = System.currentTimeMillis(), usage: (String) -> WordUsage?) =
            personalized(null, now, usage)

        /** Rank whole results, including multi-segment phrases and off-page characters. Never
         * multiply the bonus by the number of paths, syllables or readings in the beam. */
        fun personalized(
            recent: RecentChoices?,
            now: Long = System.currentTimeMillis(),
            usage: (String) -> WordUsage?,
        ): KeyboardCandidates {
            val scores = HashMap<String, Double>()
            val fresh = HashMap<String, Long>()
            val cutoff = now - (recent?.lifetime ?: RecentChoices.LIFETIME)
            // Same-code memory can recall a completion or an assembled phrase outside the beam.
            // For a different code, only *complete* matches can override it. Learning 你好
            // at nihao must not displace 你 at ni unless 你好 was actually chosen there.
            val explicit = recent?.choice(input, now)
            var preferred = explicit?.word
            var latest = explicit?.time ?: 0L
            for ((index, word) in whole.withIndex()) {
                val row = usage(word) ?: continue
                val completion = word in completions
                if (recent != null && !completion && row.count > 0 && row.lastUsed > cutoff) {
                    fresh[word] = row.lastUsed
                    if (row.lastUsed > latest) {
                        latest = row.lastUsed
                        preferred = word
                    }
                }
                val learned = row.weight(now)
                val score = if (completion) minOf(0.99, learned) else learned
                if (score > 1.0 / (index + 1)) scores[word] = score
            }
            // The same persisted picks can promote a prefix across layouts and recover an
            // assembled phrase. A prefix alone must never become the space-key default.
            var fragment = recent?.preferredPrefix(input, prefixes, now)
            if (recent != null && prefixes.isNotEmpty()) {
                val left = mutableMapOf<Int, RecentChoices.Choice>()
                for ((word, cut) in prefixes) {
                    val row = usage(word) ?: continue
                    if (row.count <= 0 || row.lastUsed <= (left[cut]?.time ?: cutoff)) continue
                    val choice = RecentChoices.Choice(word, row.lastUsed)
                    left[cut] = choice
                    if (choice.time > (fragment?.time ?: cutoff)) fragment = choice
                }
                if (explicit == null) preferred = confirmedPair(left, cutoff, latest, usage) ?: preferred
            }
            val prefix = fragment?.word?.takeUnless { it == preferred }
            if (scores.isEmpty() && prefix == null && preferred == null) return this
            whole.forEachIndexed { index, word -> scores.putIfAbsent(word, 1.0 / (index + 1)) }
            // When alternating between homophones keep the preceding pick close too, including
            // within a reading tab like yao when the overall winner belongs to yan (both 926).
            val order = compareByDescending<String> { it == preferred }
                .thenByDescending { fresh[it] ?: 0L }
                .thenByDescending { scores.getValue(it) }
            val ranked = whole.sortedWith(order)
            val full = if (preferred != null && preferred !in whole) listOf(preferred) + ranked else ranked
            val partial = if (preferred != null && preferred in prefixes) prefixes - preferred else prefixes
            return KeyboardCandidates(full, characters.sortedWith(order), byPinyin.mapValues { it.value.sortedWith(order) },
                completions, partial, input, prefix, lexicon, characterKeys)
        }

        /** A rare name assembled from two picks may be absent from the sentence beam after
         * restart. Try the latest selected pieces at each valid cut. Require a usage record
         * for the entire result as well, so merely using the two pieces cannot invent a name. */
        private fun confirmedPair(
            left: Map<Int, RecentChoices.Choice>, cutoff: Long, latest: Long, usage: (String) -> WordUsage?,
        ): String? {
            val lex = lexicon ?: return null
            var best: String? = null
            var newest = maxOf(latest, cutoff)
            for ((cut, first) in left) {
                val suffix = input.drop(cut)
                var last: String? = null
                var lastTime = cutoff
                fun consider(index: Int) {
                    val word = lex.word(index)
                    val time = usage(word)?.lastUsed ?: return
                    if (time > lastTime) {
                        last = word
                        lastTime = time
                    }
                }
                if (input.first().isDigit()) lex.forEachExactT9(suffix, ::consider)
                else lex.forEachExact(suffix, ::consider)
                val phrase = first.word + (last ?: continue)
                val time = usage(phrase)?.lastUsed ?: continue
                if (time > newest) {
                    best = phrase
                    newest = time
                }
            }
            return best
        }
    }

    /** Dictionary hits and spelling boundaries are independent of the bounded sentence beam. */
    private class Matches(val length: Int) {
        val starts = Array(length + 1) { linkedMapOf<Int, Double>() }
        val edges = Array(length) { BooleanArray(length + 1) }

        fun prefixLengths(): List<Int> = buildList {
            val valid = BooleanArray(length + 1)
            valid[length] = true
            for (cut in length - 1 downTo 1) {
                // A cut is usable only if its entire suffix can be spelled, not just its next syllable.
                valid[cut] = (cut + 1..length).any { edges[cut][it] && valid[it] }
                if (valid[cut] && starts[cut].isNotEmpty()) add(cut)
            }
        }
    }

    fun keyboardCandidates(
        input: String,
        t9: Boolean,
        userWordCount: (String) -> Int = { 0 },
    ): KeyboardCandidates {
        if (input.length !in 1..(if (t9) MAX_T9_LENGTH else MAX_PINYIN_LENGTH)) {
            return KeyboardCandidates(emptyList(), emptyList(), emptyMap())
        }
        val key = input.lowercase()
        val matches = Matches(key.length)
        val top = decode(key, t9, KEYBOARD_BEAM, userWordCount, matches)
        val exact = matches.starts.last().entries.sortedByDescending { it.value }
        val characters = ArrayList<String>()
        val groups = mutableMapOf<String, MutableList<String>>()
        val words = top.mapTo(linkedSetOf()) { it.text }
        val completions = top.filter { it.completion }.mapTo(hashSetOf()) { it.text }
        for ((index, _) in exact) {
            val word = lex.word(index)
            words.add(word)
            completions.remove(word)
            val entry = lex.character(index) ?: continue
            characters.add(entry.word)
            if (t9) for (reading in entry.variants) {
                if (Lexicon.t9Of(reading) == key) groups.getOrPut(reading) { ArrayList() }.add(entry.word)
            }
        }
        if (completions.size == words.size) completions.clear()
        // A complete syllable need not preclude a split: xian, xi + an and xia + n.
        // For a duplicated glyph the bar prefers the longest reading. The picker offers all cuts.
        val characterKeys = mutableListOf<String>()
        if (characters.isNotEmpty()) characterKeys.add(key)
        val prefixes = linkedMapOf<String, Int>()
        for (cut in matches.prefixLengths()) {
            var hasCharacter = false
            for ((index, _) in matches.starts[cut].entries.sortedByDescending { it.value }) {
                val word = lex.word(index)
                if (word.length == 1) hasCharacter = true
                if (word !in words) prefixes.putIfAbsent(word, cut)
            }
            if (hasCharacter) characterKeys.add(key.take(cut))
        }
        return KeyboardCandidates(words.toList(), characters, groups, completions, prefixes, key,
            lexicon = lex, characterKeys = characterKeys)
    }

    fun candidates(
        input: String,
        maxCandidates: Int = 30,
        userWordCount: (String) -> Int = { 0 },
    ): List<Candidate> = decode(input.lowercase(), false, maxCandidates, userWordCount)

    /** The codes are full spellings (64426 → 你好), including a possible partial last word. */
    fun candidatesT9(
        digits: String,
        maxCandidates: Int = 30,
        userWordCount: (String) -> Int = { 0 },
    ): List<Candidate> = decode(digits, true, maxCandidates, userWordCount)

    private fun decode(
        input: String,
        t9: Boolean,
        maxCandidates: Int,
        userWordCount: (String) -> Int,
        matches: Matches? = null,
    ): List<Candidate> {
        if (maxCandidates <= 0 || input.isEmpty() || input.length > MAX_PINYIN_LENGTH) return emptyList()
        if (t9 && (input.length > MAX_T9_LENGTH || input.any { it !in '2'..'9' })) return emptyList()
        val len = input.length
        val beams = Array(len + 1) { ArrayList<Candidate>() }
        beams[0].add(Candidate("", 0.0))
        for (pos in input.indices) {
            val from = beams[pos]
            if (from.isEmpty()) continue

            // Each slice has the same matches and learning score for every path reaching pos.
            // Scan and score it once, not once per hypothesis (especially expensive for T9).
            var hasExactSpelling = false
            fun extend(index: Int, end: Int, penalty: Double, completion: Boolean = false) {
                val word = lex.word(index)
                val count = userWordCount(word)
                val boost = if (count > 0) min(USER_BOOST_CAP, USER_BOOST_K * ln(1.0 + count)) else 0.0
                var delta = ln(lex.frequency(index) + 1.0) - SEGMENT_PENALTY - penalty + boost
                if (!completion && end == len && penalty == 0.0) hasExactSpelling = true
                if (completion) {
                    // E.g. 聊天 should beat 聊天窗口, without suppressing 微信 while typing weix.
                    delta -= if (hasExactSpelling) EXTRA_SYLLABLE_PENALTY else PARTIAL_PENALTY
                }
                val character = lex.character(index)
                if (character != null && character.variants.size > 1) {
                    // A rare reading of a common character (会 at kuai) should remain reachable
                    // without drowning out 快. Apply this to segments and completions as well.
                    val spelling = character.variants[0]
                    val primary = if (t9) Lexicon.t9Of(spelling) else spelling
                    if ((!completion && primary.length != end - pos) ||
                        !primary.regionMatches(0, input, pos, end - pos)) delta -= SECONDARY_READING_PENALTY
                }
                if (matches != null && !completion) {
                    if (penalty == 0.0) matches.edges[pos][end] = true
                    if (pos == 0 && (penalty == 0.0 || end == len)) {
                        val hits = matches.starts[end]
                        if (delta > (hits[index] ?: Double.NEGATIVE_INFINITY)) hits[index] = delta
                    }
                }
                val to = beams[end]
                val limit = if (end == len) maxCandidates else BEAM
                for (path in from) {
                    val score = path.score + delta
                    // Both beams are sorted. All remaining paths will also miss this cutoff.
                    if (to.size == limit && score <= to.last().score) break
                    val text = path.text + word
                    val duplicate = to.indexOfFirst { it.text == text }
                    if (duplicate >= 0) {
                        if (to[duplicate].score >= score) continue
                        to.removeAt(duplicate)
                    }
                    if (to.size == limit) to.removeAt(to.lastIndex)
                    var insert = to.size
                    while (insert > 0 && to[insert - 1].score < score) insert--
                    to.add(insert, Candidate(text, score, completion))
                }
            }

            for (end in pos + 1..min(len, pos + MAX_KEY_LEN)) {
                val key = input.substring(pos, end)
                if (t9) {
                    lex.forEachExactT9(key) { extend(it, end, 0.0) }
                } else {
                    lex.forEachExact(key) { extend(it, end, 0.0) }
                    if (key.length >= 2) {
                        lex.forEachExactInitial(key) { extend(it, end, ABBREV_PENALTY) }
                    }
                }
            }
            val tail = input.substring(pos)
            if (t9) {
                lex.forEachPrefixT9(tail, PREFIX_LIMIT) { extend(it, len, 0.0, completion = true) }
            } else {
                lex.forEachPrefix(tail, PREFIX_LIMIT) { extend(it, len, 0.0, completion = true) }
                if (tail.length >= 2) {
                    lex.forEachPrefixInitial(tail, PREFIX_LIMIT) {
                        extend(it, len, ABBREV_PENALTY, completion = true)
                    }
                }
            }
        }
        return beams[len]
    }

    companion object {
        const val MAX_T9_LENGTH = 24
        const val MAX_PINYIN_LENGTH = 48
        private const val BEAM = 12
        private const val KEYBOARD_BEAM = 24
        private const val MAX_KEY_LEN = MAX_PINYIN_LENGTH
        private const val PREFIX_LIMIT = Lexicon.PREFIX_LIMIT
        // Prefer longer dictionary words to concatenations of unrelated common characters.
        private const val SEGMENT_PENALTY = 18.0
        private const val ABBREV_PENALTY = 3.0
        private const val SECONDARY_READING_PENALTY = 6.0
        private const val EXTRA_SYLLABLE_PENALTY = 4.0
        private const val PARTIAL_PENALTY = 0.5
        private const val USER_BOOST_K = 1.8
        private const val USER_BOOST_CAP = 14.0
    }
}
