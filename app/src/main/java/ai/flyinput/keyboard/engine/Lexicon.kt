package ai.flyinput.keyboard.engine

import java.io.DataInputStream
import java.io.InputStream
import java.nio.ByteBuffer

/** Full spellings and initials share the same variant order. */
class WordEntry(
    @JvmField val word: String,
    @JvmField val freq: Int,
    @JvmField val variants: Array<String>,
    @JvmField val initials: Array<String>,
)

/** Immutable FID3 dictionary. Search directly in the packed readings. Only single characters
 * need all their readings on the hot path (for the picker and pronunciation disambiguation). */
class Lexicon private constructor(
    private val data: ByteArray,
    private val offsets: IntArray,
    singleCount: Int,
    private val full: Index,
    private val initials: Index,
    private val keypad: Index,
) {
    private class Index(val refs: IntArray, val frequent: Map<String, IntArray>)
    val size: Int get() = offsets.size
    private val buffer = ByteBuffer.wrap(data)
    private val singles = Array(singleCount) { readEntry(it) }
    private val charIndex by lazy { singles.associate { it.word.single() to it.variants.first() } }

    fun charPinyin(ch: Char): String? = charIndex[ch]

    fun entry(index: Int): WordEntry = character(index) ?: readEntry(index)
    internal fun character(index: Int): WordEntry? = singles.getOrNull(index)
    internal fun frequency(index: Int) = buffer.getInt(offsets[index])
    internal fun word(index: Int): String = character(index)?.word ?: readWord(offsets[index])

    // The builder restricts words to BMP Chinese characters (three UTF-8 bytes per character).
    private fun readWord(offset: Int) = String(data, offset + 5, 3 * data[offset + 4], Charsets.UTF_8)

    private fun readEntry(index: Int): WordEntry {
        val offset = offsets[index]
        val word = readWord(offset)
        var p = offset + 5 + word.length * 3
        val count = data[p++].toInt()
        val abbrev = Array(count) { "" }
        val readings = Array(count) { i ->
            val n = data[p++].toInt()
            val spelling = String(data, p, n, Charsets.US_ASCII)
            p += n
            abbrev[i] = String(data, p, word.length, Charsets.US_ASCII)
            p += word.length
            spelling
        }
        return WordEntry(word, frequency(index), readings, abbrev)
    }

    fun forEachExact(key: String, visit: (Int) -> Unit) = scan(full, key, true, Int.MAX_VALUE, visit)
    fun forEachExactInitial(key: String, visit: (Int) -> Unit) = scan(initials, key, true, Int.MAX_VALUE, visit)
    fun forEachExactT9(key: String, visit: (Int) -> Unit) = scan(keypad, key, true, Int.MAX_VALUE, visit)
    fun forEachPrefix(key: String, limit: Int, visit: (Int) -> Unit) = scan(full, key, false, limit, visit)
    fun forEachPrefixInitial(key: String, limit: Int, visit: (Int) -> Unit) = scan(initials, key, false, limit, visit)
    fun forEachPrefixT9(key: String, limit: Int, visit: (Int) -> Unit) = scan(keypad, key, false, limit, visit)

    private fun scan(index: Index, key: String, exact: Boolean, limit: Int, visit: (Int) -> Unit) {
        if (!exact && limit <= PREFIX_LIMIT) {
            index.frequent[key]?.let { rows ->
                for (i in 0 until limit) visit(rows[i])
                return
            }
        }
        val refs = index.refs
        var lo = 0
        var hi = refs.size
        while (lo < hi) {
            val mid = (lo + hi) ushr 1
            if (compare(index, refs[mid], key, true) < 0) lo = mid + 1 else hi = mid
        }
        var i = lo
        while (i < refs.size && i - lo < limit && compare(index, refs[i], key, exact) == 0) {
            visit(refs[i++] ushr 4)
        }
    }

    /** Index references pack the row and a four-bit pronunciation number. Lookups do not
     * allocate spelling strings, T9 strings, or decoded words for the binary search. */
    private fun compare(index: Index, ref: Int, key: String, exact: Boolean): Int {
        val offset = offsets[ref ushr 4]
        val chars = data[offset + 4].toInt()
        var p = offset + 6 + 3 * chars
        repeat(ref and 15) { p += 1 + data[p] + chars }
        val length = data[p++].toInt()
        val n = if (index === initials) {
            p += length
            chars
        } else length
        for (i in 0 until minOf(n, key.length)) {
            val letter = data[p + i].toInt()
            val value = if (index === keypad) DIGITS[letter - 'a'.code].code else letter
            if (value != key[i].code) return value - key[i].code
        }
        return if (exact || n < key.length) n - key.length else 0
    }

    companion object {
        internal const val PREFIX_LIMIT = 96
        private const val DIGITS = "22233344455566677778889999"

        /** Keypad digit for each letter, empty when a non-letter is present. */
        fun t9Of(pinyin: String): String = buildString(pinyin.length) {
            for (c in pinyin) {
                if (c !in 'a'..'z') return ""
                append(DIGITS[c - 'a'])
            }
        }

        fun t9Letters(digit: Char): String = when (digit) {
            '2' -> "ABC"
            '3' -> "DEF"
            '4' -> "GHI"
            '5' -> "JKL"
            '6' -> "MNO"
            '7' -> "PQRS"
            '8' -> "TUV"
            '9' -> "WXYZ"
            else -> ""
        }

        fun load(input: InputStream): Lexicon {
            val stream = DataInputStream(input.buffered(1 shl 16))
            require(stream.readInt() == 0x46494433) { "Expected FID3 dictionary" }
            val count = stream.readInt()
            val singles = stream.readInt()
            require(singles in 0..count)
            val data = ByteArray(stream.readInt()).also(stream::readFully)
            val block = ByteArray(1 shl 16)
            val ints = ByteBuffer.wrap(block).asIntBuffer()
            fun readInts(length: Int): IntArray {
                val index = IntArray(length)
                for (start in index.indices step ints.capacity()) {
                    val n = minOf(length - start, ints.capacity())
                    stream.readFully(block, 0, n * 4)
                    ints.rewind()
                    ints.get(index, start, n)
                }
                return index
            }
            fun readIndex(): Index {
                val refs = readInts(stream.readInt())
                val frequent = HashMap<String, IntArray>()
                repeat(stream.readInt()) { frequent[stream.readUTF()] = readInts(PREFIX_LIMIT) }
                return Index(refs, frequent)
            }
            return Lexicon(data, readInts(count), singles, readIndex(), readIndex(), readIndex())
        }
    }
}
