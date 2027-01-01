/*
 * Copyright (c) 2026 Retro Plus contributors.
 * Based on Retro Music Player (GPL-3.0).
 *
 * Licensed under the GNU General Public License v3
 */
package code.name.monkey.retromusic.activities

import android.content.res.ColorStateList
import android.graphics.Color
import android.os.Bundle
import android.view.View
import androidx.appcompat.app.AppCompatActivity
import androidx.core.view.isVisible
import androidx.lifecycle.Lifecycle
import androidx.lifecycle.lifecycleScope
import androidx.lifecycle.repeatOnLifecycle
import code.name.monkey.retromusic.R
import code.name.monkey.retromusic.databinding.ActivityYtdlpTerminalBinding
import code.name.monkey.retromusic.downloads.DownloadOutputPublisher
import code.name.monkey.retromusic.downloads.Shell
import code.name.monkey.retromusic.downloads.TelegramLink
import code.name.monkey.retromusic.downloads.TerminalOutput
import code.name.monkey.retromusic.extensions.attachLiquidGlassPress
import com.yausername.ffmpeg.FFmpeg
import com.yausername.youtubedl_android.YoutubeDL
import com.yausername.youtubedl_android.YoutubeDLRequest
import java.io.File
import java.util.UUID
import kotlinx.coroutines.CancellationException
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.Job
import kotlinx.coroutines.delay
import kotlinx.coroutines.launch
import kotlinx.coroutines.withContext

class YtDlpTerminalActivity : AppCompatActivity() {

    private lateinit var binding: ActivityYtdlpTerminalBinding
    private var commandJob: Job? = null
    private var processId: String? = null
    private val output = StringBuilder()
    private var cardCount = 0

    override fun onCreate(savedInstanceState: Bundle?) {
        super.onCreate(savedInstanceState)
        binding = ActivityYtdlpTerminalBinding.inflate(layoutInflater)
        setContentView(binding.root)

        setSupportActionBar(binding.toolbar)
        supportActionBar?.setDisplayHomeAsUpEnabled(true)
        binding.toolbar.setNavigationOnClickListener { finish() }

        binding.status.setText(R.string.ytdlp_terminal_ready)
        setStatusBadge(getString(R.string.terminal_status_ready), "#3DDCFF")

        listOf(
            binding.quickButton,
            binding.historyButton,
            binding.copyButton,
            binding.clearButton,
            binding.queueButton,
            binding.runButton,
            binding.stopButton
        ).forEach { it.attachLiquidGlassPress(0.94f) }

        binding.runButton.setOnClickListener { runCommand() }
        binding.stopButton.setOnClickListener { stopCommand() }
        binding.quickButton.setOnClickListener {
            TerminalOutput.showQuick(this) { binding.commandInput.setText(it) }
        }
        binding.historyButton.setOnClickListener {
            TerminalOutput.showHistory(this) { binding.commandInput.setText(it) }
        }
        binding.copyButton.setOnClickListener { TerminalOutput.copy(this, output) }
        // Clear empties only visible output and cards; persisted command history is untouched.
        binding.clearButton.setOnClickListener {
            output.clear()
            binding.output.text = ""
            binding.logCardsContainer.removeAllViews()
            cardCount = 0
            binding.status.setText(R.string.terminal_output_cleared)
            setStatusBadge(getString(R.string.terminal_status_ready), "#3DDCFF")
        }
        binding.queueButton.setOnClickListener {
            TerminalOutput.openInDownloads(this, binding.commandInput.text ?: "")
        }

        lifecycleScope.launch {
            repeatOnLifecycle(Lifecycle.State.STARTED) {
                while (true) {
                    val metrics = withContext(Dispatchers.IO) {
                        TerminalOutput.readMetrics(this@YtDlpTerminalActivity)
                    }
                    binding.cpuMetric.text = getString(R.string.metric_cpu, metrics.cpuLabel)
                    binding.ramMetric.text = getString(R.string.metric_ram, metrics.ramLabel)
                    binding.netMetric.text = getString(R.string.metric_net, metrics.netLabel)
                    delay(2000L)
                }
            }
        }
    }

