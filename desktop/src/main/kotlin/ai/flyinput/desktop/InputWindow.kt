package ai.flyinput.desktop

import java.awt.*
import java.awt.datatransfer.StringSelection
import java.awt.event.*
import javax.swing.*
import javax.swing.event.DocumentEvent
import javax.swing.event.DocumentListener
import javax.swing.text.DefaultEditorKit
import javax.swing.undo.UndoManager

internal class InputWindow(dict: Dictionary) : JFrame("飞语输入法 · 独立窗口 · FlyInput") {
    private val history = SessionHistory(dict.lexicon)
    private val session = InputSession(dict, history)
    private val brand = JLabel()
    private val subtitle = label("独立窗口  ·  本地词库 %,d 词".format(dict.lexicon.size), 13)
    private val editor = JTextArea()
    private val counter = label("0 字")
    private val copy = Button("复制全文") { copyAll() }.apply { isSelected = true }
    private val undo = UndoManager()
    private val keys = KeyboardPanel(::virtualKey, { insert(session.pick(it)) }, {
        session.filterBy(it)
        refresh()
    })
    private val modes = Mode.entries.associateWith { mode ->
        Button(mode.title, 15) { if (session.mode != mode) insert(session.switchTo(mode)) }
    }

    init {
        defaultCloseOperation = DISPOSE_ON_CLOSE
        addWindowListener(object : WindowAdapter() {
            override fun windowOpened(e: WindowEvent) { editor.requestFocusInWindow() }
        })
        contentPane = JPanel(BorderLayout(0, 14)).apply {
            border = pad(18, 24)
            val top = panel(BorderLayout(12, 0))
            top.add(brand, BorderLayout.WEST)
            top.add(panel(GridLayout(2, 1)).apply {
                add(label("飞语输入法", 20, ink, true))
                add(subtitle)
            })
            top.add(row(5).apply {
                border = pad(7, 0)
                add(label("主题"))
                Theme.entries.forEach { add(ThemeSwatch(it, ::applyTheme)) }
                add(Box.createHorizontalStrut(16))
                modes.values.forEach { add(it) }
            }, BorderLayout.EAST)
            add(top, BorderLayout.NORTH)
            add(editorCard())
            add(keys, BorderLayout.SOUTH)
        }
        minimumSize = Dimension(790, 635)
        size = Dimension(946, 730)
        setLocationRelativeTo(null)
        applyTheme()
    }

    private fun applyTheme() {
        iconImage = logo(96)
        brand.icon = ImageIcon(logo(48))
        subtitle.foreground = theme.accent
        contentPane.background = theme.surface
        editor.caretColor = theme.accent
        editor.selectionColor = theme.tint
        refresh()
        repaint()
    }

    private fun editorCard(): JPanel {
        editor.apply {
            // This window already supplies an IME; do not pass its keys through the OS IME again.
            enableInputMethods(false)
            focusTraversalKeysEnabled = false
            font = font(21)
            foreground = ink
            selectedTextColor = ink
            lineWrap = true
            wrapStyleWord = true
            document.addUndoableEditListener(undo)
            document.addDocumentListener(changes { counter.text = "${document.length} 字" })
            addKeyListener(EditorKeys())
            addMouseListener(object : MouseAdapter() {
                override fun mousePressed(e: MouseEvent) = cancel()
            })
        }
        val controls = row(6).apply {
            add(Button("本次记录") { showHistory() })
            add(Button("使用帮助") { showHelp() })
            add(Button("清空") {
                cancel()
                editor.text = ""
            }.apply { toolTipText = "可用 Ctrl + Z 撤销" })
            add(copy)
        }
        return Card(BorderLayout(0, 12), 16).apply {
            add(panel(BorderLayout()).apply {
                add(row(6).apply { add(label("输入区", 16, ink, true)); add(counter) })
                add(controls, BorderLayout.EAST)
            }, BorderLayout.NORTH)
            add(JScrollPane(editor).apply { border = pad(0, 5) })
        }
    }

    private fun refresh() {
        modes.forEach { (mode, button) -> button.isSelected = session.mode == mode }
        keys.display(session.view())
    }

    private fun cancel() {
        session.reset()
        refresh()
    }

    private fun insert(text: String?): Boolean {
        if (!text.isNullOrEmpty()) editor.replaceSelection(text)
        refresh()
        return text != null
    }

    private fun virtualKey(key: String) {
        if (insert(session.press(key))) return
        when (key) {
            "BackSpace" -> editor.actionMap.get(DefaultEditorKit.deletePrevCharAction)
                .actionPerformed(ActionEvent(editor, ActionEvent.ACTION_PERFORMED, key))
            "Return" -> editor.replaceSelection("\n")
            else -> if (key.length == 1) editor.replaceSelection(key)
        }
    }

