package ai.flyinput.keyboard.ime

import android.content.ClipboardManager
import android.content.Context
import android.content.Intent
import android.content.SharedPreferences
import android.inputmethodservice.InputMethodService
import android.media.AudioManager
import android.os.Handler
import android.os.Looper
import android.text.InputType
import android.view.Gravity
import android.view.KeyEvent
import android.view.View
import android.view.ViewGroup
import android.view.inputmethod.EditorInfo
import android.view.inputmethod.InputMethodManager
import android.view.inputmethod.InputMethodSubtype
import android.widget.LinearLayout
import android.widget.PopupWindow
import android.widget.ScrollView
import android.widget.TextView
import androidx.core.view.ViewCompat
import androidx.core.view.WindowInsetsCompat
import ai.flyinput.keyboard.FlyInputApp
import ai.flyinput.keyboard.R
import ai.flyinput.keyboard.data.DictRepository
import ai.flyinput.keyboard.data.Prefs
import ai.flyinput.keyboard.engine.PinyinEngine
import ai.flyinput.keyboard.engine.RecentChoices
import ai.flyinput.keyboard.ui.AboutActivity
import ai.flyinput.keyboard.ui.HistoryActivity
import ai.flyinput.keyboard.ui.SettingsActivity
import ai.flyinput.keyboard.ui.ThemeActivity
import ai.flyinput.keyboard.ui.ThemeGrid

/** Local pinyin + English keyboard. The buffer holds keystrokes, never the decoded T9 preview. */
class FlyImeService : InputMethodService(), KeyboardView.Listener, CandidateView.Listener {
    private lateinit var prefs: Prefs
    private lateinit var audio: AudioManager
    private val history get() = (application as FlyInputApp).history
    private var keyboardView: KeyboardView? = null
    private var candidateView: CandidateView? = null
    private var rootView: LinearLayout? = null
    private var menuPopup: PopupWindow? = null
    private var active = false
    private var editor = EditorPolicy(InputType.TYPE_NULL, 0)
    private var editorPackage = ""
    private var enterLabel = ""
    private var page = Page.LETTERS
    private var panelIndex = 0
    private var shifted = false
    private var capsLock = false
    private var chinese = true
    private val pinyinPage get() = page == Page.LETTERS && chinese && !editor.direct
    private val t9 get() = pinyinPage && prefs.nineKey
    private val buffer = StringBuilder()
    private var candidates = emptyList<String>()
    private var pinyinMatches: PinyinEngine.KeyboardCandidates? = null
    private var part: RecentChoices.Part? = null
    private var lastWord = ""

    private val main = Handler(Looper.getMainLooper())
    private val dictReadyPost = Runnable {
        if (active) {
            refreshCandidates()
            // A user may already have started typing while the dictionary was loading.
            if (t9 && buffer.isNotEmpty()) updateComposing()
        }
    }
    private val dictReady: () -> Unit = { main.post(dictReadyPost) }
    private val prefsListener = SharedPreferences.OnSharedPreferenceChangeListener { _, key ->
        if (!active) return@OnSharedPreferenceChangeListener
        if (key == Prefs.KEY_KEYBOARD_THEME || key == Prefs.KEY_THEME) {
            // A colour change must not commit, re-rank or reset the current page of candidates.
            refreshPalette()
            return@OnSharedPreferenceChangeListener
        }
        if (key == Prefs.KEY_SENIOR || key == Prefs.KEY_HEIGHT || key == Prefs.KEY_STANDARD_HEIGHT) {
            // Resizing must not end composition or re-rank the current candidates.
            refreshSizing()
            return@OnSharedPreferenceChangeListener
        }
        // SharedPreferences delivers this on the main thread. Resolve the *previous* layout's
        // candidates before recomputing, or the old digit string would become literal text.
        if (key == Prefs.KEY_LAYOUT && chinese) commitPending()
        if (key == Prefs.KEY_LAYOUT || !prefs.learning) part = null
        if (key != Prefs.KEY_INPUT_MODE) {
            refreshKeyboard()
            refreshCandidates()
        }
    }