    private fun setStatusBadge(label: String, colorHex: String) {
        val color = Color.parseColor(colorHex)
        binding.statusBadge.text = label
        binding.statusBadge.setTextColor(color)
        binding.statusBadge.backgroundTintList = ColorStateList.valueOf(
            Color.argb(44, Color.red(color), Color.green(color), Color.blue(color))
        )
    }

    private fun rerun(command: String) {
        binding.commandInput.setText(command)
        runCommand()
    }

    private fun runCommand() {
        if (commandJob?.isActive == true) return

        val typed = binding.commandInput.text?.toString().orEmpty().trim()
        if (Shell.handles(typed)) {
            TerminalOutput.remember(this, typed)
            appendOutput("$ $typed")
            binding.commandInput.setText("")
            binding.stopButton.isVisible = true
            setStatusBadge(getString(R.string.terminal_status_running), "#FFB340")
            Shell.run(this, typed, { appendOutput(it) }) { result ->
                binding.stopButton.isVisible = false
                binding.status.text = result
                val ok = result.startsWith("exit 0")
                val badge = if (ok) getString(R.string.terminal_status_ok, 0) else result.take(12).uppercase()
                val hex = if (ok) "#32D787" else "#FF5C6C"
                setStatusBadge(badge, hex)
                TerminalOutput.addLogCard(binding.logCardsContainer, typed, badge, hex, cardCount++, ::rerun)
            }
            return
        }

        val args = try {
            tokenize(binding.commandInput.text?.toString().orEmpty())
        } catch (_: IllegalArgumentException) {
            binding.status.setText(R.string.ytdlp_terminal_invalid_quotes)
            setStatusBadge(getString(R.string.terminal_status_failed), "#FF5C6C")
            return
        }
        if (args.isEmpty()) {
            binding.status.setText(R.string.ytdlp_terminal_ready)
            return
        }

        val commandArgs = if (args.firstOrNull()?.substringAfterLast('/') == "yt-dlp") {
            args.drop(1)
        } else {
            args
        }
        if (commandArgs.isEmpty()) {
            binding.status.setText(R.string.ytdlp_terminal_ready)
            return
        }

                // yt-dlp cannot read private Telegram channels, which need a signed-in account.
        if (commandArgs.any { TelegramLink.parse(it)?.isPrivate == true }) {
            startActivity(
                android.content.Intent(this, code.name.monkey.retromusic.activities.TelegramLoginActivity::class.java)
                    .putExtra("link", commandArgs.first { TelegramLink.parse(it) != null })
            )
            setStatusBadge(getString(R.string.terminal_status_failed), "#FF5C6C")
            return
        }
        TerminalOutput.remember(this, typed)
        output.clear()
        binding.output.text = ""
        binding.progress.isVisible = true
        binding.runButton.isEnabled = false
        binding.stopButton.isVisible = true
        binding.status.setText(R.string.ytdlp_terminal_running)
        setStatusBadge(getString(R.string.terminal_status_running), "#FFB340")
        appendOutput("$ yt-dlp ${commandArgs.joinToString(" ")}\n")
        val commandProcessId = "retro-plus-terminal-${UUID.randomUUID()}"
        processId = commandProcessId

        commandJob = lifecycleScope.launch {
            try {
                val response = withContext(Dispatchers.IO) {
                    val outputDirectory =
                        DownloadOutputPublisher.workingDirectory(this@YtDlpTerminalActivity, commandProcessId)
                    YoutubeDL.getInstance().init(applicationContext)
                    FFmpeg.getInstance().init(applicationContext)
                    val request = YoutubeDLRequest(emptyList())
                        .addOption(
                            "-o",
                            File(outputDirectory, "%(title).180B.%(ext)s").absolutePath
                        )
                        .addCommands(commandArgs)
                    YoutubeDL.getInstance().execute(request, commandProcessId) { progress, eta, line ->
                        runOnUiThread {
                            val percent = progress.toInt().coerceIn(0, 100)
                            binding.progress.progress = percent
                            appendOutput(
                                line.ifBlank {
                                    getString(
                                        R.string.download_status_progress,
                                        percent,
                                        formatEta(eta)
                                    )
                                }
                            )
                        }
                    }
                }
                val workingDirectory = DownloadOutputPublisher.workingDirectory(
                    this@YtDlpTerminalActivity,
                    commandProcessId
                )
                val publishedCount = withContext(Dispatchers.IO) {
                    DownloadOutputPublisher.publish(this@YtDlpTerminalActivity, workingDirectory)
                }
                if (response.out.isNotBlank()) appendOutput(response.out)
                if (response.err.isNotBlank()) appendOutput(response.err)
                if (publishedCount > 0) {
                    appendOutput(getString(R.string.download_files_published, publishedCount))
                }
                val ok = response.exitCode == 0
                val badge = getString(R.string.terminal_status_ok, response.exitCode)
                val hex = if (ok) "#32D787" else "#FFB340"
                setStatusBadge(badge, hex)
                TerminalOutput.addLogCard(binding.logCardsContainer, typed, badge, hex, cardCount++, ::rerun)
                binding.status.text = getString(
                    R.string.ytdlp_terminal_completed,
                    response.exitCode
                )
            } catch (error: CancellationException) {
                binding.status.setText(R.string.ytdlp_terminal_stopped)
                val badge = getString(R.string.terminal_status_stopped)
                setStatusBadge(badge, "#FFB340")
                TerminalOutput.addLogCard(binding.logCardsContainer, typed, badge, "#FFB340", cardCount++, ::rerun)
                throw error
            } catch (error: Exception) {
                val message = error.message ?: error.javaClass.simpleName
                appendOutput(message)
                val badge = getString(R.string.terminal_status_failed)
                setStatusBadge(badge, "#FF5C6C")
                TerminalOutput.addLogCard(binding.logCardsContainer, typed, badge, "#FF5C6C", cardCount++, ::rerun)
                binding.status.text = getString(R.string.ytdlp_terminal_failed, message)
            } finally {
                processId = null
                binding.progress.isVisible = false
                binding.runButton.isEnabled = true
                binding.stopButton.isVisible = false
            }
        }
    }

