package ai.flyinput.keyboard.ime

import ai.flyinput.keyboard.engine.Lexicon

enum class KeyAction {
    CHAR, SHIFT, DELETE, ENTER, SPACE, LANG,
    SYMBOLS, NUMBERS, LETTERS, NEXT_PANEL,
}

enum class KeyStyle { LETTER, T9, FUNCTION, SPACE }

class KeySpec(
    val label: String,
    val chars: String = "",
    val weight: Float = 1f,
    val action: KeyAction = KeyAction.CHAR,
    val style: KeyStyle = KeyStyle.LETTER,
    /** Printed in the corner and inserted literally on long press, even for T9 digits. */
    val hint: String = "",
)

enum class Page { LETTERS, SYMBOLS, NUMBERS, EMOJI }

/** Each page has four rows. Changing input mode should not move the editor or the space bar. */
object Layouts {
    private fun key(text: String, weight: Float = 1f) = KeySpec(text, text, weight)
    private fun function(label: String, action: KeyAction, weight: Float = 1f) =
        KeySpec(label, weight = weight, action = action, style = KeyStyle.FUNCTION)
    private fun delete(weight: Float = 1f) = function("⌫", KeyAction.DELETE, weight)
    private fun enter(label: String, weight: Float = 1f) = function(label, KeyAction.ENTER, weight)
    private fun space(chinese: Boolean, weight: Float) = KeySpec(if (chinese) "空格" else "Space",
        weight = weight, action = KeyAction.SPACE, style = KeyStyle.SPACE)

    private fun bottom(langLabel: String?, enterLabel: String, chinese: Boolean) = listOfNotNull(
        function("符号", KeyAction.SYMBOLS, 12f),
        function("123", KeyAction.NUMBERS, 13f),
        key(if (chinese) "，" else ",", 10f),
        space(chinese, 30f),
        key(if (chinese) "。" else ".", 10f),
        langLabel?.let { function(it, KeyAction.LANG, 12f) },
        enter(enterLabel, if (langLabel == null) 25f else 13f),
    )

    fun letters(shifted: Boolean, caps: Boolean, langLabel: String?, enterLabel: String, chinese: Boolean): List<List<KeySpec>> {
        fun letters(row: String, hints: String = "") = row.mapIndexed { i, c ->
            val value = if (shifted || caps) c.uppercase() else c.toString()
            KeySpec(if (chinese) c.uppercase() else value, value, hint = hints.getOrNull(i)?.toString().orEmpty())
        }
        // Pinyin has no uppercase state. Use that position for the other two common sentence marks.
        val left = if (chinese) KeySpec("？", "？", 1.5f, style = KeyStyle.FUNCTION, hint = "！")
            else function(if (caps) "⇪" else "⇧", KeyAction.SHIFT, 1.5f)
        return listOf(
            letters("qwertyuiop", "1234567890"),
            letters("asdfghjkl"),
            listOf(left) + letters("zxcvbnm") + delete(1.5f),
            bottom(langLabel, enterLabel, chinese),
        )
    }

    /** The middle three columns are aligned with the number pad. 1 and 0 remain literals. */
    fun t9(langLabel: String, enterLabel: String): List<List<KeySpec>> {
        fun digit(d: Char): KeySpec {
            val letters = Lexicon.t9Letters(d)
            val digit = d.toString()
            return KeySpec(letters.ifEmpty { digit }, digit, 24f, style = KeyStyle.T9,
                hint = if (letters.isEmpty()) "" else digit)
        }
        return listOf(
            listOf(side("？"), digit('1'), digit('2'), digit('3'), delete(14f)),
            listOf(side("！"), digit('4'), digit('5'), digit('6'), side("@")),
            listOf(side("、"), digit('7'), digit('8'), digit('9'), side("0")),
            bottom(langLabel, enterLabel, true),
        )
    }

    private fun side(text: String) = KeySpec(text, text, 14f, style = KeyStyle.FUNCTION)

    /** A manually opened pad has a way back. A numeric editor never offers a dead ABC key. */
    fun numeric(enterLabel: String, field: Boolean = true, chinese: Boolean = false): List<List<KeySpec>> {
        fun d(digit: String) = key(digit, 24f)
        val bottom = if (field) listOf(side("/"), d(":"), d("0"), d("."), enter(enterLabel, 14f))
        else listOf(function("符号", KeyAction.SYMBOLS, 14f), function("返回", KeyAction.LETTERS, 24f),
            d("0"), space(chinese, 24f), enter(enterLabel, 14f))
        return listOf(
            listOf(side("+"), d("1"), d("2"), d("3"), delete(14f)),
            listOf(side("-"), d("4"), d("5"), d("6"), side(if (field) "#" else ".")),
            listOf(side("*"), d("7"), d("8"), d("9"), side(if (field) "," else "#")),
            bottom,
        )
    }

    private val symbols = listOf(
        "， 。 ？ ！ 、 ： ； …   “ ” ‘ ’ （ ） 《 》   【 】 ～ — · ￥ ％ @",
        ", . ? ! : ; ' \"   @ # $ % & * - +   ( ) / \\ _ = ~ `",
        "[ ] { } < > ^ |   © ® ° ℃ × ÷ ± ≠   ← → ↑ ↓ ★ ♥ ✓ ※",
    )

    // Delimit whole glyphs, not UTF-16 units: modifiers and joined emoji must stay together.
    private val emoji = listOf(
        "😀 😃 😄 😁 😆 😅 🤣   😂 🙂 🙃 😉 😊 😇 🥰   😍 🤩 😘 😗 😚 😙 😋",
        "😛 😜 🤪 😝 🤑 🤗 🤭   🤫 🤔 🤐 🤨 😐 😑 😶   😏 😒 🙄 😬 😌 😔 😪",
        "🤤 😴 😷 🤒 🤕 🤢 👍   👎 👌 ✌️ 🤞 🤟 🤘 🤙   👈 👉 👆 👇 ☝️ ✋ 🤚",
        "🖐 ❤️ 🧡 💛 💚 💙 💜   🖤 🤍 💔 ❤️‍🔥 💯 💢 💥   💫 ⭐ 🌟 🎉 🌹 🙏 👏",
    )

    fun panelCount(page: Page) = when (page) {
        Page.SYMBOLS -> symbols.size
        Page.EMOJI -> emoji.size
        else -> 1
    }

    fun panel(page: Page, index: Int, chinese: Boolean, enterLabel: String): List<List<KeySpec>> {
        require(page == Page.SYMBOLS || page == Page.EMOJI)
        val faces = page == Page.EMOJI
        val panels = if (faces) emoji else symbols
        val rows = panels[index].split("   ").map { row -> row.split(' ').map { key(it) } }
        val next = if (faces) "${index + 1}/${panels.size} ›" else listOf("英符", "更多", "中符")[index]
        return rows + listOf(listOf(
            function("返回", KeyAction.LETTERS, 14f),
            function("123", KeyAction.NUMBERS, 13f),
            function(next, KeyAction.NEXT_PANEL, 17f),
            space(chinese, 28f), delete(14f), enter(enterLabel, 14f),
        ))
    }
}
