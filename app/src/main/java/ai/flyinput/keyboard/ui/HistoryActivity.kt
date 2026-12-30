package ai.flyinput.keyboard.ui

import android.content.ClipData
import android.content.ClipboardManager
import android.content.Context
import android.os.Bundle
import android.os.Handler
import android.os.Looper
import android.text.Editable
import android.text.TextWatcher
import android.view.View
import android.view.ViewGroup
import android.widget.ArrayAdapter
import android.widget.EditText
import android.widget.ListView
import android.widget.TextView
import android.widget.Toast
import androidx.appcompat.app.AlertDialog
import androidx.appcompat.app.AppCompatActivity
import ai.flyinput.keyboard.FlyInputApp
import ai.flyinput.keyboard.R
import ai.flyinput.keyboard.data.HistoryItem
import ai.flyinput.keyboard.data.HistoryStore
import java.text.SimpleDateFormat
import java.util.Date
import java.util.Locale

/** 历史输入检索: search the on-device commit history by text or by pinyin spelling. */
class HistoryActivity : AppCompatActivity() {

    private lateinit var store: HistoryStore
    private lateinit var list: ListView
    private lateinit var emptyText: TextView
    private lateinit var statsText: TextView
    private lateinit var searchInput: EditText
    private lateinit var adapter: HistoryAdapter

    private val handler = Handler(Looper.getMainLooper())
    private val formatter = SimpleDateFormat("MM-dd HH:mm", Locale.getDefault())

    private val searchTask = Runnable { reload(searchInput.text.toString()) }

    override fun onCreate(savedInstanceState: Bundle?) {
        super.onCreate(savedInstanceState)
        setContentView(R.layout.activity_history)
        store = (application as FlyInputApp).history

        list = findViewById(R.id.historyList)
        emptyText = findViewById(R.id.emptyText)
        statsText = findViewById(R.id.statsText)
        searchInput = findViewById(R.id.searchInput)

        findViewById<TextView>(R.id.backButton).setOnClickListener { finish() }
        findViewById<TextView>(R.id.clearButton).setOnClickListener { confirmClear() }

        adapter = HistoryAdapter()
        list.adapter = adapter
        list.setOnItemClickListener { _, _, position, _ -> copyItem(adapter.getItem(position)) }
        list.setOnItemLongClickListener { _, _, position, _ ->
            showItemActions(adapter.getItem(position))
            true
        }

        searchInput.addTextChangedListener(object : TextWatcher {
            override fun beforeTextChanged(s: CharSequence?, start: Int, count: Int, after: Int) = Unit
            override fun onTextChanged(s: CharSequence?, start: Int, before: Int, count: Int) = Unit
            override fun afterTextChanged(s: Editable?) {
                handler.removeCallbacks(searchTask)
                handler.postDelayed(searchTask, 120)
            }
        })

        reload("")
    }

    override fun onDestroy() {
        handler.removeCallbacks(searchTask)
        super.onDestroy()
    }

    private fun reload(query: String) {
        val items = store.search(query)
        adapter.submit(items)
        emptyText.visibility = if (items.isEmpty()) View.VISIBLE else View.GONE
        val (total, _) = store.stats()
        statsText.text = getString(R.string.history_stats, total) +
            if (query.isBlank()) "" else " · " + items.size
    }

    private fun copyItem(item: HistoryItem) {
        val clipboard = getSystemService(Context.CLIPBOARD_SERVICE) as ClipboardManager
        clipboard.setPrimaryClip(ClipData.newPlainText("flyinput", item.text))
        Toast.makeText(this, R.string.history_copied, Toast.LENGTH_SHORT).show()
    }

    private fun showItemActions(item: HistoryItem) {
        AlertDialog.Builder(this)
            .setTitle(item.text)
            .setItems(
                arrayOf(
                    getString(R.string.history_action_copy),
                    getString(R.string.history_action_delete),
                ),
            ) { _, which ->
                if (which == 0) {
                    copyItem(item)
                } else {
                    store.delete(item.text)
                    Toast.makeText(this, R.string.history_deleted, Toast.LENGTH_SHORT).show()
                    reload(searchInput.text.toString())
                }
            }
            .show()
    }

    private fun confirmClear() {
        AlertDialog.Builder(this)
            .setTitle(R.string.history_clear_all)
            .setMessage(R.string.settings_clear_confirm)
            .setNegativeButton(R.string.dialog_cancel, null)
            .setPositiveButton(R.string.dialog_ok) { _, _ ->
                store.clearAll()
                reload("")
            }
            .show()
    }

    private inner class HistoryAdapter : ArrayAdapter<HistoryItem>(this, R.layout.item_history) {

        private val items = ArrayList<HistoryItem>()

        fun submit(newItems: List<HistoryItem>) {
            items.clear()
            items.addAll(newItems)
            notifyDataSetChanged()
        }

        override fun getCount(): Int = items.size

        override fun getItem(position: Int): HistoryItem = items[position]

        override fun getView(position: Int, convertView: View?, parent: ViewGroup): View {
            val view = convertView ?: layoutInflater.inflate(R.layout.item_history, parent, false)
            val item = items[position]
            view.findViewById<TextView>(R.id.itemText).text = item.text
            view.findViewById<TextView>(R.id.itemMeta).text = getString(
                R.string.history_meta,
                item.count,
                formatter.format(Date(item.lastUsed)),
                item.pinyin,
            )
            return view
        }
    }
}
