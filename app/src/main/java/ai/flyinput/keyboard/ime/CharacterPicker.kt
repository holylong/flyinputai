package ai.flyinput.keyboard.ime

import android.content.Context
import android.util.TypedValue
import android.view.Gravity
import android.view.View
import android.view.ViewGroup
import android.widget.BaseAdapter
import android.widget.GridView
import android.widget.HorizontalScrollView
import android.widget.LinearLayout
import android.widget.TextView
import ai.flyinput.keyboard.R
import ai.flyinput.keyboard.data.KeyboardSize
import ai.flyinput.keyboard.engine.PinyinEngine

/** A scrollable view of exact single characters. Filtering never edits the composing buffer. */
internal class CharacterPicker(context: Context) : LinearLayout(context) {
    private fun dp(n: Int) = (n * resources.displayMetrics.density).toInt()

    fun bind(
        input: String,
        options: Map<String, PinyinEngine.KeyboardCandidates>,
        palette: KeyboardPalette,
        size: KeyboardSize,
        choose: (word: String, remaining: String) -> Unit,
        close: () -> Unit,
    ) {
        removeAllViews()
        orientation = VERTICAL
        layoutDirection = LAYOUT_DIRECTION_LTR
        background = palette.rounded(palette.keyBg, dp(12).toFloat())
        clipToOutline = true
        setPadding(dp(6), dp(4), dp(6), dp(4))
        val senior = size == KeyboardSize.SENIOR
        val cellSize = dp(if (senior) 52 else 44)
        val filters = LinearLayout(context)
        val header = LinearLayout(context).apply { gravity = Gravity.CENTER_VERTICAL }
        val strip = HorizontalScrollView(context).apply {
            isHorizontalScrollBarEnabled = false
            addView(filters)
        }
        header.addView(strip, LayoutParams(0, LayoutParams.MATCH_PARENT, 1f))
        addView(header, LayoutParams.MATCH_PARENT, cellSize)

        fun label(title: String) = TextView(context).apply {
            text = title
            gravity = Gravity.CENTER
            setTextSize(TypedValue.COMPLEX_UNIT_DIP, if (senior) 16f else 14f)
            minWidth = cellSize
            setPadding(dp(9), 0, dp(9), 0)
            setTextColor(palette.functionText)
        }
        header.addView(label(context.getString(R.string.character_close)).apply {
            setOnClickListener { close() }
        }, LayoutParams.WRAP_CONTENT, LayoutParams.MATCH_PARENT)

        // A polyphone can occur on more than one tab. Consume the selected key, not the
        // longest spelling that happens to match the glyph in the unfiltered candidate bar.
        var shown = options.values.first().characters
        var remaining = input.drop(options.keys.first().length)
        val cells = object : BaseAdapter() {
            override fun getCount() = shown.size
            override fun getItem(position: Int) = shown[position]
            override fun getItemId(position: Int) = position.toLong()
            override fun getView(position: Int, convertView: View?, parent: ViewGroup): View {
                val cell = convertView as? TextView ?: TextView(context).apply {
                    gravity = Gravity.CENTER
                    setHeight(cellSize)
                    setTextColor(palette.keyText)
                    setTextSize(TypedValue.COMPLEX_UNIT_DIP, if (senior) 25f else 21f)
                }
                cell.text = getItem(position)
                return cell
            }
        }
        val grid = GridView(context).apply {
            numColumns = GridView.AUTO_FIT
            columnWidth = cellSize
            adapter = cells
            setOnItemClickListener { _, _, position, _ -> choose(cells.getItem(position), remaining) }
        }
        addView(grid, LayoutParams(LayoutParams.MATCH_PARENT, 0, 1f))

        var selected: TextView? = null
        fun addFilter(title: String, words: List<String>, tail: String) {
            val tab = label(title)
            fun select() {
                selected?.apply {
                    isSelected = false
                    background = null
                    setTextColor(palette.functionText)
                }
                selected = tab
                tab.isSelected = true
                tab.background = palette.rounded(palette.accent, dp(8).toFloat())
                tab.setTextColor(palette.onAccent)
            }
            tab.setOnClickListener {
                select()
                shown = words
                remaining = tail
                cells.notifyDataSetChanged()
                grid.setSelection(0)
            }
            filters.addView(tab, LayoutParams(LayoutParams.WRAP_CONTENT, cellSize - dp(8)).apply {
                topMargin = dp(4)
                marginEnd = dp(3)
            })
            if (selected == null) select()
        }
        for ((key, matches) in options) {
            val tail = input.drop(key.length)
            val suffix = if (tail.isEmpty()) "" else "…"
            if (matches.byPinyin.size > 1) {
                val title = if (options.size == 1) context.getString(R.string.character_all) else key + suffix
                addFilter(title, matches.characters, tail)
                matches.byPinyin.forEach { (reading, words) -> addFilter(reading + suffix, words, tail) }
            } else {
                val reading = matches.byPinyin.keys.firstOrNull() ?: key
                addFilter(reading + suffix, matches.characters, tail)
            }
        }
    }
}
