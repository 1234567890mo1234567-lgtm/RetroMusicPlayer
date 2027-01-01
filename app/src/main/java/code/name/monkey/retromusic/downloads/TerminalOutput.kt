package code.name.monkey.retromusic.downloads

import android.app.ActivityManager
import android.content.ClipData
import android.content.ClipboardManager
import android.content.Context
import android.content.Intent
import android.content.res.ColorStateList
import android.graphics.Color
import android.net.TrafficStats
import android.text.SpannableStringBuilder
import android.text.Spanned
import android.text.style.ForegroundColorSpan
import android.view.LayoutInflater
import android.view.ViewGroup
import android.widget.Toast
import code.name.monkey.retromusic.R
import code.name.monkey.retromusic.activities.DownloadActivity
import code.name.monkey.retromusic.databinding.ItemTerminalLogCardBinding
import code.name.monkey.retromusic.extensions.attachLiquidGlassPress
import code.name.monkey.retromusic.extensions.slideUpStaggered
import com.google.android.material.dialog.MaterialAlertDialogBuilder
import org.json.JSONArray
import java.io.File

/** Shared by the terminal tab and the terminal activity. */
object TerminalOutput {

    data class Metrics(
        val cpuLabel: String,
        val ramLabel: String,
        val netLabel: String,
    )

    private var lastRxBytes: Long = -1L
    private var lastRxTimeMs: Long = 0L

    fun colorize(text: CharSequence): CharSequence {
        val result = SpannableStringBuilder()
        text.lineSequence().forEach { line ->
            val color = when {
                line.startsWith("$ ") -> "#B89EFF"
                line.startsWith("ERROR") -> "#FF5C6C"
                line.startsWith("WARNING") -> "#FFB340"
                line.startsWith("[download]") -> "#3DDCFF"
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

    /** Lightweight device telemetry safe on SELinux-restricted Android versions. */
    fun readMetrics(context: Context): Metrics {
        val cores = Runtime.getRuntime().availableProcessors().coerceAtLeast(1)
        val cpuLabel = runCatching {
            val load = File("/proc/loadavg").readText().trim().substringBefore(' ').toFloatOrNull()
            if (load != null) {
                val pct = ((load / cores) * 100f).toInt().coerceIn(0, 100)
                "$pct%"
            } else {
                "${cores}c"
            }
        }.getOrDefault("${cores}c")

        val ramLabel = runCatching {
            val am = context.getSystemService(ActivityManager::class.java)
            val info = ActivityManager.MemoryInfo()
            am.getMemoryInfo(info)
            val total = info.totalMem.coerceAtLeast(1L)
            val usedPct = (((total - info.availMem) * 100L) / total).toInt().coerceIn(0, 100)
            "$usedPct%"
        }.getOrDefault("--")

        val now = System.currentTimeMillis()
        val rx = TrafficStats.getTotalRxBytes()
        val netLabel = if (rx != TrafficStats.UNSUPPORTED.toLong() && rx >= 0L) {
            val rateKb = if (lastRxBytes >= 0L && now > lastRxTimeMs) {
                val deltaBytes = (rx - lastRxBytes).coerceAtLeast(0L)
                val deltaSec = (now - lastRxTimeMs) / 1000.0
                (deltaBytes / 1024.0 / deltaSec)
            } else {
                0.0
            }
            lastRxBytes = rx
            lastRxTimeMs = now
            if (rateKb >= 1024.0) String.format("%.1f MB/s", rateKb / 1024.0)
            else String.format("%.0f KB/s", rateKb)
        } else {
            "--"
        }

        return Metrics(cpuLabel = cpuLabel, ramLabel = ramLabel, netLabel = netLabel)
    }

    /** Adds a sleek frosted command status card with Copy & Re-run pills. */
    fun addLogCard(
        container: ViewGroup,
        command: String,
        badgeText: String,
        badgeColorHex: String,
        index: Int,
        onRerun: (String) -> Unit,
    ) {
        val context = container.context
        val cardBinding = ItemTerminalLogCardBinding.inflate(
            LayoutInflater.from(context),
            container,
            false
        )
        val color = Color.parseColor(badgeColorHex)
        cardBinding.cardBadge.text = badgeText
        cardBinding.cardBadge.setTextColor(color)
        cardBinding.cardBadge.backgroundTintList = ColorStateList.valueOf(
            Color.argb(44, Color.red(color), Color.green(color), Color.blue(color))
        )
        cardBinding.cardCommand.text = "$ $command"
        cardBinding.cardCopy.attachLiquidGlassPress(0.94f)
        cardBinding.cardRerun.attachLiquidGlassPress(0.94f)
        cardBinding.cardCopy.setOnClickListener {
            copy(context, command)
            Toast.makeText(context, R.string.terminal_copy, Toast.LENGTH_SHORT).show()
        }
        cardBinding.cardRerun.setOnClickListener { onRerun(command) }

        while (container.childCount >= 6) {
            container.removeViewAt(0)
        }
        container.addView(cardBinding.root)
        cardBinding.root.slideUpStaggered(index.coerceAtMost(4))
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

    /** Picking an entry fills the input; Clear never wipes this persisted history. */
    fun showHistory(context: Context, onPick: (String) -> Unit) {
        val items = history(context)
        val dialog = MaterialAlertDialogBuilder(context)
            .setTitle(R.string.terminal_history)
            .setNeutralButton("★ المحفوظة") { _, _ ->
                CommandVault.show(context, items.firstOrNull().orEmpty(), onPick)
            }
        if (items.isEmpty()) {
            dialog.setMessage(R.string.terminal_no_history)
        } else {
            dialog.setItems(items.toTypedArray()) { _, index -> onPick(items[index]) }
        }
        dialog.show()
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
