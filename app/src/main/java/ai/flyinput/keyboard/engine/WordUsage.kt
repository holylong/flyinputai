package ai.flyinput.keyboard.engine

import kotlin.math.ln1p
import kotlin.math.pow

/** Aggregate for a confirmed candidate, not keystrokes or its constituent characters. */
data class WordUsage(val count: Int, val lastUsed: Long) {
    /** Comparable to dictionary reciprocal rank (first = 1, second = 1/2, ...). One fresh choice
     * beats the default. Recency halves daily, while the logarithmic frequency bonus halves monthly. */
    internal fun weight(now: Long): Double {
        if (count <= 0) return 0.0
        val frequency = ln1p(count.toDouble())
        // Android v1 stored counts only. Don't treat those as fresh selections on upgrade.
        if (lastUsed <= 0) return minOf(1.0, frequency / 2)
        val days = (now.toDouble() - lastUsed).coerceAtLeast(0.0) / 86_400_000.0
        return 1.5 * 2.0.pow(-days) + frequency * 2.0.pow(-days / 30)
    }
}
