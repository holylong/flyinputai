package ai.flyinput.keyboard.engine

import java.io.DataInputStream
import java.io.InputStream

/**
 * Word association (联想).
 *
 * Two sources are merged: the packaged bigram table built from a Chinese corpus, and the personal
 * model the IME learns from what the user actually commits.
 */
interface UserModel {
    fun wordCount(word: String): Int
    fun nextWords(prev: String, limit: Int): List<String>
}

class Associator(
    private val bigrams: Map<String, Array<String>>,
) {

    /** Personal model, attached once the history store is open. */
    @Volatile
    var user: UserModel? = null

    fun next(previous: String, limit: Int = 9): List<String> {
        if (previous.isEmpty() || limit <= 0) return emptyList()
        val out = ArrayList<String>(limit)
        val seen = HashSet<String>(limit * 2)
        // Personally typed continuations win over the generic corpus model.
        user?.nextWords(previous, limit)?.forEach { if (seen.add(it)) out.add(it) }
        bigrams[previous]?.forEach { if (out.size < limit && seen.add(it)) out.add(it) }
        return out
    }

    fun preview(limit: Int = 9): List<String> = emptyList()

    companion object {
        private const val MAGIC = "FIB1"

        fun load(input: InputStream): Associator {
            val data = DataInputStream(input.buffered(1 shl 16))
            val magic = ByteArray(4)
            data.readFully(magic)
            require(String(magic, Charsets.US_ASCII) == MAGIC) { "bad bigram magic" }
            val count = data.readInt()
            val map = HashMap<String, Array<String>>(count * 2)
            repeat(count) {
                val prev = data.readUTF()
                val n = data.readUnsignedByte()
                val next = arrayOfNulls<String>(n)
                for (i in 0 until n) {
                    next[i] = data.readUTF()
                    data.readInt() // corpus weight, ordering already encodes it
                }
                map[prev] = Array(n) { next[it]!! }
            }
            return Associator(map)
        }
    }
}