    private inner class EditorKeys : KeyAdapter() {
        private var shiftOnly = false

        override fun keyPressed(e: KeyEvent) {
            shiftOnly = e.keyCode == KeyEvent.VK_SHIFT && !e.isControlDown && !e.isAltDown && !e.isMetaDown
            if (e.isControlDown || e.isMetaDown || e.isAltDown) {
                if (e.keyCode == KeyEvent.VK_SEMICOLON && e.isControlDown) {
                    insert(session.press("ToggleLayout"))
                    e.consume()
                } else if (e.keyCode == KeyEvent.VK_Z && !e.isAltDown) {
                    cancel()
                    if (e.isShiftDown && undo.canRedo()) undo.redo() else if (!e.isShiftDown && undo.canUndo()) undo.undo()
                    e.consume()
                } else if (!e.isActionKey && !e.isModifier()) cancel()
                return
            }
            val key = when (e.keyCode) {
                KeyEvent.VK_BACK_SPACE -> "BackSpace"
                KeyEvent.VK_ENTER -> "Return"
                KeyEvent.VK_ESCAPE -> "Escape"
                KeyEvent.VK_TAB -> "Tab"
                KeyEvent.VK_UP -> "Up"
                KeyEvent.VK_DOWN -> "Down"
                KeyEvent.VK_LEFT -> "Left"
                KeyEvent.VK_RIGHT -> "Right"
                KeyEvent.VK_PAGE_UP -> "Page_Up"
                KeyEvent.VK_PAGE_DOWN -> "Page_Down"
                KeyEvent.VK_DELETE, KeyEvent.VK_HOME, KeyEvent.VK_END -> return cancel()
                else -> return
            }
            if (insert(session.press(key))) e.consume()
        }

        private fun KeyEvent.isModifier() = keyCode == KeyEvent.VK_CONTROL || keyCode == KeyEvent.VK_META ||
            keyCode == KeyEvent.VK_SHIFT || keyCode == KeyEvent.VK_ALT

        override fun keyTyped(e: KeyEvent) {
            if (!e.isControlDown && !e.isAltDown && !e.isMetaDown && e.keyChar in ' '..'~' &&
                insert(session.press(e.keyChar.toString()))) e.consume()
        }

        override fun keyReleased(e: KeyEvent) {
            if (shiftOnly && e.keyCode == KeyEvent.VK_SHIFT) insert(session.press("ToggleLanguage"))
            shiftOnly = false
        }
    }

    private fun copyAll() {
        if (session.composing) insert(session.commitPending())
        try {
            if (editor.text.isEmpty()) return
            toolkit.systemClipboard.setContents(StringSelection(editor.text), null)
            copy.text = "已复制"
        } catch (_: IllegalStateException) {
            copy.text = "请重试"
        }
        Timer(1400) { copy.text = "复制全文" }.apply { isRepeats = false; start() }
    }

    private fun showHistory() {
        val search = JTextField(22).apply {
            font = font(16); caretColor = theme.accent; selectionColor = theme.tint; selectedTextColor = ink
        }
        val words = JList<String>().apply {
            font = font(17); visibleRowCount = 8; selectionBackground = theme.tint; selectionForeground = ink
        }
        fun update() = words.setListData(history.find(search.text).toTypedArray())
        search.document.addDocumentListener(changes { update() })
        val remember = JCheckBox("本次窗口内按选词时间和次数调整排序", history.enabled).apply {
            font = font(15)
            addActionListener {
                history.enabled = isSelected
                session.refreshRanking()
                refresh()
                update()
            }
        }
        val view = panel(BorderLayout(0, 10)).apply {
            add(panel(GridLayout(0, 1)).apply {
                add(remember)
                add(label("取消勾选或关闭窗口即清除，最多 300 项。"))
                add(label("搜索汉字或拼音"))
                add(search)
            }, BorderLayout.NORTH)
            add(JScrollPane(words))
        }
        update()
        val choice = JOptionPane.showOptionDialog(this, view, "本次记录", JOptionPane.DEFAULT_OPTION,
            JOptionPane.PLAIN_MESSAGE, null, arrayOf("插入选中词", "关闭"), "关闭")
        if (choice == 0) words.selectedValue?.let { cancel(); editor.replaceSelection(it) }
        editor.requestFocusInWindow()
    }

    private fun showHelp() {
        val help = """
            全拼可混合简拼，如 nihao、zg。九键用 2–9，Tab 切换读音。
            连打时可先选前面的字词，后面的拼音会保留，继续选字即可。
            空格确认，方向键选词，- / = 翻页，回车输入原文，Esc 取消。
            单按 Shift 切换中英文，Ctrl + ; 切换全拼和九键。
            九键用 A S D F G H J K L 选词，其他模式用 1–9。
            记录默认关闭。复制全文会将内容放入系统剪贴板。

            本窗口的主题不改变系统输入源。Ubuntu 用户可安装飞语的
            IBus 包，在「设置 → 键盘」添加飞语，按 Super + 空格切换。
            在其他应用输入拼音，候选栏出现「飞语」才是系统版在工作。
        """.trimIndent()
        val tabs = JTabbedPane().apply { font = font(14) }
        fun tab(title: String, text: String) {
            tabs.addTab(title, JScrollPane(JTextArea(text, 12, 40).apply {
                isEditable = false; font = font(15); lineWrap = true; wrapStyleWord = true
                border = pad(12); caretPosition = 0
            }))
        }
        tab("使用说明", help)
        tab("词库许可", javaClass.getResource("/dictionary-notices.txt")!!.readText())
        JOptionPane.showMessageDialog(this, tabs, "飞语输入法", JOptionPane.PLAIN_MESSAGE)
        editor.requestFocusInWindow()
    }
}

private fun changes(action: () -> Unit) = object : DocumentListener {
    override fun insertUpdate(e: DocumentEvent) = action()
    override fun removeUpdate(e: DocumentEvent) = action()
    override fun changedUpdate(e: DocumentEvent) = action()
}
