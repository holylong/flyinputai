package ai.flyinput.desktop

import ai.flyinput.keyboard.engine.Lexicon
import java.awt.*
import javax.swing.*

/** Visible keys and hardware keys use the same commands, including page-local selection. */
internal class KeyboardPanel(
    private val press: (String) -> Unit,
    private val select: (Int) -> Unit,
    private val filter: (String) -> Unit,
) : JPanel(BorderLayout(0, 12)) {
    private val layout = CardLayout()
    private val pad = panel(layout)
    private val code = label("", 18, theme.accent, true)
    private val tabs = row(4)
    private val page = label("")
    private val previous = Button("上一页") { press("Page_Up") }
    private val next = Button("下一页") { press("Page_Down") }
    private val picks = panel(GridLayout(1, 0, 6, 0))
    private val tip = label("")

    init {
        isOpaque = false
        val paging = row(6).apply { add(previous); add(page); add(next) }
        val bar = panel(BorderLayout(8, 0)).apply {
            add(code, BorderLayout.WEST)
            add(tabs)
            add(paging, BorderLayout.EAST)
            preferredSize = Dimension(0, 34)
        }
        add(Card(BorderLayout(0, 6), 14).apply {
            add(bar, BorderLayout.NORTH)
            add(picks)
            preferredSize = Dimension(0, 113)
        }, BorderLayout.NORTH)
        for (mode in Mode.entries) pad.add(buildKeys(mode), mode.name)
        pad.preferredSize = Dimension(0, 222)
        add(pad)
        add(tip, BorderLayout.SOUTH)
    }

    fun display(view: InputView) {
        layout.show(pad, view.mode.name)
        code.foreground = theme.accent
        val empty = view.words.isEmpty()
        code.text = when {
            view.code.isNotEmpty() -> view.code
            empty -> "候选区"
            else -> "联想"
        }
        tabs.removeAll()
        if (view.readings.isNotEmpty()) {
            for (name in listOf("") + view.readings) {
                tabs.add(Button(name.ifEmpty { "全部" }, 13) { filter(name) }.apply {
                    isSelected = view.filter == name
                    border = pad(4, 9)
                })
            }
        }
        previous.isVisible = view.pages > 1
        next.isVisible = view.pages > 1
        previous.isEnabled = view.page > 1
        next.isEnabled = view.page < view.pages
        page.text = if (view.pages > 1) "${view.page} / ${view.pages}" else ""
        picks.removeAll()
        if (empty) {
            val prompt = when (view.mode) {
                Mode.PINYIN -> "试试输入 nihao 或 zg，再按空格输入「你好」或「中国」。"
                Mode.T9 -> "按 64426 输入「你好」；按 926 后选择 yao，查找「妖」。"
                Mode.ENGLISH -> "输入 hel 试试英文补全。按空格保留原词，或点选候选词。"
            }
            picks.add(label(prompt, 15))
        } else {
            view.words.forEachIndexed { i, word ->
                val prefix = if (view.selected < 0) "" else view.labels[i] + "  "
                picks.add(Button(prefix + word, if (word.length > 2) 14 else 17) { select(i) }.apply {
                    isSelected = i == view.selected
                    toolTipText = word
                    border = pad(2)
                })
            }
        }
        tip.text = when {
            view.code.isEmpty() && !empty -> "按 ↓ 选取联想词，或继续输入。     Esc 关闭联想"
            view.mode == Mode.T9 -> "2–9 输入   ·   Tab 筛选读音   ·   A S D F G H J K L 选字   ·   - / = 翻页   ·   Esc 取消"
            view.mode == Mode.ENGLISH -> "空格 确认并加空格   ·   1–9 选词   ·   回车 保留原文   ·   Esc 取消   ·   Shift 切换中文"
            else -> "空格 选中   ·   1–9 选词   ·   - / = 翻页   ·   回车 保留原文   ·   Esc 取消   ·   Ctrl + ; 切换九键"
        }
        revalidate()
        repaint()
    }

    private fun buildKeys(mode: Mode): JPanel {
        val rows = if (mode == Mode.T9) listOf("234", "567", "89") else listOf("qwertyuiop", "asdfghjkl", "zxcvbnm")
        val keyboard = panel(GridLayout(4, 1, 0, 7))
        rows.forEachIndexed { index, chars ->
            val inset = if (mode == Mode.T9) 0 else index * 34
            val keys = panel(GridLayout(1, 0, 7, 0)).apply { border = pad(0, inset) }
            if (mode == Mode.T9 && index == 2) keys.add(key("筛选", "Tab"))
            for (c in chars) {
                val caption = if (mode == Mode.T9) "$c    ${Lexicon.t9Letters(c)}" else c.uppercase()
                keys.add(key(caption, c.toString()))
            }
            keyboard.add(keys)
        }
        val actions = panel(BorderLayout(7, 0))
        val en = mode == Mode.ENGLISH
        actions.add(panel(GridLayout(1, 2, 7, 0)).apply {
            preferredSize = Dimension(205, 0)
            add(key("取消", "Escape")); add(key(if (en) "," else "，", ","))
        }, BorderLayout.WEST)
        actions.add(key("空格", " ").apply { isSelected = true })
        actions.add(panel(GridLayout(1, 3, 7, 0)).apply {
            preferredSize = Dimension(305, 0)
            add(key(if (en) "." else "。", ".")); add(key("退格", "BackSpace")); add(key("回车", "Return"))
        }, BorderLayout.EAST)
        keyboard.add(actions)
        return keyboard
    }

    private fun key(label: String, code: String) = Button(label, 17, key = true) { press(code) }
}
