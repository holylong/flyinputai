package ai.flyinput.keyboard.ui

import android.os.Bundle
import android.widget.TextView
import androidx.appcompat.app.AlertDialog
import androidx.appcompat.app.AppCompatActivity
import ai.flyinput.keyboard.BuildConfig
import ai.flyinput.keyboard.R

/** Version, privacy and licensing notes. */
class AboutActivity : AppCompatActivity() {

    override fun onCreate(savedInstanceState: Bundle?) {
        super.onCreate(savedInstanceState)
        setContentView(R.layout.activity_about)
        findViewById<TextView>(R.id.backButton).setOnClickListener { finish() }
        findViewById<TextView>(R.id.versionText).text =
            getString(R.string.about_version, BuildConfig.VERSION_NAME, BuildConfig.VERSION_CODE)
        findViewById<TextView>(R.id.showNotices).setOnClickListener {
            val notices = assets.open("dictionary-notices.txt").bufferedReader().use { it.readText() }
            AlertDialog.Builder(this)
                .setTitle(R.string.about_license_title)
                .setMessage(notices)
                .setPositiveButton(R.string.dialog_ok, null)
                .show()
        }
    }
}
