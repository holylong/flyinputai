package ai.flyinput.keyboard.data

import android.content.Context
import android.database.Cursor
import android.database.sqlite.SQLiteDatabase
import android.database.sqlite.SQLiteOpenHelper
import ai.flyinput.keyboard.engine.Lexicon
import ai.flyinput.keyboard.engine.RecentChoices
import ai.flyinput.keyboard.engine.UserModel
import ai.flyinput.keyboard.engine.WordUsage
import androidx.core.database.sqlite.transaction

/** One history row shown in the history screen. */
data class HistoryItem(
    val text: String,
    val pinyin: String,
    val count: Int,
    val lastUsed: Long,
)

/**
 * Local, on-device storage for everything the keyboard learns:
 *
 *  * `history`  – every committed phrase with usage count, pinyin and the app it was typed in
 *  * `bigram`   – personally typed word pairs, used for 联想
 *  * `wordfreq` – count and last selection time, independent of searchable history
 *  * `spelling` – most recent confirmed selection per code fingerprint
 *
 * Nothing leaves the device.
 */
class HistoryStore(context: Context) : SQLiteOpenHelper(context.applicationContext, DB, null, VERSION), UserModel {

    private val spellings = SpellingMemory()
    val choices: RecentChoices
        get() {
            // The engine asks for a same-code choice before its first word-frequency lookup.
            ensureWordCache()
            return spellings.recent
        }
    private val wordCache = HashMap<String, WordUsage>(4096)
    @Volatile private var wordCacheLoaded = false

    override fun onConfigure(db: SQLiteDatabase) {
        super.onConfigure(db)
        setWriteAheadLoggingEnabled(true)
    }

    override fun onCreate(db: SQLiteDatabase) {
        db.execSQL(
            "CREATE TABLE history (" +
                "text TEXT PRIMARY KEY, py TEXT NOT NULL DEFAULT '', pkg TEXT NOT NULL DEFAULT '', " +
                "count INTEGER NOT NULL DEFAULT 1, last_ts INTEGER NOT NULL DEFAULT 0)"
        )
        db.execSQL("CREATE INDEX idx_history_ts ON history(last_ts DESC)")
        db.execSQL(
            "CREATE TABLE bigram (prev TEXT NOT NULL, next TEXT NOT NULL, " +
                "count INTEGER NOT NULL DEFAULT 1, last_ts INTEGER NOT NULL DEFAULT 0, " +
                "PRIMARY KEY(prev, next))"
        )
        db.execSQL("CREATE INDEX idx_bigram_prev ON bigram(prev, count DESC)")
        db.execSQL("CREATE TABLE wordfreq (word TEXT PRIMARY KEY, count INTEGER NOT NULL DEFAULT 1, " +
            "last_ts INTEGER NOT NULL DEFAULT 0)")
        createSpellingTable(db)
    }

    private fun createSpellingTable(db: SQLiteDatabase) {
        db.execSQL("CREATE TABLE spelling (code_id TEXT PRIMARY KEY, word TEXT NOT NULL, " +
            "last_ts INTEGER NOT NULL)")
    }

    override fun onUpgrade(db: SQLiteDatabase, oldVersion: Int, newVersion: Int) {
        if (oldVersion < 2) {
            db.execSQL("ALTER TABLE wordfreq ADD COLUMN last_ts INTEGER NOT NULL DEFAULT 0")
        }
        if (oldVersion < 3) createSpellingTable(db)
    }

    // ---------------------------------------------------------------- writing

