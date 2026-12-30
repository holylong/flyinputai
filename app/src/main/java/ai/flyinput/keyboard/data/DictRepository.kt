package ai.flyinput.keyboard.data

import android.content.Context
import ai.flyinput.keyboard.engine.Associator
import ai.flyinput.keyboard.engine.EnglishEngine
import ai.flyinput.keyboard.engine.Lexicon
import ai.flyinput.keyboard.engine.PinyinEngine
import java.util.concurrent.CopyOnWriteArrayList

/**
 * Process-wide holder for the packaged dictionaries.
 *
 * Load the packed indexes once on a background thread. The keyboard can start composing
 * before loading finishes and refreshes the candidates when notified.
 */
object DictRepository {

    @Volatile var lexicon: Lexicon? = null
        private set
    @Volatile var pinyin: PinyinEngine? = null
        private set
    @Volatile var english: EnglishEngine? = null
        private set
    @Volatile var associator: Associator? = null
        private set
    @Volatile var loadMillis: Long = 0
        private set
    @Volatile var loadError: String? = null
        private set

    private val lock = Any()
    private val listeners = CopyOnWriteArrayList<() -> Unit>()

    val isReady: Boolean get() = pinyin != null

    fun addListener(listener: () -> Unit) {
        listeners.add(listener)
        if (isReady) listener()
    }

    fun removeListener(listener: () -> Unit) {
        listeners.remove(listener)
    }

    private var loading = false

    @Synchronized
    fun loadAsync(context: Context) {
        if (isReady || loading) return
        loading = true
        val app = context.applicationContext
        Thread({
            loadBlocking(app)
            synchronized(this) { loading = false }
            listeners.forEach { runCatching { it() } }
        }, "dict-loader").start()
    }

    private fun loadBlocking(context: Context) {
        if (isReady) return
        synchronized(lock) {
            if (isReady) return
            val start = System.currentTimeMillis()
            try {
                val assets = context.assets
                val lex = assets.open("dict/dict.bin").use { Lexicon.load(it) }
                val assoc = assets.open("dict/bigram.bin").use { Associator.load(it) }
                val en = assets.open("dict/en.bin").use { EnglishEngine.load(it) }
                lexicon = lex
                associator = assoc
                english = en
                pinyin = PinyinEngine(lex)
                loadMillis = System.currentTimeMillis() - start
            } catch (t: Throwable) {
                loadError = t.message ?: t.javaClass.simpleName
            }
        }
    }
}
