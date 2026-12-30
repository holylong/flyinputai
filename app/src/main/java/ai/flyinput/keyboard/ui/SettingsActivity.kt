package ai.flyinput.keyboard.ui

import android.content.Intent
import android.os.Bundle
import android.util.TypedValue
import android.view.Gravity
import android.view.View
import android.widget.LinearLayout
import android.widget.TextView
import androidx.appcompat.app.AlertDialog
import androidx.appcompat.app.AppCompatActivity
import androidx.appcompat.widget.SwitchCompat
import androidx.core.content.ContextCompat
import ai.flyinput.keyboard.FlyInputApp
import ai.flyinput.keyboard.R
import ai.flyinput.keyboard.data.KeyboardSize
import ai.flyinput.keyboard.data.Prefs

/** Settings screen: input feedback, association/learning toggles, keyboard height, theme, data. */
class SettingsActivity : AppCompatActivity() {

    private lateinit var prefs: Prefs
    private lateinit var inputGroup: LinearLayout
    private lateinit var displayGroup: LinearLayout
    private lateinit var dataGroup: LinearLayout

    override fun onCreate(savedInstanceState: Bundle?) {
        super.onCreate(savedInstanceState)
        setContentView(R.layout.activity_settings)
        prefs = Prefs(this)

        inputGroup = findViewById(R.id.inputGroup)
        displayGroup = findViewById(R.id.displayGroup)
        dataGroup = findViewById(R.id.dataGroup)

        findViewById<TextView>(R.id.backButton).setOnClickListener { finish() }
        findViewById<TextView>(R.id.titleText).setText(R.string.settings_title)

        buildInputSection()
        buildDataSection()
    }

    override fun onResume() {
        super.onResume()
        rebuild(displayGroup) { buildDisplaySection() }
    }

    // ------------------------------------------------------------------ input

    private fun buildInputSection() {
        addSwitch(
            inputGroup,
            R.string.settings_assoc,
            R.string.settings_assoc_desc,
            { prefs.association },
            { prefs.association = it },
        )
        addSwitch(
            inputGroup,
            R.string.settings_learning,
            R.string.settings_learning_desc,
            { prefs.learning },
            { prefs.learning = it },
        )
        addSwitch(
            inputGroup,
            R.string.settings_history,
            R.string.settings_history_desc,
            { prefs.historyEnabled },
            { prefs.historyEnabled = it },
        )
        addSwitch(
            inputGroup,
            R.string.settings_sound,
            R.string.settings_sound_desc,
            { prefs.soundEnabled },
            { prefs.soundEnabled = it },
        )
        addSwitch(
            inputGroup,
            R.string.settings_vibrate,
            R.string.settings_vibrate_desc,
            { prefs.vibrateEnabled },
            { prefs.vibrateEnabled = it },
        )
        addSwitch(
            inputGroup,
            R.string.settings_preview,
            R.string.settings_preview_desc,
            { prefs.keyPreview },
            { prefs.keyPreview = it },
        )
        addSwitch(
            inputGroup,
            R.string.settings_autocaps,
            R.string.settings_autocaps_desc,
            { prefs.autoCapitalize },
            { prefs.autoCapitalize = it },
        )
    }

    // ---------------------------------------------------------------- display

    private fun buildDisplaySection() {
        addValue(displayGroup, R.string.settings_keyboard_size, { getString(prefs.keyboardSize.title) }) {
            val sizes = KeyboardSize.entries
            val labels = sizes.map { getString(it.title) }.toTypedArray()
            AlertDialog.Builder(this)
                .setTitle(R.string.settings_keyboard_size)
                .setSingleChoiceItems(labels, prefs.keyboardSize.ordinal) { dialog, index ->
                    prefs.keyboardSize = sizes[index]
                    dialog.dismiss()
                    rebuild(displayGroup) { buildDisplaySection() }
                }
                .setNegativeButton(R.string.dialog_cancel, null)
                .show()
        }
        addValue(displayGroup, R.string.settings_theme, {
            getString(R.string.settings_theme_summary,
                getString(prefs.keyboardTheme.title), getString(prefs.themeMode.title))
        }) {
            startActivity(Intent(this, ThemeActivity::class.java))
        }
        // Tap to cycle the active size's height, including both defaults.
        addValue(
            displayGroup,
            R.string.settings_key_height,
            { getString(R.string.settings_key_height_desc, prefs.keyHeightDp) },
        ) {
            prefs.keyHeightDp = KEY_HEIGHTS[(KEY_HEIGHTS.indexOf(prefs.keyHeightDp) + 1) % KEY_HEIGHTS.size]
            rebuild(displayGroup) { buildDisplaySection() }
        }

        addValue(
            displayGroup,
            R.string.settings_layout_pinyin,
            { getString(if (prefs.nineKey) R.string.settings_layout_9 else R.string.settings_layout_26) },
        ) {
            prefs.nineKey = !prefs.nineKey
            rebuild(displayGroup) { buildDisplaySection() }
        }
    }