    fun recordCommit(
        text: String,
        pkg: String,
        previous: String,
        lexicon: Lexicon?,
        learning: Boolean,
        keepHistory: Boolean,
        selection: RecentChoices.Part? = null,
    ) {
        if (text.isBlank()) return
        val now = selection?.time ?: System.currentTimeMillis()
        try {
            val learned = if (learning && isWordLike(text)) {
                SpellingMemory.confirmed(text, selection).filter { isWordLike(it.word) }
            } else emptyList()
            val py = if (keepHistory) transliterate(text, lexicon) else ""
            writableDatabase.transaction(exclusive = false) {
                if (keepHistory) {
                    // Older Android SQLite versions do not support ON CONFLICT ... DO UPDATE.
                    execSQL(
                        "INSERT OR REPLACE INTO history(text, py, pkg, count, last_ts) " +
                            "VALUES(?,?,?,COALESCE((SELECT count FROM history WHERE text=?),0)+1,?)",
                        arrayOf<Any>(text, py, pkg, text, now)
                    )
                }
                for (pick in learned) recordUsage(pick, now)
                if (learned.isNotEmpty() && selection != null) {
                    // REPLACE assigns a fresh rowid. Prune even on devices without DELETE LIMIT.
                    execSQL("DELETE FROM spelling WHERE last_ts <= ? OR rowid <= " +
                        "(SELECT rowid FROM spelling ORDER BY rowid DESC LIMIT 1 OFFSET ${SpellingMemory.LIMIT})",
                        arrayOf(now - SpellingMemory.WINDOW))
                }
                if (learned.isNotEmpty() && previous.isNotEmpty() && previous != text) {
                    execSQL(
                        "INSERT OR REPLACE INTO bigram(prev, next, count, last_ts) " +
                            "VALUES(?,?,COALESCE((SELECT count FROM bigram WHERE prev=? AND next=?),0)+1,?)",
                        arrayOf<Any>(previous, text, previous, text, now)
                    )
                }
            }
            // Only publish committed rows to the process-wide caches.
            synchronized(wordCache) {
                if (wordCacheLoaded) for ((word, key) in learned) {
                    wordCache[word] = WordUsage((wordCache[word]?.count ?: 0) + 1, now)
                    if (key != null) spellings.restore(key, word, now)
                }
            }
        } catch (_: Exception) {
            // Storage problems must not break typing. The live pick still works for this session.
        }
    }

    private fun SQLiteDatabase.recordUsage(pick: SpellingMemory.Pick, now: Long) {
        execSQL(
            "INSERT OR REPLACE INTO wordfreq(word, count, last_ts) " +
                "VALUES(?,COALESCE((SELECT count FROM wordfreq WHERE word=?),0)+1,?)",
            arrayOf<Any>(pick.word, pick.word, now)
        )
        if (pick.key != null) {
            execSQL("INSERT OR REPLACE INTO spelling(code_id, word, last_ts) VALUES(?,?,?)",
                arrayOf<Any>(pick.key, pick.word, now))
        }
    }

    fun delete(text: String) {
        try {
            writableDatabase.delete("history", "text = ?", arrayOf(text))
        } catch (_: Exception) {
        }
    }

    fun clearAll() {
        spellings.clear()
        try {
            writableDatabase.transaction(exclusive = false) {
                delete("history", null, null)
                delete("bigram", null, null)
                delete("wordfreq", null, null)
                delete("spelling", null, null)
            }
            synchronized(wordCache) {
                wordCache.clear()
                wordCacheLoaded = true
            }
        } catch (_: Exception) {
        }
    }

    // ------------------------------------------------------------------ reads

    fun recent(limit: Int = 60): List<HistoryItem> = query(
        "SELECT text, py, count, last_ts FROM history ORDER BY last_ts DESC LIMIT ?",
        arrayOf(limit.toString())
    )

    /** Searches history by text or by its pinyin spelling. */
    fun search(query: String, limit: Int = 200): List<HistoryItem> {
        val q = query.trim()
        if (q.isEmpty()) return recent(limit)
        val literal = q.replace("!", "!!").replace("%", "!%").replace("_", "!_")
        val like = "%$literal%"
        val prefix = "$literal%"
        return query(
            "SELECT text, py, count, last_ts FROM history WHERE text LIKE ? ESCAPE '!' OR py LIKE ? ESCAPE '!' " +
                "ORDER BY (CASE WHEN text LIKE ? ESCAPE '!' OR py LIKE ? ESCAPE '!' THEN 0 ELSE 1 END), " +
                "count DESC, last_ts DESC LIMIT ?",
            arrayOf(like, like, prefix, prefix, limit.toString())
        )
    }

