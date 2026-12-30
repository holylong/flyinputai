package ai.flyinput.keyboard.ime

import android.annotation.SuppressLint
import android.content.Context
import android.content.res.ColorStateList
import android.graphics.Canvas
import android.graphics.Paint
import android.graphics.Path
import android.graphics.RectF
import android.graphics.Typeface
import android.graphics.drawable.InsetDrawable
import android.graphics.drawable.RippleDrawable
import android.text.TextPaint
import android.text.TextUtils
import android.util.AttributeSet
import android.util.TypedValue
import android.view.Gravity
import android.view.MotionEvent
import android.view.ViewConfiguration
import android.widget.FrameLayout
import android.widget.ImageView
import android.widget.LinearLayout
import android.widget.TextView
import androidx.core.view.isVisible
import ai.flyinput.keyboard.R
import ai.flyinput.keyboard.data.KeyboardSize
import ai.flyinput.keyboard.data.Prefs
import kotlin.math.abs

/** One stable strip: tools at rest, the entire width for candidates while composing. */
class CandidateView @JvmOverloads constructor(
    context: Context,
    attrs: AttributeSet? = null,
) : FrameLayout(context, attrs) {
    interface Listener {
        fun onCandidate(text: String)
        fun onTheme()
        fun onMenu()
        fun onLayoutSwitch()
        fun onEmoji()
        fun onPaste()
        fun onHide()
    }

    var listener: Listener? = null
    var keyboardSize = KeyboardSize.STANDARD
        set(value) {
            if (field == value) return
            field = value
            resetPages()
            requestLayout()
        }
    private val density = resources.displayMetrics.density
    private fun dp(v: Float) = v * density
    private val normal = Typeface.create("sans-serif", Typeface.NORMAL)
    private val medium = Typeface.create("sans-serif-medium", Typeface.NORMAL)
    private val textPaint = TextPaint(Paint.ANTI_ALIAS_FLAG)
    private val line = Paint(Paint.ANTI_ALIAS_FLAG).apply {
        style = Paint.Style.STROKE
        strokeJoin = Paint.Join.ROUND
        strokeCap = Paint.Cap.ROUND
    }
    private val arrow = Path()
    private val prevArrow = RectF()
    private val nextArrow = RectF()
    private val hitTexts = ArrayList<Pair<RectF, String>>()
    private val slop = ViewConfiguration.get(context).scaledTouchSlop
    private var downX = 0f
    private var downY = 0f
    private var moved = false
    private var palette = KeyboardPalette.of(context, Prefs(context))
    private var items: List<String> = emptyList()
    private var leadingLabel = ""
    // Word widths vary. Multiplying the page number by the current page size skips items.
    private val pageStarts = arrayListOf(0)
    private var nextStart = 0

    private val tools = LinearLayout(context)
    private val layoutLabel = TextView(context).apply {
        setTextSize(TypedValue.COMPLEX_UNIT_DIP, 13f)
        typeface = medium
        isSingleLine = true
        setPadding(dp(4f).toInt(), 0, 0, 0)
    }
    private fun tool(icon: Int, description: Int, weight: Float = 1f, action: (Listener) -> Unit): LinearLayout {
        val button = LinearLayout(context).apply {
            gravity = Gravity.CENTER
            contentDescription = context.getString(description)
            isFocusable = true
            addView(ImageView(context).apply { setImageResource(icon) })
            setOnClickListener { listener?.let(action) }
        }
        tools.addView(button, LinearLayout.LayoutParams(0, LayoutParams.MATCH_PARENT, weight))
        return button
    }

    private val layoutButton: LinearLayout
    private val emojiButton: LinearLayout
    private val codeButton = TextView(context).apply {
        gravity = Gravity.CENTER
        setTextSize(TypedValue.COMPLEX_UNIT_DIP, 14f)
        typeface = medium
        minWidth = dp(48f).toInt()
        isSingleLine = true
        ellipsize = TextUtils.TruncateAt.START
        visibility = GONE
    }
    private val closeButton = TextView(context).apply {
        text = "×"
        setTextSize(TypedValue.COMPLEX_UNIT_DIP, 23f)
        gravity = Gravity.CENTER
        contentDescription = context.getString(R.string.character_close)
        visibility = GONE
        setOnClickListener { setItems(emptyList()) }
    }

    init {
        layoutDirection = LAYOUT_DIRECTION_LTR
        setWillNotDraw(false)
        tool(R.drawable.ic_tools, R.string.keyboard_tools, action = Listener::onMenu)
        layoutButton = tool(R.drawable.ic_keyboard, R.string.settings_layout_pinyin, 1.5f, Listener::onLayoutSwitch)
        layoutButton.addView(layoutLabel, LinearLayout.LayoutParams(LayoutParams.WRAP_CONTENT, LayoutParams.WRAP_CONTENT))
        emojiButton = tool(R.drawable.ic_emoji, R.string.keyboard_emoji, action = Listener::onEmoji)
        tool(R.drawable.ic_clipboard, R.string.menu_paste, action = Listener::onPaste)
        tool(R.drawable.ic_palette, R.string.settings_theme, action = Listener::onTheme)
        tool(R.drawable.ic_hide, R.string.menu_hide, action = Listener::onHide)
        addView(tools, LayoutParams.MATCH_PARENT, LayoutParams.MATCH_PARENT)
        addView(codeButton, LayoutParams(LayoutParams.WRAP_CONTENT, LayoutParams.MATCH_PARENT, Gravity.START).apply {
            marginStart = dp(5f).toInt()
        })
        addView(closeButton, dp(44f).toInt(), LayoutParams.MATCH_PARENT)
        updateButtons()
    }

    fun setTools(nineKey: Boolean?, allowEmoji: Boolean) {
        layoutButton.isVisible = nineKey != null
        emojiButton.isVisible = allowEmoji
        if (nineKey != null) {
            val target = if (nineKey) R.string.settings_layout_26 else R.string.settings_layout_9
            layoutLabel.text = context.getString(R.string.keyboard_layout_short, if (nineKey) 26 else 9)
            layoutButton.contentDescription = context.getString(R.string.menu_switch_layout, context.getString(target))
        }
    }

    private fun updateButtons() {
        val pressed = ColorStateList.valueOf(palette.pressedBg)
        for (i in 0 until tools.childCount) {
            val button = tools.getChildAt(i) as LinearLayout
            val icon = button.getChildAt(0) as ImageView
            icon.imageTintList = ColorStateList.valueOf(if (i == 0) palette.accent else palette.functionText)
            button.background = RippleDrawable(pressed, null, palette.rounded(palette.keyBg, dp(9f)))
        }
        layoutLabel.setTextColor(palette.functionText)
        closeButton.setTextColor(palette.functionText)
        codeButton.setTextColor(palette.accent)
        val chip = palette.rounded(palette.keyBg, dp(8f))
        val inset = dp(8f).toInt()
        codeButton.background = InsetDrawable(RippleDrawable(pressed, chip, null), 0, inset, 0, inset)
        codeButton.setPadding(inset, 0, inset, 0)
    }

    fun setPalette(p: KeyboardPalette) {
        if (palette === p) return
        palette = p
        updateButtons()
        invalidate()
    }

    fun setItems(newItems: List<String>, label: String = "", dismissible: Boolean = false, browse: (() -> Unit)? = null) {
        codeButton.setOnClickListener(if (browse == null) null else OnClickListener { browse() })
        if (newItems == items && label == leadingLabel && codeButton.isVisible == (browse != null) &&
            closeButton.isVisible == dismissible) return
        items = newItems
        leadingLabel = label
        tools.isVisible = newItems.isEmpty() && label.isEmpty()
        closeButton.isVisible = dismissible
        codeButton.isVisible = browse != null
        codeButton.text = if (browse == null) null else context.getString(R.string.character_code, label)
        codeButton.contentDescription = if (browse == null) null else context.getString(R.string.character_picker, label)
        resetPages()
    }

    private fun resetPages() {
        pageStarts.clear()
        pageStarts.add(0)
        nextStart = 0
        hitTexts.clear()
        prevArrow.setEmpty()
        nextArrow.setEmpty()
        invalidate()
    }

    override fun onMeasure(widthMeasureSpec: Int, heightMeasureSpec: Int) {
        val h = resolveSize(dp(keyboardSize.candidateHeightDp.toFloat()).toInt(), heightMeasureSpec)
        val limit = MeasureSpec.getSize(widthMeasureSpec) / 4
        if (codeButton.maxWidth != limit) codeButton.maxWidth = limit
        super.onMeasure(widthMeasureSpec, MeasureSpec.makeMeasureSpec(h, MeasureSpec.EXACTLY))
    }

    override fun onSizeChanged(w: Int, h: Int, oldw: Int, oldh: Int) {
        super.onSizeChanged(w, h, oldw, oldh)
        resetPages()
    }

    private fun Paint.baseline() = (height - ascent() - descent()) / 2f

    override fun onDraw(canvas: Canvas) {
        canvas.drawColor(palette.background)
        line.color = palette.divider
        line.strokeWidth = dp(1f)
        canvas.drawLine(0f, 0f, width.toFloat(), 0f, line)
        if (tools.isVisible) return
        hitTexts.clear()
        prevArrow.setEmpty()
        nextArrow.setEmpty()
        val start = pageStarts.last()
        val arrowWidth = dp(40f)
        val end = when {
            items.isEmpty() -> width.toFloat()
            start == 0 -> width - arrowWidth
            else -> width - arrowWidth * 2
        }
        var x = if (closeButton.isVisible) closeButton.right.toFloat() else dp(5f)
        val pad = dp(9f)
        if (codeButton.isVisible) {
            x = codeButton.right + dp(3f)
        } else if (leadingLabel.isNotEmpty()) {
            textPaint.color = palette.hintText
            textPaint.textSize = dp(13f)
            textPaint.typeface = normal
            val limit = if (items.isEmpty()) end - x else (end - x) / 3f
            val label = TextUtils.ellipsize(leadingLabel, textPaint, limit.coerceAtLeast(0f), TextUtils.TruncateAt.END).toString()
            canvas.drawText(label, x, textPaint.baseline(), textPaint)
            x += textPaint.measureText(label) + dp(4f)
        }
        nextStart = start
        for (i in start until items.size) {
            val text = items[i]
            textPaint.typeface = if (i == 0) medium else normal
            textPaint.textSize = dp(21f) * keyboardSize.labelScale
            val space = end - x - pad * 2
            if (space <= 0f || (i != start && textPaint.measureText(text) > space)) break
            val shown = TextUtils.ellipsize(text, textPaint, space, TextUtils.TruncateAt.END).toString()
            val cellWidth = maxOf(dp(43f), textPaint.measureText(shown) + pad * 2)
            val cell = RectF(x, 0f, minOf(x + cellWidth, end), height.toFloat())
            textPaint.color = if (i == 0) palette.accent else palette.keyText
            canvas.drawText(shown, cell.centerX() - textPaint.measureText(shown) / 2, textPaint.baseline(), textPaint)
            hitTexts.add(cell to text)
            x = cell.right
            nextStart = i + 1
        }
        if (start > 0) {
            prevArrow.set(end, 0f, end + arrowWidth, height.toFloat())
            drawArrow(canvas, prevArrow, false)
        }
        if (nextStart > start && nextStart < items.size) {
            nextArrow.set(width - arrowWidth, 0f, width.toFloat(), height.toFloat())
            drawArrow(canvas, nextArrow, true)
        }
    }

    private fun drawArrow(canvas: Canvas, rect: RectF, forward: Boolean) {
        val x = rect.centerX()
        val y = rect.centerY()
        val dx = dp(if (forward) 2.6f else -2.6f)
        arrow.reset()
        arrow.moveTo(x - dx, y - dp(5f))
        arrow.lineTo(x + dx, y)
        arrow.lineTo(x - dx, y + dp(5f))
        line.color = palette.functionText
        line.strokeWidth = dp(1.9f)
        canvas.drawPath(arrow, line)
    }

    private fun turnPage(forward: Boolean) {
        when {
            forward && nextStart in (pageStarts.last() + 1) until items.size -> pageStarts.add(nextStart)
            !forward && pageStarts.size > 1 -> pageStarts.removeAt(pageStarts.lastIndex)
            else -> return
        }
        invalidate()
    }

    @SuppressLint("ClickableViewAccessibility")
    override fun onTouchEvent(event: MotionEvent): Boolean {
        if (items.isEmpty()) return false
        val dx = event.x - downX
        val dy = event.y - downY
        when (event.actionMasked) {
            MotionEvent.ACTION_DOWN -> {
                downX = event.x
                downY = event.y
                moved = false
            }
            MotionEvent.ACTION_MOVE -> if (abs(dx) > slop || abs(dy) > slop) moved = true
            MotionEvent.ACTION_UP -> when {
                abs(dx) > maxOf(dp(24f), abs(dy)) -> turnPage(dx < 0)
                moved || abs(dx) > slop || abs(dy) > slop -> Unit
                prevArrow.contains(downX, downY) -> turnPage(false)
                nextArrow.contains(downX, downY) -> turnPage(true)
                else -> hitTexts.firstOrNull { it.first.contains(downX, downY) }?.let { listener?.onCandidate(it.second) }
            }
        }
        return true
    }
}
