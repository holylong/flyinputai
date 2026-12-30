package ai.flyinput.desktop

import ai.flyinput.keyboard.engine.RecentChoices
import ai.flyinput.keyboard.engine.WordUsage
import java.io.Closeable
import java.io.DataInputStream
import java.io.DataOutputStream
import java.nio.ByteBuffer
import java.nio.file.Files
import java.nio.file.Path
import java.nio.file.StandardCopyOption
import java.nio.file.attribute.PosixFilePermissions
import java.security.MessageDigest
import java.util.concurrent.Executors
import java.util.concurrent.TimeUnit

/** One profile per IBus worker. Only the input thread looks up candidates and changes the model.
 * Persist a bounded snapshot of fingerprints and aggregate stats, never raw keys or a text log. */
internal class IBusLearning(private val file: Path = profilePath()) : SelectionHistory, Closeable {
    private val entries = linkedMapOf<ByteBuffer, WordUsage>()
    private val choices = RecentChoices()
    override val recent get() = choices.takeIf { enabled }
    private val digest = MessageDigest.getInstance("SHA-256")
    private val writer = Executors.newSingleThreadScheduledExecutor { task ->
        Thread(task, "flyinput-learning").apply { isDaemon = true }
    }
    private var pending = false
    var enabled = true
        private set

    init {
        if (Files.exists(file)) try {
            DataInputStream(Files.newInputStream(file).buffered()).use { input ->
                require(input.readInt() == MAGIC)
                enabled = input.readBoolean()
                val size = input.readInt()
                require(size in 0..LIMIT)
                repeat(size) {
                    val key = ByteBuffer.wrap(ByteArray(32).also(input::readFully))
                    val usage = WordUsage(input.readInt(), input.readLong())
                    require(usage.count > 0 && usage.lastUsed > 0)
                    entries[key] = usage
                }
            }
        } catch (_: Exception) {
            // Do not silently re-enable a disabled profile or overwrite a damaged one.
            entries.clear()
            enabled = false
        }
    }

    private fun key(word: String) = ByteBuffer.wrap(digest.digest(word.toByteArray(Charsets.UTF_8)))

    override fun usage(word: String): WordUsage? = if (enabled && entries.isNotEmpty()) entries[key(word)] else null

    @Synchronized override fun record(word: String) {
        if (!enabled || word.isEmpty() || !word.all { it in '\u3400'..'\u9fff' }) return
        val key = key(word)
        val count = entries.remove(key)?.count ?: 0
        entries[key] = WordUsage(count.coerceAtMost(Int.MAX_VALUE - 1) + 1, System.currentTimeMillis())
        if (entries.size > LIMIT) entries.remove(entries.keys.first())
        saveSoon()
    }

    @Synchronized fun enable(value: Boolean) {
        enabled = value
        saveSoon()
    }

    @Synchronized fun clear() {
        entries.clear()
        choices.clear()
        saveSoon()
    }

    // Coalesce rapid commits. Neither the candidate lookup nor the commit waits for disk I/O.
    private fun saveSoon() {
        if (pending) return
        pending = true
        writer.schedule({
            val (active, snapshot) = synchronized(this) {
                pending = false
                enabled to entries.toList()
            }
            try {
                val dir = Files.createDirectories(file.parent, permissions("rwx------"))
                val tmp = Files.createTempFile(dir, ".learning-", ".tmp", permissions("rw-------"))
                try {
                    DataOutputStream(Files.newOutputStream(tmp).buffered()).use { out ->
                        out.writeInt(MAGIC)
                        out.writeBoolean(active)
                        out.writeInt(snapshot.size)
                        for ((key, usage) in snapshot) {
                            out.write(key.array())
                            out.writeInt(usage.count)
                            out.writeLong(usage.lastUsed)
                        }
                    }
                    Files.move(tmp, file, StandardCopyOption.ATOMIC_MOVE, StandardCopyOption.REPLACE_EXISTING)
                } finally {
                    Files.deleteIfExists(tmp)
                }
            } catch (_: Exception) {
                // A read-only or full profile must not interrupt typing. Retain in-memory changes.
            }
        }, 200, TimeUnit.MILLISECONDS)
    }

    override fun close() {
        writer.shutdown()
        writer.awaitTermination(750, TimeUnit.MILLISECONDS)
    }

    private companion object {
        const val MAGIC = 0x46494C31 // FIL1
        const val LIMIT = 4096
        fun permissions(mode: String) = PosixFilePermissions.asFileAttribute(PosixFilePermissions.fromString(mode))
        fun profilePath(): Path {
            val home = System.getenv("HOME") ?: System.getProperty("user.home")
            val data = System.getenv("XDG_DATA_HOME")?.takeIf { it.startsWith('/') } ?: "$home/.local/share"
            return Path.of(data, "flyinput", "learning.bin")
        }
    }
}
