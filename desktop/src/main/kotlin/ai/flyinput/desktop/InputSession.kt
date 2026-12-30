package ai.flyinput.desktop

import ai.flyinput.keyboard.engine.PinyinEngine
import ai.flyinput.keyboard.engine.RecentChoices

internal enum class Mode(val title: String) { PINYIN("全拼"), T9("九键"), ENGLISH("英文") }

/** A page, not the entire list of hundreds of homophones. Indices in the page start at zero. */
internal data class InputView(
    val mode: Mode,
    val code: String,
    val readings: List<String>,
    val filter: String,
    val words: List<String>,
    val labels: String,
    val selected: Int,
    val page: Int,
    val pages: Int,
)

/** One per editor/IBus engine. press returns null for a key the host should handle, "" for a
 * consumed key with no commit, or the exact text to insert at the current selection. */
internal class InputSession(private val dict: Dictionary, private val history: SelectionHistory? = null) {
    private var chinese = Mode.PINYIN
    var mode = chinese
        private set
    private var code = ""
    private var matches: PinyinEngine.KeyboardCandidates? = null
    private var part: RecentChoices.Part? = null
    private var associationFor = ""
    private var all = emptyList<String>()
    private var groups = emptyMap<String, List<String>>()
    private var filter = ""
    private var cursor = -1
    private val words get() = groups[filter] ?: all
    private val start get() = cursor.coerceAtLeast(0) / PAGE_SIZE * PAGE_SIZE
    private val labels get() = if (mode == Mode.T9) "asdfghjkl" else "123456789"
    val composing get() = code.isNotEmpty()

    fun view() = InputView(mode, code, groups.keys.toList(), filter,
        words.subList(start, minOf(start + PAGE_SIZE, words.size)), labels, cursor - start,
        start / PAGE_SIZE + 1, (words.size + PAGE_SIZE - 1) / PAGE_SIZE)

    fun reset() {
        code = ""
        matches = null
        part = null
        associationFor = ""
        all = emptyList()
        groups = emptyMap()
        filter = ""
        cursor = -1
    }

    fun switchTo(target: Mode): String {
        val pending = code
        reset()
        mode = target
        if (target != Mode.ENGLISH) chinese = target
        return pending
    }

    private fun decode(input: String) {
        val previous = part?.takeIf { it.finished() && input.startsWith(code) }
        reset()
        part = previous
        if (input.isEmpty()) return
        code = input
        if (mode == Mode.ENGLISH) {
            val completions = dict.english.complete(input, PAGE_SIZE - 1).map { word ->
                when {
                    input.length > 1 && input.all(Char::isUpperCase) -> word.uppercase()
                    input.first().isUpperCase() -> word.replaceFirstChar(Char::uppercaseChar)
                    else -> word
                }
            }
            all = listOf(input) + completions
        } else {
            val raw = dict.pinyin.keyboardCandidates(code, mode == Mode.T9)
            val hits = if (history == null) raw else raw.personalized(history.recent, usage = history::usage)
            matches = hits
            all = hits.words.ifEmpty { listOf(code) }
            groups = hits.byPinyin
        }
        cursor = 0
    }

    fun filterBy(reading: String) {
        if (reading.isNotEmpty() && reading !in groups) return
        filter = reading
        cursor = if (composing) 0 else -1
    }

    fun refreshRanking() {
        part = null
        if (associationFor.isNotEmpty()) {
            showAssociations(associationFor)
            return
        }
        if (!composing || mode == Mode.ENGLISH) return
        val reading = filter
        decode(code)
        filterBy(reading)
    }

    private fun showAssociations(previous: String) {
        associationFor = previous
        val options = dict.associations.next(previous, PAGE_SIZE)
        val chosen = history?.recent?.next(previous)
        all = if (chosen == null || chosen !in options) options else listOf(chosen) + (options - chosen)
    }

