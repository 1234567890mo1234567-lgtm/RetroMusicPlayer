package code.name.monkey.retromusic.downloads

import android.content.Context
import android.os.Handler
import android.os.Looper
import kotlin.concurrent.thread

/** Android's own sh, limited to what this app may access. The folder is remembered. */
object Shell {
    private const val MARK = "__RP__"
    private var folder: String? = null
    private var process: Process? = null

    fun handles(command: String): Boolean {
        val first = command.trim().substringBefore(' ')
        return command.isNotBlank() && first != "yt-dlp" && !first.startsWith("-") && !first.startsWith("http")
    }

    fun run(context: Context, command: String, onLine: (String) -> Unit, onDone: (String) -> Unit) {
        stop()
        val main = Handler(Looper.getMainLooper())
        val start = folder ?: context.filesDir.absolutePath
        val script = "cd '" + start.replace("'", "'\\''") + "' 2>/dev/null\n" + command +
            "\n__c=$?\necho \"" + MARK + "$" + "__c:$" + "PWD\""
        val started = runCatching {
            ProcessBuilder("/system/bin/sh", "-c", script).redirectErrorStream(true).start()
        }.getOrElse {
            onDone("ERROR " + it.message)
            return
        }
        process = started
        started.outputStream.close()
        thread {
            var result = "stopped"
            runCatching {
                started.inputStream.bufferedReader().forEachLine { line ->
                    if (line.startsWith(MARK)) {
                        folder = line.substringAfter(':')
                        result = "exit " + line.removePrefix(MARK).substringBefore(':') + "  " + folder
                    } else {
                        main.post { onLine(line) }
                    }
                }
            }
            // A newer command owns the screen now, so an older one stays quiet
            main.post { if (process === started || process == null) onDone(result) }
        }
    }

    fun stop() {
        process?.destroy()
        process = null
    }
}
