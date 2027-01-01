package code.name.monkey.retromusic.helper

import android.content.Context
import android.net.Uri
import android.text.format.DateUtils
import android.widget.EditText
import code.name.monkey.retromusic.R
import com.google.android.material.dialog.MaterialAlertDialogBuilder
import org.json.JSONArray
import org.json.JSONObject

/** Moments the user marked in a video, each with an optional note. Kept on this device only. */
object VideoBookmarks {
    private data class Mark(val position: Long, val note: String)

    private fun prefs(context: Context) =
        context.getSharedPreferences("video_bookmarks", Context.MODE_PRIVATE)

    private fun load(context: Context, video: Uri): List<Mark> = runCatching {
        val array = JSONArray(prefs(context).getString(video.toString(), "[]"))
        List(array.length()) {
            val item = array.getJSONObject(it)
            Mark(item.getLong("at"), item.optString("note"))
        }
    }.getOrDefault(emptyList())

    private fun store(context: Context, video: Uri, marks: List<Mark>) {
        val array = JSONArray()
        marks.sortedBy { it.position }.forEach {
            array.put(JSONObject().put("at", it.position).put("note", it.note))
        }
        prefs(context).edit().putString(video.toString(), array.toString()).apply()
    }

    private fun time(position: Long) = DateUtils.formatElapsedTime(position / 1000)

    /** Lists the marks of [video]; a new one is taken at [position]. */
    fun show(context: Context, video: Uri, position: Long, onSeek: (Long) -> Unit) {
        val marks = load(context, video)
        val dialog = MaterialAlertDialogBuilder(context)
            .setTitle(R.string.video_bookmarks)
            .setPositiveButton(context.getString(R.string.video_bookmark_add, time(position))) { _, _ ->
                add(context, video, position)
            }
            .setNegativeButton(android.R.string.cancel, null)
        if (marks.isEmpty()) {
            dialog.setMessage(R.string.video_bookmarks_empty)
        } else {
            val labels = marks.map { "${time(it.position)}  ${it.note}".trim() }
            dialog.setItems(labels.toTypedArray()) { _, i -> open(context, video, marks[i], onSeek) }
        }
        dialog.show()
    }

    private fun add(context: Context, video: Uri, position: Long) {
        val note = EditText(context).apply { setHint(R.string.video_bookmark_note) }
        MaterialAlertDialogBuilder(context)
            .setTitle(time(position))
            .setView(note)
            .setPositiveButton(android.R.string.ok) { _, _ ->
                val mark = Mark(position, note.text.toString().trim())
                store(context, video, load(context, video) + mark)
            }
            .setNegativeButton(android.R.string.cancel, null)
            .show()
    }

    private fun open(context: Context, video: Uri, mark: Mark, onSeek: (Long) -> Unit) {
        MaterialAlertDialogBuilder(context)
            .setTitle(time(mark.position))
            .setMessage(mark.note.ifEmpty { null })
            .setPositiveButton(R.string.video_bookmark_go) { _, _ -> onSeek(mark.position) }
            .setNegativeButton(R.string.action_delete) { _, _ ->
                store(context, video, load(context, video) - mark)
            }
            .show()
    }
}
