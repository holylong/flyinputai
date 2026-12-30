package ai.flyinput.keyboard.ime

import android.text.InputType
import android.view.inputmethod.EditorInfo

/** Decide before looking at any text whether composition, history or learning is appropriate. */
internal class EditorPolicy(inputType: Int, imeOptions: Int) {
    private val kind = inputType and InputType.TYPE_MASK_CLASS
    private val variation = inputType and InputType.TYPE_MASK_VARIATION
    val numeric = kind == InputType.TYPE_CLASS_NUMBER || kind == InputType.TYPE_CLASS_PHONE ||
        kind == InputType.TYPE_CLASS_DATETIME
    val password = when (kind) {
        InputType.TYPE_CLASS_TEXT -> variation == InputType.TYPE_TEXT_VARIATION_PASSWORD ||
            variation == InputType.TYPE_TEXT_VARIATION_VISIBLE_PASSWORD ||
            variation == InputType.TYPE_TEXT_VARIATION_WEB_PASSWORD
        InputType.TYPE_CLASS_NUMBER -> variation == InputType.TYPE_NUMBER_VARIATION_PASSWORD
        else -> false
    }
    val direct = numeric || password || kind == InputType.TYPE_NULL
    val allowPersonalization = !direct && imeOptions and EditorInfo.IME_FLAG_NO_PERSONALIZED_LEARNING == 0
}