    // ------------------------------------------------------------------- data

    private fun buildDataSection() {
        addValue(dataGroup, R.string.settings_view_history, null) {
            startActivity(Intent(this, HistoryActivity::class.java))
        }
        addValue(dataGroup, R.string.settings_clear_history, { getString(R.string.settings_clear_history_desc) }) {
            confirmClear()
        }
    }

    private fun confirmClear() {
        AlertDialog.Builder(this)
            .setTitle(R.string.settings_clear_history)
            .setMessage(R.string.settings_clear_confirm)
            .setNegativeButton(R.string.dialog_cancel, null)
            .setPositiveButton(R.string.dialog_ok) { _, _ ->
                (application as FlyInputApp).history.clearAll()
                toast(getString(R.string.settings_clear_done))
            }
            .show()
    }

    // ---------------------------------------------------------------- helpers

    private fun addSwitch(
        group: LinearLayout,
        title: Int,
        desc: Int,
        get: () -> Boolean,
        set: (Boolean) -> Unit,
    ) {
        val row = layoutInflater.inflate(R.layout.item_setting_row, group, false)
        row.findViewById<TextView>(R.id.rowTitle).setText(title)
        row.findViewById<TextView>(R.id.rowDesc).setText(desc)
        row.findViewById<TextView>(R.id.rowValue).visibility = View.GONE
        val toggle = row.findViewById<SwitchCompat>(R.id.rowSwitch)
        // Repeated rows share an ID. Restore each from Prefs, not a sibling's saved view state.
        toggle.isSaveEnabled = false
        toggle.isChecked = get()
        toggle.setOnCheckedChangeListener { _, checked -> set(checked) }
        row.setOnClickListener { toggle.isChecked = !toggle.isChecked }
        group.addView(row)
        addDivider(group)
    }

    private fun addValue(
        group: LinearLayout,
        title: Int,
        value: (() -> CharSequence)?,
        onClick: () -> Unit,
    ) {
        val row = layoutInflater.inflate(R.layout.item_setting_row, group, false)
        row.findViewById<TextView>(R.id.rowTitle).setText(title)
        val desc = row.findViewById<TextView>(R.id.rowDesc)
        if (value != null) {
            desc.text = value()
            desc.visibility = View.VISIBLE
        } else {
            desc.visibility = View.GONE
        }
        row.findViewById<SwitchCompat>(R.id.rowSwitch).visibility = View.GONE
        row.findViewById<TextView>(R.id.rowValue).apply {
            text = "›"
            visibility = View.VISIBLE
        }
        row.setOnClickListener { onClick() }
        group.addView(row)
        addDivider(group)
    }

    private fun addDivider(group: LinearLayout) {
        val divider = View(this)
        val height = TypedValue.applyDimension(
            TypedValue.COMPLEX_UNIT_DIP, 1f, resources.displayMetrics,
        ).toInt()
        val lp = LinearLayout.LayoutParams(LinearLayout.LayoutParams.MATCH_PARENT, height)
        val side = TypedValue.applyDimension(
            TypedValue.COMPLEX_UNIT_DIP, 16f, resources.displayMetrics,
        ).toInt()
        lp.marginStart = side
        lp.marginEnd = side
        divider.layoutParams = lp
        divider.setBackgroundColor(ContextCompat.getColor(this, R.color.divider))
        group.addView(divider)
        group.gravity = Gravity.NO_GRAVITY
    }

    private fun rebuild(group: LinearLayout, builder: () -> Unit) {
        group.removeAllViews()
        builder()
    }

    private fun toast(message: String) {
        android.widget.Toast.makeText(this, message, android.widget.Toast.LENGTH_SHORT).show()
    }

    companion object {
        private val KEY_HEIGHTS = intArrayOf(46, 52, 56, 58, 64, 70)
    }
}
