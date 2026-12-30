package code.name.monkey.retromusic.downloads

import android.content.ClipData
import android.content.ClipboardManager
import android.content.Context
import android.content.Intent
import android.graphics.Color
import android.text.SpannableStringBuilder
import android.text.Spanned
import android.text.style.ForegroundColorSpan
import code.name.monkey.retromusic.R
import code.name.monkey.retromusic.activities.DownloadActivity
import com.google.android.material.dialog.MaterialAlertDialogBuilder
import org.json.JSONArray

/** Shared by the terminal tab and the terminal activity. */
object TerminalOutput {
    fun colorize(text: CharSequence): CharSequence {
        val result = SpannableStringBuilder()
        text.lineSequence().forEach { line ->
            val color = when {
                line.startsWith("$ ") -> "#C4A7FF"
                line.startsWith("ERROR") -> "#FF7B7B"
                line.startsWith("WARNING") -> "#FFCB6B"
                line.startsWith("[download]") -> "#5EE6FF"
                else -> null
            }
            val start = result.length
            result.append(line).append('\n')
            if (color != null) {
                result.setSpan(
                    ForegroundColorSpan(Color.parseColor(color)),
                    start, result.length, Spanned.SPAN_EXCLUSIVE_EXCLUSIVE
                )
            }
        }
        return result
    }

    private const val PREFERENCES = "retro_plus_terminal"
    private const val KEY = "history"
    private val SECRET = Regex(
        "(^|\\s)(-u|-p|--username|--password|--video-password|--add-headers?|--cookies)(\\s|=|$)"
    )

    private fun history(context: Context): List<String> {
        val json = context.getSharedPreferences(PREFERENCES, Context.MODE_PRIVATE)
            .getString(KEY, "[]").orEmpty()
        return runCatching { JSONArray(json).let { a -> List(a.length()) { a.getString(it) } } }
            .getOrDefault(emptyList())
    }

    /** Commands that may carry credentials are never saved. */
    fun remember(context: Context, command: String) {
        if (command.isBlank() || SECRET.containsMatchIn(command)) return
        val items = (listOf(command) + history(context)).distinct().take(50)
        context.getSharedPreferences(PREFERENCES, Context.MODE_PRIVATE).edit()
            .putString(KEY, JSONArray(items).toString()).apply()
    }

    private val QUICK = listOf(
        "Files · list" to "ls -la",
        "Files · downloads folder" to "ls -la /sdcard/Download",
        "Network · ping" to "ping -c 4 google.com",
        "System · storage" to "df -h",
        "System · memory" to "free -h",
        "System · processes" to "ps -A",
        "System · Android version" to "getprop ro.build.version.release",
        "Logs · app log" to "logcat -d -t 100",
        "Downloads · yt-dlp version" to "yt-dlp --version"
    )

    /** Fills the input only; nothing runs until Run is pressed. */
    fun showQuick(context: Context, onPick: (String) -> Unit) {
        MaterialAlertDialogBuilder(context)
            .setTitle(R.string.terminal_commands)
            .setItems(QUICK.map { "${it.first}\n${it.second}" }.toTypedArray()) { _, index ->
                onPick(QUICK[index].second)
            }
            .show()
    }

    /** Picking an entry only fills the input; the user still presses Run. */
    fun showHistory(context: Context, onPick: (String) -> Unit) {
        val items = history(context)
        if (items.isEmpty()) {
            android.widget.Toast.makeText(context, R.string.terminal_no_history, android.widget.Toast.LENGTH_SHORT).show()
            return
        }
        MaterialAlertDialogBuilder(context)
            .setTitle(R.string.terminal_history)
            .setItems(items.toTypedArray()) { _, index -> onPick(items[index]) }
            .show()
    }

    fun copy(context: Context, text: CharSequence) {
        context.getSystemService(ClipboardManager::class.java)
            .setPrimaryClip(ClipData.newPlainText("terminal", text))
    }

    /** Opens the download screen with the first link of the command; nothing starts by itself. */
    fun openInDownloads(context: Context, command: CharSequence) {
        context.startActivity(
            Intent(context, DownloadActivity::class.java)
                .putExtra(DownloadActivity.EXTRA_SHARED_URL, command.toString())
        )
    }
}