    private fun stopCommand() {
        Shell.stop()
        processId?.let(YoutubeDL.getInstance()::destroyProcessById)
        commandJob?.cancel()
    }

    private fun appendOutput(text: String) {
        if (text.isBlank()) return
        output.append(text.trimEnd()).append('\n')
        if (output.length > MAX_OUTPUT_LENGTH) {
            output.delete(0, output.length - MAX_OUTPUT_LENGTH)
        }
        val atBottom = !binding.outputScroll.canScrollVertically(1)
        binding.output.text = TerminalOutput.colorize(output)
        if (atBottom) {
            binding.outputScroll.post { binding.outputScroll.fullScroll(View.FOCUS_DOWN) }
        }
    }

    private fun tokenize(command: String): List<String> {
        val arguments = mutableListOf<String>()
        val token = StringBuilder()
        var quote: Char? = null
        var escaping = false
        var tokenStarted = false

        for (character in command) {
            when {
                escaping -> {
                    token.append(character)
                    escaping = false
                    tokenStarted = true
                }
                character == '\\' && quote != '\'' -> {
                    escaping = true
                    tokenStarted = true
                }
                quote != null && character == quote -> quote = null
                quote == null && (character == '"' || character == '\'') -> {
                    quote = character
                    tokenStarted = true
                }
                quote == null && character.isWhitespace() -> {
                    if (tokenStarted) {
                        arguments += token.toString()
                        token.clear()
                        tokenStarted = false
                    }
                }
                else -> {
                    token.append(character)
                    tokenStarted = true
                }
            }
        }
        require(!escaping && quote == null) { "Unclosed command quote" }
        if (tokenStarted) arguments += token.toString()
        return arguments
    }

    private fun formatEta(seconds: Long): String {
        val safeSeconds = seconds.coerceAtLeast(0)
        return getString(R.string.download_eta, safeSeconds / 60, safeSeconds % 60)
    }

    override fun onDestroy() {
        Shell.stop()
        processId?.let(YoutubeDL.getInstance()::destroyProcessById)
        commandJob?.cancel()
        super.onDestroy()
    }

    companion object {
        private const val MAX_OUTPUT_LENGTH = 100_000
    }
}
