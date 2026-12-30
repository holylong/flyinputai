package ai.flyinput.keyboard.data

import androidx.annotation.StringRes
import ai.flyinput.keyboard.R

/** The IME and preview reserve the same space for tools and candidates. */
enum class KeyboardSize(
    @get:StringRes val title: Int,
    val defaultKeyHeightDp: Int,
    val candidateHeightDp: Int,
    val labelScale: Float,
) {
    STANDARD(R.string.size_standard, 46, 48, 0.85f),
    SENIOR(R.string.size_senior, 56, 52, 1f);

    val other get() = if (this == STANDARD) SENIOR else STANDARD

    /** Outer margins are the same height as the gaps between rows. */
    fun keysHeightDp(rows: Int, keyHeightDp: Int = defaultKeyHeightDp) =
        rows * keyHeightDp + (rows + 1) * ROW_GAP_DP

    companion object {
        const val ROW_GAP_DP = 4
    }
}