    override fun onCreate() {
        super.onCreate()
        prefs = Prefs(this)
        prefs.registerListener(prefsListener)
        audio = getSystemService(Context.AUDIO_SERVICE) as AudioManager
        DictRepository.addListener(dictReady)
        DictRepository.loadAsync(this)
    }

    override fun onDestroy() {
        active = false
        menuPopup?.dismiss()
        prefs.unregisterListener(prefsListener)
        DictRepository.removeListener(dictReady)
        main.removeCallbacks(dictReadyPost)
        super.onDestroy()
    }

    override fun onCreateInputView(): View {
        val root = LinearLayout(this).apply {
            orientation = LinearLayout.VERTICAL
            // Some gesture-navigation ROMs draw the handle directly over the bottom row.
            // Insets already consumed by the IME window are zero and need no extra padding.
            ViewCompat.setOnApplyWindowInsetsListener(this) { view, insets ->
                val bars = insets.getInsets(WindowInsetsCompat.Type.navigationBars())
                view.setPadding(bars.left, 0, bars.right, bars.bottom)
                insets
            }
        }
        val cv = CandidateView(this).also { it.listener = this }
        val kv = KeyboardView(this).also { it.listener = this }
        root.addView(cv, ViewGroup.LayoutParams.MATCH_PARENT, ViewGroup.LayoutParams.WRAP_CONTENT)
        root.addView(kv, ViewGroup.LayoutParams.MATCH_PARENT, ViewGroup.LayoutParams.WRAP_CONTENT)
        candidateView = cv
        keyboardView = kv
        rootView = root
        refreshKeyboard()
        if (active) refreshCandidates()
        return root
    }

    override fun onStartInputView(info: EditorInfo, restarting: Boolean) {
        super.onStartInputView(info, restarting)
        // The IME window is reused. A previous editor's menu must not cover the new one.
        menuPopup?.dismiss()
        active = true
        buffer.clear()
        part = null
        pinyinMatches = null
        candidates = emptyList()
        lastWord = ""
        page = Page.LETTERS
        capsLock = false
        editor = EditorPolicy(info.inputType, info.imeOptions)
        editorPackage = info.packageName.orEmpty()
        enterLabel = enterLabelFor(info)
        val preferred = prefs.inputMode ?: currentSubtypeLanguage()
        chinese = !editor.direct && preferred != "en"
        shifted = !editor.direct && !chinese && prefs.autoCapitalize && isAtSentenceStart()
        refreshKeyboard()
        refreshCandidates()
    }

    override fun onFinishInputView(finishingInput: Boolean) {
        active = false
        keyboardView?.cancelPress()
        menuPopup?.dismiss()
        currentInputConnection?.finishComposingText()
        buffer.clear()
        part = null
        pinyinMatches = null
        candidates = emptyList()
        candidateView?.setItems(emptyList())
        lastWord = ""
        super.onFinishInputView(finishingInput)
    }

    override fun onEvaluateFullscreenMode(): Boolean = false

    @Suppress("DEPRECATION")
    private fun currentSubtypeLanguage(): String? {
        val imm = getSystemService(Context.INPUT_METHOD_SERVICE) as InputMethodManager
        return imm.currentInputMethodSubtype?.locale?.substringBefore('_')
    }

    @Suppress("DEPRECATION")
    override fun onCurrentInputMethodSubtypeChanged(newSubtype: InputMethodSubtype?) {
        super.onCurrentInputMethodSubtypeChanged(newSubtype)
        val language = newSubtype?.locale?.substringBefore('_') ?: return
        if (language != "zh" && language != "en") return
        prefs.inputMode = language
        if (active && !editor.direct && (language == "zh") != chinese) switchLanguage(language == "zh")
    }

