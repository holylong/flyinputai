package ai.flyinput.keyboard.data

import ai.flyinput.keyboard.engine.RecentChoices
import java.security.MessageDigest

/** Confirmed choices, indexed by code fingerprint. SQLite is read once, not on each key.
 * Fingerprints avoid storing the literal keystrokes, but are not encryption. */
internal class SpellingMemory {
    data class Pick(val word: String, val key: String?)

    private val picks = linkedMapOf<String, RecentChoices.Choice>()
    val recent = RecentChoices(WINDOW) { code ->
        synchronized(picks) { if (picks.isEmpty()) null else picks[fingerprint(code)] }
    }

    /** Replay in insertion order, keeping only the latest pick per code. */
    fun restore(key: String, word: String, time: Long) = synchronized(picks) {
        picks.remove(key)
        picks[key] = RecentChoices.Choice(word, time)
        if (picks.size > LIMIT) picks.remove(picks.keys.first())
    }

    fun clear() {
        recent.clear()
        synchronized(picks) { picks.clear() }
    }

    companion object {
        const val WINDOW = 7 * RecentChoices.LIFETIME
        const val LIMIT = 1024

        private fun fingerprint(code: String) = MessageDigest.getInstance("SHA-256")
            .digest(code.toByteArray(Charsets.US_ASCII)).toHexString()

        /** Only the consumed code belongs to this pick. Add the combined spelling only when
         * the last piece was confirmed. Predictions have word usage but no spelling. */
        fun confirmed(text: String, selection: RecentChoices.Part?): List<Pick> = buildList {
            add(Pick(text, selection?.let { fingerprint(it.pieceCode) }))
            selection?.assembled(text)?.let { add(Pick(it, fingerprint(selection.code))) }
        }
    }
}
