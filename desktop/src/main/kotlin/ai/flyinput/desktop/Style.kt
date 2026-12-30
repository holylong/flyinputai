package ai.flyinput.desktop

import java.awt.*
import java.awt.image.BufferedImage
import java.util.prefs.Preferences
import javax.swing.*
import javax.swing.border.EmptyBorder

internal enum class Theme(
    val title: String, val accent: Color, val pressed: Color, val surface: Color, val tint: Color,
    val line: Color, val keyShadow: Color, val logoTop: Color, val fold: Color,
) {
    GREEN("松绿", Color(0x087A49), Color(0x045733), Color(0xE5F6EC), Color(0xBDEDD2),
        Color(0xC4E6D3), Color(0xB6D9C6), Color(0x2BCB77), Color(0xA5EFCA)),
    BLUE("晴蓝", Color(0x2264DC), Color(0x184DB4), Color(0xF1F5FB), Color(0xD9E9FF),
        Color(0xDCE4F0), Color(0xD1DBEB), Color(0x4C98FF), Color(0xBBD4FF)),
}

// Only the standalone window loads its palette. Read-only profiles can still switch in memory.
private val settings by lazy { Preferences.userNodeForPackage(Theme::class.java) }
internal var theme = runCatching { Theme.valueOf(settings.get("theme", Theme.GREEN.name)) }.getOrDefault(Theme.GREEN)
    set(value) {
        field = value
        runCatching { settings.put("theme", value.name) }
    }

internal val ink = Color(0x192F36)
internal val muted = Color(0x52656C)
private val face by lazy {
    val fonts = GraphicsEnvironment.getLocalGraphicsEnvironment().availableFontFamilyNames.toSet()
    listOf("PingFang SC", "Microsoft YaHei UI", "Microsoft YaHei", "Noto Sans CJK SC", "WenQuanYi Micro Hei")
        .firstOrNull { it in fonts } ?: Font.SANS_SERIF
}

internal fun font(size: Int, bold: Boolean = false) = Font(face, if (bold) Font.BOLD else Font.PLAIN, size)
internal fun label(text: String, size: Int = 14, color: Color = muted, bold: Boolean = false) = JLabel(text).apply {
    font = font(size, bold)
    foreground = color
}
internal fun panel(layout: LayoutManager = BorderLayout()) = JPanel(layout).apply { isOpaque = false }
internal fun row(gap: Int = 8) = panel(FlowLayout(FlowLayout.LEFT, gap, 0))
internal fun pad(y: Int, x: Int = y) = EmptyBorder(y, x, y, x)

internal class Card(layout: LayoutManager, padding: Int) : JPanel(layout) {
    init {
        isOpaque = false
        border = pad(padding)
    }

    override fun paintComponent(g: Graphics) {
        val graphics = g.create() as Graphics2D
        graphics.setRenderingHint(RenderingHints.KEY_ANTIALIASING, RenderingHints.VALUE_ANTIALIAS_ON)
        graphics.color = theme.line
        graphics.fillRoundRect(0, 0, width, height, 28, 28)
        graphics.color = Color.WHITE
        graphics.fillRoundRect(1, 1, width - 2, height - 2, 26, 26)
        graphics.dispose()
    }
}

/** Mouse actions keep focus and the selection in the editor. Keyboard equivalents work there. */
internal class Button(caption: String, size: Int = 14, val key: Boolean = false, action: () -> Unit) : JButton(caption) {
    init {
        font = font(size, !key)
        isContentAreaFilled = false
        isBorderPainted = false
        isFocusable = false
        isRolloverEnabled = true
        border = pad(5, if (key) 2 else 12)
        foreground = ink
        addActionListener { action() }
    }

    override fun paintComponent(g: Graphics) {
        val graphics = g.create() as Graphics2D
        graphics.setRenderingHint(RenderingHints.KEY_ANTIALIASING, RenderingHints.VALUE_ANTIALIAS_ON)
        if (key) {
            graphics.color = theme.keyShadow
            graphics.fillRoundRect(0, 1, width, height - 1, 16, 16)
        }
        graphics.color = when {
            model.isPressed || (isSelected && model.isRollover) -> theme.pressed
            isSelected -> theme.accent
            model.isRollover && isEnabled -> theme.tint
            key -> Color.WHITE
            else -> theme.surface
        }
        graphics.fillRoundRect(0, 0, width, height - if (key) 2 else 0, 16, 16)
        graphics.dispose()
        foreground = if (isSelected || model.isPressed) Color.WHITE else ink
        super.paintComponent(g)
    }
}

internal class ThemeSwatch(private val choice: Theme, onChange: () -> Unit) : JButton() {
    init {
        preferredSize = Dimension(30, 32)
        isFocusable = false
        isContentAreaFilled = false
        isBorderPainted = false
        isRolloverEnabled = true
        toolTipText = "${choice.title}主题"
        getAccessibleContext().accessibleName = toolTipText
        addActionListener {
            if (choice != theme) {
                theme = choice
                onChange()
            }
        }
    }

    override fun paintComponent(g: Graphics) {
        with(g.create() as Graphics2D) {
            setRenderingHint(RenderingHints.KEY_ANTIALIASING, RenderingHints.VALUE_ANTIALIAS_ON)
            translate(width / 2, height / 2)
            color = if (model.isPressed) choice.pressed else choice.accent
            fillOval(-11, -11, 22, 22)
            if (model.isRollover) drawOval(-14, -14, 28, 28)
            if (choice == theme) {
                color = Color.WHITE
                stroke = BasicStroke(2.2f, BasicStroke.CAP_ROUND, BasicStroke.JOIN_ROUND)
                drawPolyline(intArrayOf(-5, -1, 5), intArrayOf(0, 4, -4), 3)
            }
            dispose()
        }
    }
}

/** Same paper plane as Android's ic_launcher, drawn at the requested desktop scale. */
internal fun logo(size: Int): BufferedImage {
    val image = BufferedImage(size, size, BufferedImage.TYPE_INT_ARGB)
    with(image.createGraphics()) {
        setRenderingHint(RenderingHints.KEY_ANTIALIASING, RenderingHints.VALUE_ANTIALIAS_ON)
        scale(size / 108.0, size / 108.0)
        paint = GradientPaint(0f, 0f, theme.logoTop, 98f, 108f, theme.accent)
        fillRoundRect(0, 0, 108, 108, 48, 48)
        color = Color.WHITE
        fillPolygon(intArrayOf(22, 87, 70, 53), intArrayOf(55, 26, 81, 64), 4)
        color = theme.fold
        fillPolygon(intArrayOf(53, 70, 48), intArrayOf(64, 81, 78), 3)
        dispose()
    }
    return image
}