    override fun onUpdateSelection(
        oldSelStart: Int, oldSelEnd: Int, newSelStart: Int, newSelEnd: Int,
        candidatesStart: Int, candidatesEnd: Int,
    ) {
        super.onUpdateSelection(oldSelStart, oldSelEnd, newSelStart, newSelEnd, candidatesStart, candidatesEnd)
        if (active && buffer.isNotEmpty() && (candidatesEnd < 0 || newSelStart != candidatesEnd || newSelEnd != candidatesEnd)) {
            // The editor ended composition or the cursor left the preview.
            buffer.clear()
            part = null
            if (candidatesEnd >= 0) currentInputConnection?.finishComposingText()
            lastWord = ""
            refreshCandidates()
        }
    }

    private fun enterLabelFor(info: EditorInfo): String {
        if (info.imeOptions and EditorInfo.IME_FLAG_NO_ENTER_ACTION != 0) return getString(R.string.key_enter_newline)
        return getString(when (info.imeOptions and EditorInfo.IME_MASK_ACTION) {
            EditorInfo.IME_ACTION_SEARCH -> R.string.key_enter_search
            EditorInfo.IME_ACTION_SEND -> R.string.key_enter_send
            EditorInfo.IME_ACTION_GO -> R.string.key_enter_go
            EditorInfo.IME_ACTION_DONE -> R.string.key_enter_done
            EditorInfo.IME_ACTION_NEXT -> R.string.key_enter_next
            EditorInfo.IME_ACTION_PREVIOUS -> R.string.key_enter_previous
            else -> R.string.key_enter_newline
        })
    }

    private fun refreshPalette() {
        val palette = KeyboardPalette.of(this, prefs)
        keyboardView?.setPalette(palette, chinese)
        candidateView?.setPalette(palette)
        rootView?.setBackgroundColor(palette.background)
    }

    private fun refreshSizing() {
        val size = prefs.keyboardSize
        candidateView?.keyboardSize = size
        keyboardView?.setSizing(size, prefs.keyHeightDp)
    }

    private fun refreshKeyboard() {
        val kv = keyboardView ?: return
        refreshPalette()
        refreshSizing()
        kv.setHapticEnabled(prefs.vibrateEnabled)
        kv.setPreviewEnabled(prefs.keyPreview && !editor.password)
        val label = getString(if (chinese) R.string.key_lang_zh else R.string.key_lang_en)
        candidateView?.setTools(t9.takeIf { pinyinPage }, allowEmoji = !editor.direct)
        kv.setRows(when {
            editor.numeric -> Layouts.numeric(enterLabel)
            page == Page.NUMBERS -> Layouts.numeric(enterLabel, field = false, chinese = chinese)
            page == Page.SYMBOLS || page == Page.EMOJI -> Layouts.panel(page, panelIndex, chinese, enterLabel)
            t9 -> Layouts.t9(label, enterLabel)
            else -> Layouts.letters(shifted, capsLock, label.takeUnless { editor.direct }, enterLabel, chinese)
        })
    }

    private fun refreshCandidates() {
        val cv = candidateView ?: return
        candidates = emptyList()
        pinyinMatches = null
        if (editor.direct || page != Page.LETTERS) {
            cv.setItems(emptyList())
            return
        }
        if (buffer.isNotEmpty()) {
            val input = buffer.toString()
            val matches = if (chinese) pinyinCandidates(input) else null
            pinyinMatches = matches
            candidates = when {
                !chinese -> englishCandidates(input)
                matches == null -> listOf(input)
                t9 && matches.words.isNotEmpty() -> matches.words
                else -> matches.words + input
            }
            if (matches != null && matches.characterKeys.isNotEmpty()) {
                cv.setItems(candidates, input) { showCharacters(cv, input, matches) }
            } else {
                val label = when {
                    DictRepository.loadError != null -> getString(R.string.candidate_hint_error)
                    !DictRepository.isReady -> getString(R.string.candidate_hint_loading)
                    t9 && candidates.firstOrNull() != input -> input
                    else -> ""
                }
                cv.setItems(candidates, label)
            }
            return
        }
        // History alone must not permanently displace the layout and emoji shortcuts.
        val predictions = if (lastWord.isEmpty()) emptyList() else predictions()
        val label = if (prefs.association) R.string.candidate_label_assoc else R.string.candidate_label_recent
        if (predictions.isEmpty()) cv.setItems(emptyList())
        else cv.setItems(predictions, getString(label), dismissible = true)
    }