    private fun commit(index: Int): String {
        val word = words[index]
        val remaining = matches?.remaining(word).orEmpty()
        if (word != code) history?.record(word)
        val recent = history?.recent
        if (associationFor.isNotEmpty()) recent?.recordNext(associationFor, word)
        val selected = if (matches == null) null else recent?.record(code, word, remaining, part,
            manual = word != all.firstOrNull(), lexicon = dict.lexicon)
        if (remaining.isNotEmpty()) {
            decode(remaining)
            part = selected
            return word
        }
        selected?.assembled(word)?.let { history?.record(it) }
        reset()
        // Predictions are passive until explicitly activated. Never steal a following space or digit.
        part = selected
        if (mode != Mode.ENGLISH) showAssociations(word)
        return word
    }

    fun pick(position: Int): String? {
        if (position !in 0 until PAGE_SIZE || start + position >= words.size) return null
        return commit(start + position)
    }

    /** Punctuation, overflow and copy confirm the tail too, even when the cursor is on a prefix. */
    fun commitPending(): String = buildString {
        while (composing) append(commit(cursor))
    }

    private fun literal(value: String): String {
        val pending = commitPending()
        reset()
        return pending + value
    }

    fun press(key: String): String? {
        when (key) {
            "RefreshRanking" -> { refreshRanking(); return "" }
            "Reset", "Escape" -> {
                val active = composing || words.isNotEmpty()
                reset()
                return if (active) "" else null
            }
            "ToggleLanguage" -> return switchTo(if (mode == Mode.ENGLISH) chinese else Mode.ENGLISH)
            "ToggleLayout" -> return switchTo(if (chinese == Mode.T9) Mode.PINYIN else Mode.T9)
            "BackSpace" -> if (composing) {
                decode(code.dropLast(1))
                return ""
            }
            "Return" -> if (composing) return code.also { reset() }
            " " -> if (cursor >= 0) return commit(cursor) + if (mode == Mode.ENGLISH) " " else ""
            "Tab" -> if (composing) {
                // Do not move the host caret while its composition is still open.
                if (mode != Mode.T9) return commit(cursor)
                val readings = listOf("") + groups.keys
                filterBy(readings[(readings.indexOf(filter) + 1) % readings.size])
                return ""
            }
            "Page_Up", "Page_Down", "-", "=" -> if (composing) {
                // English completions fit on one page. Keep hyphenated words and assignments intact.
                if (mode == Mode.ENGLISH && key.length == 1) return literal(key)
                val step = if (key == "Page_Up" || key == "-") -PAGE_SIZE else PAGE_SIZE
                if (start + step in words.indices) cursor = start + step
                return ""
            }
            "Left", "Right", "Up", "Down" -> if (cursor >= 0 || (key == "Down" && words.isNotEmpty())) {
                val step = if (key == "Left" || key == "Up") -1 else 1
                cursor = (cursor + step).coerceIn(0, words.lastIndex)
                return ""
            }
        }
        val ch = key.singleOrNull()
        if (ch != null) {
            if (cursor >= 0 && ch in labels) return pick(labels.indexOf(ch)) ?: ""
            val isCode = when (mode) {
                Mode.PINYIN -> ch in 'a'..'z'
                Mode.T9 -> ch in '2'..'9'
                Mode.ENGLISH -> ch in 'a'..'z' || ch in 'A'..'Z'
            }
            if (isCode) {
                val limit = if (mode == Mode.T9) PinyinEngine.MAX_T9_LENGTH else PinyinEngine.MAX_PINYIN_LENGTH
                val prefix = if (code.length >= limit) commitPending() else ""
                decode(code + ch)
                return prefix
            }
            if (mode != Mode.ENGLISH) punctuation[ch]?.let { return literal(it) }
            if (composing) return literal(key)
        }
        if (composing) return null
        reset()
        return null
    }

    companion object {
        const val PAGE_SIZE = 9
        private val punctuation = mapOf(',' to "，", '.' to "。", '!' to "！", '?' to "？", ':' to "：",
            ';' to "；", '(' to "（", ')' to "）", '<' to "《", '>' to "》", '\\' to "、")
    }
}
