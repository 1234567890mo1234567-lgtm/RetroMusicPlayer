package code.name.monkey.retromusic.fragments.browser

import android.content.Context
import android.webkit.WebView
import android.widget.ScrollView
import android.widget.TextView
import code.name.monkey.retromusic.R
import code.name.monkey.retromusic.extensions.showToast
import com.google.android.material.dialog.MaterialAlertDialogBuilder
import org.json.JSONTokener

/** Shows the readable text of the open page, without its images, menus or ads. */
object ReaderMode {
    private const val EXTRACT = """
        (function() {
            var root = document.querySelector('article') || document.querySelector('main')
                || document.body;
            var parts = [];
            root.querySelectorAll('h1,h2,h3,p,li,blockquote').forEach(function(node) {
                if (node.closest('nav,header,footer,aside')) return;
                var text = node.innerText.trim();
                if (text.length > 1) parts.push(text);
            });
            return parts.join('\\n\\n');
        })()
    """
    private const val MINIMUM_LENGTH = 200

    fun open(web: WebView) {
        web.evaluateJavascript(EXTRACT) { result ->
            val context = web.context
            // The result arrives as a quoted JSON string
            val text = runCatching { JSONTokener(result).nextValue() as? String }.getOrNull()
            if (text == null || text.length < MINIMUM_LENGTH) {
                context.showToast(R.string.reader_mode_empty)
            } else if (web.isAttachedToWindow) {
                show(context, web.title.orEmpty(), text)
            }
        }
    }

    private fun show(context: Context, title: String, text: String) {
        val prefs = context.getSharedPreferences("reader_mode", Context.MODE_PRIVATE)
        var size = prefs.getFloat("size", 17f)
        val padding = (20 * context.resources.displayMetrics.density).toInt()
        val body = TextView(context).apply {
            this.text = text
            textSize = size
            setTextIsSelectable(true)
            setLineSpacing(0f, 1.35f)
            setPadding(padding, padding, padding, padding)
        }
        val dialog = MaterialAlertDialogBuilder(context)
            .setTitle(title)
            .setView(ScrollView(context).apply { addView(body) })
            .setPositiveButton(android.R.string.ok, null)
            .setNeutralButton("A+", null)
            .setNegativeButton("A−", null)
            .show()
        fun resize(step: Float) {
            size = (size + step).coerceIn(12f, 30f)
            body.textSize = size
            prefs.edit().putFloat("size", size).apply()
        }
        // Set after showing so the buttons do not close the dialog
        dialog.getButton(android.content.DialogInterface.BUTTON_NEUTRAL)
            .setOnClickListener { resize(1f) }
        dialog.getButton(android.content.DialogInterface.BUTTON_NEGATIVE)
            .setOnClickListener { resize(-1f) }
    }
}