    private fun englishCandidates(input: String): List<String> {
        val words = DictRepository.english?.complete(input, 8).orEmpty()
        return listOf(input) + words.map { word ->
            when {
                input.length > 1 && input.all { it.isUpperCase() } -> word.uppercase()
                input.first().isUpperCase() -> word.replaceFirstChar { it.uppercaseChar() }
                else -> word
            }
        }
    }

    private fun pinyinCandidates(input: String): PinyinEngine.KeyboardCandidates? {
        val engine = DictRepository.pinyin ?: return null
        val matches = engine.keyboardCandidates(input, t9)
        if (!editor.allowPersonalization || !prefs.learning) return matches
        return matches.personalized(history.choices, usage = history::usage)
    }

    private fun predictions(): List<String> {
        if (!editor.allowPersonalization) return emptyList()
        val list = ArrayList<String>(8)
        if (lastWord.isNotEmpty() && prefs.association) {
            DictRepository.associator?.let { assoc ->
                assoc.user = if (prefs.learning) history else null
                list.addAll(assoc.next(lastWord, 8))
            }
        }
        if (list.size < 6 && prefs.historyEnabled) {
            for (item in history.recent(20)) {
                if (list.size >= 6) break
                val text = item.text
                if (text == lastWord || text in list || !isWordLike(text)) continue
                if (chinese == text.any { it in '\u3400'..'\u9fff' }) list.add(text)
            }
        }
        return list
    }

    private fun clickSound() {
        if (prefs.soundEnabled) audio.playSoundEffect(AudioManager.FX_KEYPRESS_STANDARD, 0.7f)
    }

    override fun onKey(key: KeySpec) {
        if (!active) return
        clickSound()
        when (key.action) {
            KeyAction.CHAR -> onChar(key.chars)
            KeyAction.SHIFT -> toggleShift()
            KeyAction.DELETE -> deleteBack()
            KeyAction.ENTER -> handleEnter()
            KeyAction.SPACE -> {
                if (chinese && buffer.isNotEmpty()) commitPending() else insertLiteral(" ")
            }
            KeyAction.SYMBOLS -> switchPage(Page.SYMBOLS)
            KeyAction.NUMBERS -> switchPage(Page.NUMBERS)
            KeyAction.LETTERS -> switchPage(Page.LETTERS)
            KeyAction.NEXT_PANEL -> {
                panelIndex = (panelIndex + 1) % Layouts.panelCount(page)
                refreshKeyboard()
            }
            KeyAction.LANG -> onToggleLanguage()
        }
    }

    override fun onHint(text: String) {
        if (!active) return
        clickSound()
        insertLiteral(text)
    }

    override fun onEmoji() {
        if (active && !editor.direct) switchPage(if (page == Page.EMOJI) Page.LETTERS else Page.EMOJI)
    }

    private fun onChar(chars: String) {
        if (chars.isEmpty()) return
        val letter = chars.singleOrNull()?.isLetter() == true
        val digit = chars.length == 1 && chars[0] in '2'..'9'
        val input = if (letter && (shifted || capsLock) && !chinese) chars.uppercase() else chars
        if (editor.direct || page != Page.LETTERS || !(if (t9) digit else letter)) {
            insertLiteral(input)
            return
        }
        val limit = if (t9) PinyinEngine.MAX_T9_LENGTH else PinyinEngine.MAX_PINYIN_LENGTH
        if (chinese && buffer.length >= limit) commitPending()
        buffer.append(if (chinese) input.lowercase() else input)
        releaseShift()
        updateBuffer()
    }

    private fun switchPage(target: Page) {
        commitPending()
        page = target
        panelIndex = if (target == Page.SYMBOLS && !chinese) 1 else 0
        shifted = false
        capsLock = false
        refreshKeyboard()
        refreshCandidates()
    }

    private fun releaseShift() {
        if (shifted && !capsLock) {
            shifted = false
            refreshKeyboard()
        }
    }

    private fun toggleShift() {
        if (shifted) {
            capsLock = !capsLock
            shifted = capsLock
        } else {
            shifted = true
            capsLock = false
        }
        refreshKeyboard()
    }

