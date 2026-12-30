package ai.flyinput.keyboard.engine

import java.io.DataInputStream
import java.io.InputStream

/** English word completion backed by the packaged ranked word list. */
class EnglishEngine private constructor(
    private val sorted: Array<String>,
    private val rank: HashMap<String, Int>,
) {

    /** Words starting with [prefix], most frequent first. */
    fun complete(prefix: String, limit: Int = 8): List<String> {
        if (prefix.isEmpty() || limit <= 0) return emptyList()
        val p = prefix.lowercase()
        var lo = 0
        var hi = sorted.size
        while (lo < hi) {
            val mid = (lo + hi) ushr 1
            if (sorted[mid] < p) lo = mid + 1 else hi = mid
        }
        // A single letter can have far more than 256 matches. Do not discard
        // high-ranked words simply because they sort late alphabetically.
        val hits = ArrayList<String>()
        for (i in lo until sorted.size) {
            val word = sorted[i]
            if (!word.startsWith(p)) break
            if (word == p) continue
            val score = rank.getValue(word)
            if (hits.size == limit && score >= rank.getValue(hits.last())) continue
            if (hits.size == limit) hits.removeAt(hits.lastIndex)
            var insert = hits.size
            while (insert > 0 && rank.getValue(hits[insert - 1]) > score) insert--
            hits.add(insert, word)
        }
        return hits
    }

    fun contains(word: String): Boolean = rank.containsKey(word.lowercase())

    companion object {
        private const val MAGIC = "FIE1"

        fun load(input: InputStream): EnglishEngine {
            val data = DataInputStream(input.buffered(1 shl 16))
            val magic = ByteArray(4)
            data.readFully(magic)
            require(String(magic, Charsets.US_ASCII) == MAGIC) { "bad english magic" }
            val count = data.readInt()
            val words = Array(count) { data.readUTF() }
            val rank = HashMap<String, Int>(count * 2)
            words.forEachIndexed { i, w -> rank[w] = i }
            val sorted = words.copyOf()
            sorted.sort()
            return EnglishEngine(sorted, rank)
        }
    }
}
