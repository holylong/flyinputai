package ai.flyinput.desktop

import com.google.gson.Gson
import java.awt.GraphicsEnvironment
import javax.swing.JOptionPane
import javax.swing.SwingUtilities

fun main(args: Array<String>) {
    if (args.contentEquals(arrayOf("--ibus"))) {
        IBusLearning().use { serve(Dictionary(), it) }
        return
    }
    if (GraphicsEnvironment.isHeadless()) {
        System.err.println("FlyInput needs a desktop display.")
        return
    }
    val result = runCatching { Dictionary() }
    SwingUtilities.invokeLater {
        result.onSuccess { InputWindow(it).isVisible = true }
            .onFailure { JOptionPane.showMessageDialog(null, "无法加载本地词库：${it.message}", "飞语输入法", JOptionPane.ERROR_MESSAGE) }
    }
}

private data class Reply(val handled: Boolean, val commit: String, val view: InputView)

/** One private pipe for the lifetime of the IBus component. No listening socket or key logs.
 * Session zero manages learning; editor sessions share the stats but never the composition. */
private fun serve(dictionary: Dictionary, learning: IBusLearning) {
    val sessions = mutableMapOf<Int, InputSession>()
    val json = Gson()
    val input = System.`in`.bufferedReader(Charsets.UTF_8)
    val out = System.out.bufferedWriter(Charsets.UTF_8)
    out.write("READY\n")
    out.flush()
    input.forEachLine { line ->
        val (id, key) = line.split('\t', limit = 2)
        val number = id.toInt()
        if (number == 0) {
            when (key) {
                "LearningOn" -> learning.enable(true)
                "LearningOff" -> learning.enable(false)
                "ClearLearning" -> learning.clear()
            }
            out.write("${learning.enabled}\n")
        } else if (key == "Drop") {
            sessions.remove(number)
            out.write("null\n")
        } else {
            val session = sessions.getOrPut(number) { InputSession(dictionary, learning) }
            val text = if (key.startsWith("Pick:")) session.pick(key.substringAfter(':').toInt()) else session.press(key)
            out.write(json.toJson(Reply(text != null, text.orEmpty(), session.view())))
            out.newLine()
        }
        out.flush()
    }
}