    override fun onLayoutSwitch() {
        if (!active || !pinyinPage) return
        // The preference listener commits the current candidate before rebuilding both views.
        prefs.nineKey = !prefs.nineKey
    }

    private fun onToggleLanguage() {
        if (!active || editor.direct) return
        switchLanguage(!chinese)
        prefs.inputMode = if (chinese) "zh" else "en"
    }

    private fun switchLanguage(toChinese: Boolean) {
        commitPending()
        part = null
        chinese = toChinese
        page = Page.LETTERS
        capsLock = false
        lastWord = ""
        shifted = !chinese && prefs.autoCapitalize && isAtSentenceStart()
        refreshKeyboard()
        refreshCandidates()
    }

    private fun updateBuffer() {
        // Starting a new word can extend a finished selection. Editing a suffix cancels it.
        if (part?.finished() != true) part = null
        // The same ordering matters on insertion AND deletion: T9 previews the new first match.
        refreshCandidates()
        updateComposing()
    }

    private fun updateComposing() {
        val ic = currentInputConnection ?: return
        if (buffer.isEmpty()) {
            // finishComposingText alone would leave the last preview in the editor.
            ic.commitText("", 1)
        } else {
            val preview = if (t9) candidates.firstOrNull() else null
            ic.setComposingText(preview ?: buffer.toString(), 1)
        }
    }

    private fun commitPending() {
        if (buffer.isEmpty()) return
        val top = if (chinese) candidates.firstOrNull() else null
        commit(top ?: buffer.toString())
    }

    /** A space, punctuation, 0/1 or a symbol follows the composition; it must not replace it. */
    private fun insertLiteral(text: String) {
        commitPending()
        commit(text)
    }

    override fun onCandidate(text: String) {
        if (!active || editor.direct) return
        clickSound()
        commit(text, pinyinMatches?.remaining(text).orEmpty())
    }

    private fun commit(text: String, remaining: String = "") {
        val ic = currentInputConnection ?: return
        // Don't let an intermediate selection change between commit and new preedit cancel the tail.
        if (remaining.isNotEmpty()) ic.beginBatchEdit()
        try {
            if (!ic.commitText(text, 1)) return
            val word = editor.allowPersonalization && isWordLike(text)
            part = if (word && prefs.learning && pinyinMatches != null) {
                history.choices.record(buffer.toString(), text, remaining, part,
                    manual = text != candidates.firstOrNull(), lexicon = DictRepository.lexicon)
            } else null
            buffer.clear().append(remaining)
            if (word && (prefs.learning || prefs.historyEnabled)) {
                history.recordCommit(text, editorPackage, lastWord, DictRepository.lexicon,
                    learning = prefs.learning, keepHistory = prefs.historyEnabled, selection = part)
            }
            if (!text.isBlank()) lastWord = if (word) text else ""
            releaseShift()
            refreshCandidates()
            if (remaining.isNotEmpty()) updateComposing()
        } finally {
            if (remaining.isNotEmpty()) ic.endBatchEdit()
        }
    }

    private fun handleEnter() {
        if (buffer.isNotEmpty()) {
            commitPending()
            if (chinese) return
        }
        val ic = currentInputConnection ?: return
        part = null
        val info = currentInputEditorInfo
        if (info != null) {
            val action = info.imeOptions and EditorInfo.IME_MASK_ACTION
            val noEnterAction = info.imeOptions and EditorInfo.IME_FLAG_NO_ENTER_ACTION != 0
            if (!noEnterAction && action != EditorInfo.IME_ACTION_NONE && action != EditorInfo.IME_ACTION_UNSPECIFIED) {
                if (ic.performEditorAction(action)) return
            }
        }
        ic.sendKeyEvent(KeyEvent(KeyEvent.ACTION_DOWN, KeyEvent.KEYCODE_ENTER))
        ic.sendKeyEvent(KeyEvent(KeyEvent.ACTION_UP, KeyEvent.KEYCODE_ENTER))
        lastWord = ""
        refreshCandidates()
    }