    fun stats(): Pair<Int, Long> {
        try {
            readableDatabase.rawQuery("SELECT COUNT(*), MAX(last_ts) FROM history", null).use { c ->
                if (c.moveToFirst()) return c.getInt(0) to c.getLong(1)
            }
        } catch (_: Exception) {
        }
        return 0 to 0L
    }

    private fun query(sql: String, args: Array<String>): List<HistoryItem> {
        val out = ArrayList<HistoryItem>()
        try {
            readableDatabase.rawQuery(sql, args).use { c: Cursor ->
                while (c.moveToNext()) {
                    out.add(HistoryItem(c.getString(0), c.getString(1), c.getInt(2), c.getLong(3)))
                }
            }
        } catch (_: Exception) {
        }
        return out
    }

    // ----------------------------------------------------------- UserModel API

    override fun wordCount(word: String): Int = usage(word)?.count ?: 0

    fun usage(word: String): WordUsage? {
        ensureWordCache()
        return synchronized(wordCache) { wordCache[word] }
    }

    override fun nextWords(prev: String, limit: Int): List<String> {
        val out = ArrayList<String>(limit)
        try {
            readableDatabase.rawQuery(
                "SELECT next FROM bigram WHERE prev = ? ORDER BY " +
                    "CASE WHEN last_ts >= ? THEN last_ts ELSE 0 END DESC, count DESC, last_ts DESC LIMIT ?",
                arrayOf(prev, (System.currentTimeMillis() - RecentChoices.LIFETIME).toString(), limit.toString())
            ).use { c ->
                while (c.moveToNext()) out.add(c.getString(0))
            }
        } catch (_: Exception) {
        }
        return out
    }

    private fun ensureWordCache() {
        if (wordCacheLoaded) return
        synchronized(wordCache) {
            if (wordCacheLoaded) return
            try {
                readableDatabase.rawQuery("SELECT word, count, last_ts FROM wordfreq", null).use { c ->
                    while (c.moveToNext()) wordCache[c.getString(0)] = WordUsage(c.getInt(1), c.getLong(2))
                }
                readableDatabase.rawQuery("SELECT code_id, word, last_ts FROM spelling WHERE last_ts > ? ORDER BY rowid",
                    arrayOf((System.currentTimeMillis() - SpellingMemory.WINDOW).toString())).use { c ->
                    while (c.moveToNext()) spellings.restore(c.getString(0), c.getString(1), c.getLong(2))
                }
            } catch (_: Exception) {
            }
            wordCacheLoaded = true
        }
    }

    // --------------------------------------------------------------- helpers

    private fun isWordLike(text: String): Boolean {
        val t = text.trim()
        if (t.isEmpty() || t.length > 24) return false
        return t.any { ch -> ch.code in 0x4E00..0x9FFF || ch.isLetter() }
    }

    /** Pinyin spelling of a phrase, so history can be searched by typing pinyin. */
    fun transliterate(text: String, lexicon: Lexicon?): String {
        if (lexicon == null) return ""
        val sb = StringBuilder(text.length * 4)
        for (ch in text) {
            if (ch.code in 0x4E00..0x9FFF) {
                val py = lexicon.charPinyin(ch)
                if (py != null) sb.append(py) else sb.append(ch)
            } else if (ch.isLetterOrDigit()) {
                sb.append(ch.lowercaseChar())
            }
        }
        return sb.toString()
    }

    companion object {
        private const val DB = "flyinput_history.db"
        private const val VERSION = 3
    }
}
