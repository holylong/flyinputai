package ai.flyinput.keyboard.ime

import android.annotation.SuppressLint
import android.content.Context
import android.graphics.Canvas
import android.graphics.Paint
import android.graphics.Path
import android.graphics.Rect
import android.graphics.RectF
import android.graphics.Typeface
import android.os.Handler
import android.os.Looper
import android.util.AttributeSet
import android.view.HapticFeedbackConstants
import android.view.MotionEvent
import android.view.View
import android.view.ViewConfiguration
import ai.flyinput.keyboard.data.KeyboardSize
import ai.flyinput.keyboard.data.Prefs

/** Keys and previews share one canvas. Hit regions include the gaps between keycaps. */
class KeyboardView @JvmOverloads constructor(
    context: Context,
    attrs: AttributeSet? = null,
) : View(context, attrs) {
    interface Listener {
        fun onKey(key: KeySpec)
        fun onHint(text: String)
    }

    private val density = resources.displayMetrics.density
    private var keyboardSize = KeyboardSize.STANDARD
    private var keyHeightDp = keyboardSize.defaultKeyHeightDp
    private fun dp(v: Float) = v * density
    private fun labelDp(v: Float) = dp(v * keyboardSize.labelScale)

    private val keyPaint = Paint(Paint.ANTI_ALIAS_FLAG)
    private val labelPaint = Paint(Paint.ANTI_ALIAS_FLAG).apply { textAlign = Paint.Align.CENTER }
    private val mediumPaint = Paint(Paint.ANTI_ALIAS_FLAG).apply {
        textAlign = Paint.Align.CENTER
        typeface = Typeface.create("sans-serif-medium", Typeface.NORMAL)
    }
    private val hintPaint = Paint(Paint.ANTI_ALIAS_FLAG).apply { textAlign = Paint.Align.RIGHT }
    private val iconPaint = Paint(Paint.ANTI_ALIAS_FLAG).apply {
        style = Paint.Style.STROKE
        strokeJoin = Paint.Join.ROUND
        strokeCap = Paint.Cap.ROUND
        strokeWidth = 1.8f
    }
    // Normalized 24 x 24 icons avoid font-dependent missing or tiny backspace/shift glyphs.
    private val backspace = Path().apply {
        moveTo(8f, 4f); lineTo(20f, 4f); quadTo(22f, 4f, 22f, 6f)
        lineTo(22f, 18f); quadTo(22f, 20f, 20f, 20f)
        lineTo(8f, 20f); lineTo(1.5f, 12f); close()
        moveTo(11f, 9f); lineTo(17f, 15f); moveTo(17f, 9f); lineTo(11f, 15f)
    }
    private val shift = Path().apply {
        moveTo(12f, 3f); lineTo(22f, 13f); lineTo(17f, 13f); lineTo(17f, 20f)
        lineTo(7f, 20f); lineTo(7f, 13f); lineTo(2f, 13f); close()
    }
    private val ink = Rect()
    private var palette = KeyboardPalette.of(context, Prefs(context))
    private var rows: List<List<KeySpec>> = emptyList()
    private val keyRects = ArrayList<List<RectF>>()
    private var pressedRow = -1
    private var pressedCol = -1
    private var pointerId = MotionEvent.INVALID_POINTER_ID
    private var held = false
    private var listening = false
    private var showPreview = true
    private var chinese = true
    var listener: Listener? = null

    fun setPalette(p: KeyboardPalette, chineseMode: Boolean) {
        palette = p
        chinese = chineseMode
        invalidate()
    }

    fun setRows(newRows: List<List<KeySpec>>) {
        cancelPress()
        val heightChanged = rows.size != newRows.size
        rows = newRows
        computeGeometry()
        if (heightChanged) requestLayout()
        invalidate()
    }

    fun setHapticEnabled(enabled: Boolean) {
        listening = enabled
    }

    fun setPreviewEnabled(enabled: Boolean) {
        showPreview = enabled
    }

    fun setSizing(size: KeyboardSize, heightDp: Int) {
        if (keyboardSize == size && keyHeightDp == heightDp) return
        keyboardSize = size
        keyHeightDp = heightDp
        requestLayout()
        invalidate()
    }

    override fun onMeasure(widthMeasureSpec: Int, heightMeasureSpec: Int) {
        val width = MeasureSpec.getSize(widthMeasureSpec)
        val keyArea = keyboardSize.keysHeightDp(rows.size.coerceAtLeast(1), keyHeightDp)
        val height = dp(keyArea.toFloat()).toInt() + paddingTop + paddingBottom
        setMeasuredDimension(width, resolveSize(height, heightMeasureSpec))
    }

    override fun onSizeChanged(w: Int, h: Int, oldw: Int, oldh: Int) {
        super.onSizeChanged(w, h, oldw, oldh)
        computeGeometry()
    }

    private fun computeGeometry() {
        keyRects.clear()
        if (rows.isEmpty() || width == 0 || height == 0) return
        val gap = dp(KeyboardSize.ROW_GAP_DP.toFloat())
        val margin = dp(3f)
        val pitch = (height - gap) / rows.size
        rows.forEachIndexed { r, row ->
            // Stagger ASDF by half a key without drawing two blank, tappable Shift keys.
            val inset = if (r == 1 && rows.first().size == 10) (width - margin * 2) / 20 else 0f
            val totalWeight = row.sumOf { it.weight.toDouble() }.toFloat()
            val unit = (width - 2 * (margin + inset)) / totalWeight
            var x = margin + inset
            val y = gap + r * pitch
            keyRects.add(row.map { key ->
                val left = x
                x += unit * key.weight
                RectF(left + dp(1.8f), y, x - dp(1.8f), y + pitch - gap)
            })
        }
    }

    override fun onDraw(canvas: Canvas) {
        canvas.drawColor(palette.background)
        if (keyRects.isEmpty()) return
        rows.forEachIndexed { r, row ->
            row.forEachIndexed { c, key ->
                drawKey(canvas, key, keyRects[r][c], r == pressedRow && c == pressedCol)
            }
        }
        if (showPreview) drawPreview(canvas)
    }

    private fun drawKey(canvas: Canvas, key: KeySpec, rect: RectF, pressed: Boolean) {
        val radius = dp(6.5f)
        val enter = key.action == KeyAction.ENTER
        if (!pressed) {
            keyPaint.color = palette.keyText
            keyPaint.alpha = 32
            canvas.drawRoundRect(rect.left, rect.top + dp(1f), rect.right, rect.bottom + dp(1f), radius, radius, keyPaint)
        }
        keyPaint.color = when {
            pressed -> palette.pressedBg
            enter -> palette.accent
            key.action == KeyAction.LANG -> palette.keyBg
            key.style == KeyStyle.FUNCTION -> palette.functionBg
            key.style == KeyStyle.SPACE -> palette.spaceBg
            else -> palette.keyBg
        }
        canvas.drawRoundRect(rect, radius, radius, keyPaint)
        when (key.action) {
            KeyAction.DELETE, KeyAction.SHIFT -> {
                val scale = labelDp(25f) / 24f
                canvas.save()
                canvas.translate(rect.centerX() - 12 * scale, rect.centerY() - 12 * scale)
                canvas.scale(scale, scale)
                iconPaint.color = palette.functionText
                if (key.action == KeyAction.DELETE) canvas.drawPath(backspace, iconPaint)
                else {
                    canvas.drawPath(shift, iconPaint)
                    if (key.label == "⇪") canvas.drawLine(7f, 23f, 17f, 23f, iconPaint)
                }
                canvas.restore()
                return
            }
            KeyAction.LANG -> {
                drawLanguage(canvas, rect)
                return
            }
            else -> Unit
        }
        val alternate = pressed && held && key.hint.isNotEmpty()
        val label = if (alternate) key.hint else key.label
        val group = key.style == KeyStyle.T9 && !alternate
        val paint = if (group || enter) mediumPaint else labelPaint
        paint.color = when {
            enter && !pressed -> palette.onAccent
            key.style == KeyStyle.SPACE -> palette.hintText
            key.style == KeyStyle.FUNCTION -> palette.functionText
            else -> palette.keyText
        }
        paint.textSize = when {
            group -> labelDp(21.5f)
            isLowMark(label) -> labelDp(29f)
            key.action == KeyAction.CHAR -> labelDp(if (key.style == KeyStyle.FUNCTION) 21f else 23f)
            key.action == KeyAction.SPACE -> labelDp(15f)
            else -> labelDp(16f)
        }
        val hint = key.hint.isNotEmpty() && !alternate
        drawLabel(canvas, label, rect, paint, if (group) dp(12f) else dp(5f), if (hint) dp(2f) else 0f)
        if (hint) {
            hintPaint.color = palette.hintText
            hintPaint.textSize = labelDp(if (group) 12.5f else 10.5f)
            canvas.drawText(key.hint, rect.right - dp(4f), rect.top + dp(2f) - hintPaint.ascent(), hintPaint)
        }
    }

    private fun drawLanguage(canvas: Canvas, rect: RectF) {
        val unit = minOf(labelDp(1f), rect.width() / 41f)
        fun part(label: String, offset: Float, selected: Boolean) {
            val paint = if (selected) mediumPaint else labelPaint
            paint.color = if (selected) palette.languageColor(chinese) else palette.hintText
            paint.textSize = (if (selected) 19f else 13f) * unit
            val baseline = rect.centerY() - (paint.ascent() + paint.descent()) / 2f
            canvas.drawText(label, rect.centerX() + offset * unit, baseline, paint)
        }
        part("中", -10f, chinese)
        part("/", if (chinese) 1.5f else -1.5f, false)
        part("英", 10f, !chinese)
    }

    private fun isLowMark(label: String) = label.length == 1 && label[0] in "，。、,."

    private fun drawLabel(canvas: Canvas, label: String, rect: RectF, paint: Paint, padding: Float, offset: Float = 0f) {
        val available = (rect.width() - padding).coerceAtLeast(1f)
        val width = paint.measureText(label)
        if (width > available) paint.textSize *= available / width
        if (isLowMark(label) || label == "？" || label == "！") {
            // Full-width punctuation may have most of its advance to the right of the ink.
            paint.textAlign = Paint.Align.LEFT
            paint.getTextBounds(label, 0, label.length, ink)
            canvas.drawText(label, rect.centerX() - ink.exactCenterX(), rect.centerY() - ink.exactCenterY(), paint)
            paint.textAlign = Paint.Align.CENTER
        } else {
            canvas.drawText(label, rect.centerX(), rect.centerY() + offset - (paint.ascent() + paint.descent()) / 2f, paint)
        }
    }

    private fun drawPreview(canvas: Canvas) {
        val key = pressedKey() ?: return
        if (key.action != KeyAction.CHAR) return
        val rect = keyRects[pressedRow][pressedCol]
        val w = rect.width() * 1.15f
        val h = minOf(labelDp(52f), rect.height())
        val left = (rect.centerX() - w / 2f).coerceIn(0f, width - w)
        val top = rect.top - h - dp(6f)
        if (top < 0) return
        val bubble = RectF(left, top, left + w, top + h)
        keyPaint.color = palette.previewBg
        canvas.drawRoundRect(bubble, dp(10f), dp(10f), keyPaint)
        labelPaint.color = palette.previewText
        labelPaint.textSize = labelDp(30f)
        drawLabel(canvas, if (held) key.hint else key.label, bubble, labelPaint, dp(6f))
    }

    private val handler = Handler(Looper.getMainLooper())
    private fun pressedKey() = rows.getOrNull(pressedRow)?.getOrNull(pressedCol)
    private val hold = object : Runnable {
        override fun run() {
            val key = pressedKey() ?: return
            held = true
            if (key.action == KeyAction.DELETE) {
                listener?.onKey(key)
                if (pressedKey() === key) handler.postDelayed(this, 55L)
            } else {
                if (listening) performHapticFeedback(HapticFeedbackConstants.LONG_PRESS)
                invalidate()
            }
        }
    }

    private fun track(x: Float, y: Float) {
        if (keyRects.isEmpty()) return
        val inside = x in 0f..width.toFloat() && y in -dp(8f)..(height + dp(8f))
        val r = if (inside) (y * keyRects.size / height).toInt().coerceIn(keyRects.indices) else -1
        val c = if (r < 0) -1 else {
            val row = keyRects[r]
            if (r == 1 && rows.first().size == 10 && (x < row.first().left - dp(6f) || x > row.last().right + dp(6f))) -1
            else row.indexOfFirst { x < it.right + dp(1.8f) }.let { if (it < 0) row.lastIndex else it }
        }
        if (pressedRow == r && pressedCol == c) return
        handler.removeCallbacks(hold)
        pressedRow = r
        pressedCol = c
        held = false
        invalidate()
        val key = pressedKey() ?: return
        if (listener == null) return
        if (key.action == KeyAction.DELETE) handler.postDelayed(hold, 380L)
        else if (key.hint.isNotEmpty()) handler.postDelayed(hold, ViewConfiguration.getLongPressTimeout().toLong())
    }

    private fun release() {
        val key = pressedKey()
        val longPress = held
        cancelPress()
        if (key == null) return
        if (!longPress) listener?.onKey(key)
        else if (key.hint.isNotEmpty()) listener?.onHint(key.hint)
    }

    @SuppressLint("ClickableViewAccessibility")
    override fun onTouchEvent(event: MotionEvent): Boolean {
        when (event.actionMasked) {
            MotionEvent.ACTION_DOWN, MotionEvent.ACTION_POINTER_DOWN -> {
                // Roll-over typing: a second thumb can land before the first one lifts.
                if (pointerId != MotionEvent.INVALID_POINTER_ID) release()
                val index = event.actionIndex
                pointerId = event.getPointerId(index)
                track(event.getX(index), event.getY(index))
                if (listening && pressedKey() != null) performHapticFeedback(HapticFeedbackConstants.KEYBOARD_TAP)
            }
            MotionEvent.ACTION_MOVE -> {
                val index = event.findPointerIndex(pointerId)
                if (index >= 0) track(event.getX(index), event.getY(index))
            }
            MotionEvent.ACTION_UP, MotionEvent.ACTION_POINTER_UP -> {
                if (event.getPointerId(event.actionIndex) == pointerId) release()
            }
            MotionEvent.ACTION_CANCEL -> cancelPress()
        }
        return true
    }

    fun cancelPress() {
        handler.removeCallbacks(hold)
        pointerId = MotionEvent.INVALID_POINTER_ID
        pressedRow = -1
        pressedCol = -1
        held = false
        invalidate()
    }

    override fun onDetachedFromWindow() {
        cancelPress()
        super.onDetachedFromWindow()
    }
}