    private fun deleteBack() {
        part = null
        if (buffer.isNotEmpty()) {
            buffer.deleteCharAt(buffer.lastIndex)
            updateBuffer()
            return
        }
        val ic = currentInputConnection ?: return
        if (!ic.getSelectedText(0).isNullOrEmpty()) {
            ic.commitText("", 1)
        } else if (!ic.deleteSurroundingTextInCodePoints(1, 0)) {
            ic.deleteSurroundingText(1, 0)
        }
        lastWord = ""
        refreshCandidates()
    }

    private fun isWordLike(text: String) = text.length in 1..24 && text.any { it.isLetter() }

    private fun isAtSentenceStart(): Boolean {
        val last = currentInputConnection?.getTextBeforeCursor(1, 0)?.lastOrNull() ?: return true
        return last in ".!?。！？\n"
    }

    override fun onMenu() {
        if (!active || menuPopup?.isShowing == true) return
        val cv = candidateView ?: return
        val palette = KeyboardPalette.of(this, prefs)
        val entries = buildList<Pair<String, () -> Unit>> {
            if (pinyinPage) {
                val target = if (prefs.nineKey) R.string.settings_layout_26 else R.string.settings_layout_9
                add(getString(R.string.menu_switch_layout, getString(target)) to ::onLayoutSwitch)
            }
            val targetSize = prefs.keyboardSize.other
            add(getString(R.string.menu_switch_layout, getString(targetSize.title)) to { prefs.keyboardSize = targetSize })
            add(getString(R.string.settings_theme) to ::onTheme)
            if (!editor.password) add(getString(R.string.menu_history) to { openActivity(HistoryActivity::class.java) })
            add(getString(R.string.menu_paste) to ::onPaste)
            add(getString(R.string.menu_switch_ime) to { switchIme() })
            add(getString(R.string.menu_settings) to { openActivity(SettingsActivity::class.java) })
            add(getString(R.string.menu_about) to { openActivity(AboutActivity::class.java) })
            add(getString(R.string.menu_hide) to ::onHide)
        }
        val container = LinearLayout(this).apply {
            orientation = LinearLayout.VERTICAL
            setPadding(0, dp(6), 0, dp(6))
        }
        entries.forEach { (label, action) ->
            val tv = TextView(this).apply {
                text = label
                setTextColor(palette.keyText)
                textSize = 15f
                gravity = Gravity.CENTER_VERTICAL
                setPadding(dp(16), dp(10), dp(16), dp(10))
                setOnClickListener {
                    menuPopup?.dismiss()
                    action()
                }
            }
            container.addView(tv, ViewGroup.LayoutParams.MATCH_PARENT, ViewGroup.LayoutParams.WRAP_CONTENT)
        }
        showPopup(cv, container, 190, palette)
    }

    override fun onTheme() {
        if (!active || menuPopup?.isShowing == true) return
        val cv = candidateView ?: return
        val palette = KeyboardPalette.of(this, prefs)
        val container = LinearLayout(this).apply {
            orientation = LinearLayout.VERTICAL
            setPadding(dp(12), dp(12), dp(12), 0)
        }
        val grid = ThemeGrid(this)
        grid.bind(prefs.keyboardTheme, palette.isDark) { theme ->
            menuPopup?.dismiss()
            prefs.keyboardTheme = theme
        }
        container.addView(grid, ViewGroup.LayoutParams.MATCH_PARENT, ViewGroup.LayoutParams.WRAP_CONTENT)
        container.addView(TextView(this).apply {
            setText(R.string.theme_more)
            setTextColor(palette.accent)
            textSize = 14f
            gravity = Gravity.CENTER
            minHeight = dp(48)
            setOnClickListener {
                menuPopup?.dismiss()
                openActivity(ThemeActivity::class.java)
            }
        }, ViewGroup.LayoutParams.MATCH_PARENT, ViewGroup.LayoutParams.WRAP_CONTENT)
        showPopup(cv, container, 350, palette)
    }

    private fun showCharacters(anchor: View, input: String, matches: PinyinEngine.KeyboardCandidates) {
        if (!active || !pinyinPage || !anchor.isAttachedToWindow || menuPopup?.isShowing == true) return
        val keyboardHeight = keyboardView?.height ?: return
        // Decode shorter keys only when opening the picker, not on every keystroke.
        val options = linkedMapOf<String, PinyinEngine.KeyboardCandidates>()
        for (key in matches.characterKeys) {
            options[key] = if (key == input) matches else pinyinCandidates(key) ?: continue
        }
        if (options.isEmpty()) return
        val picker = CharacterPicker(this)
        picker.bind(input, options, KeyboardPalette.of(this, prefs), prefs.keyboardSize,
            choose = { word, remaining ->
                menuPopup?.dismiss()
                if (active && pinyinPage && input.contentEquals(buffer)) {
                    clickSound()
                    commit(word, remaining)
                }
            },
            close = { menuPopup?.dismiss() },
        )
        // A focusable picker makes Android restart the editor when it closes, turning any
        // remaining preedit (e.g. hao after selecting 泥) into literal text.
        openPopup(anchor, picker, anchor.width - dp(12), anchor.height + keyboardHeight - dp(12), focusable = false)
    }

    override fun onKeyDown(keyCode: Int, event: KeyEvent): Boolean {
        if (keyCode == KeyEvent.KEYCODE_BACK && menuPopup?.isShowing == true) {
            if (event.repeatCount == 0) event.startTracking()
            return true
        }
        return super.onKeyDown(keyCode, event)
    }

    override fun onKeyUp(keyCode: Int, event: KeyEvent): Boolean {
        if (keyCode == KeyEvent.KEYCODE_BACK && menuPopup?.isShowing == true) {
            if (!event.isCanceled) menuPopup?.dismiss()
            return true
        }
        return super.onKeyUp(keyCode, event)
    }

    private fun showPopup(anchor: View, content: View, widthDp: Int, palette: KeyboardPalette) {
        if (!active || !anchor.isAttachedToWindow) return
        // Large fonts and landscape can make either menu taller than the available window.
        val scroll = ScrollView(this).apply {
            background = palette.rounded(palette.keyBg, dp(12).toFloat())
            clipToOutline = true
            addView(content)
        }
        val width = minOf(dp(widthDp), anchor.width - dp(12))
        openPopup(anchor, scroll, width, ViewGroup.LayoutParams.WRAP_CONTENT)
    }

    private fun openPopup(anchor: View, content: View, width: Int, height: Int, focusable: Boolean = true) {
        val popup = PopupWindow(content, width, height, focusable).apply {
            // A non-focusable grid needs outside events to dismiss; menus remain modal.
            isOutsideTouchable = !focusable
            inputMethodMode = PopupWindow.INPUT_METHOD_NOT_NEEDED
            elevation = dp(8).toFloat()
        }
        popup.setOnDismissListener { if (menuPopup === popup) menuPopup = null }
        menuPopup = popup
        popup.showAtLocation(anchor, Gravity.END or Gravity.BOTTOM, dp(6), dp(6))
    }

    override fun onHide() {
        if (active) requestHideSelf(0)
    }

    override fun onPaste() {
        if (!active) return
        val cm = getSystemService(Context.CLIPBOARD_SERVICE) as ClipboardManager
        val text = runCatching { cm.primaryClip?.getItemAt(0)?.coerceToText(this) }.getOrNull()
        if (!text.isNullOrEmpty()) {
            commitPending()
            // Explicit paste is not typed input and may contain private data.
            part = null
            currentInputConnection?.commitText(text, 1)
            lastWord = ""
            refreshCandidates()
        }
    }

    private fun switchIme() {
        val imm = getSystemService(Context.INPUT_METHOD_SERVICE) as InputMethodManager
        imm.showInputMethodPicker()
    }

    private fun openActivity(cls: Class<*>) {
        startActivity(Intent(this, cls).addFlags(Intent.FLAG_ACTIVITY_NEW_TASK))
    }

    private fun dp(value: Int) = (value * resources.displayMetrics.density).toInt()
}
