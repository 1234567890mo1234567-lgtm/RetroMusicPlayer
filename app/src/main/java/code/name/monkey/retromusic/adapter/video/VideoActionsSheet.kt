package code.name.monkey.retromusic.adapter.video

import android.content.Context
import android.graphics.Color
import android.os.Build
import android.text.format.Formatter
import android.view.LayoutInflater
import android.view.View
import android.view.WindowManager
import android.view.animation.OvershootInterpolator
import android.widget.ImageView
import android.widget.TextView
import androidx.core.content.ContextCompat
import code.name.monkey.retromusic.R
import code.name.monkey.retromusic.model.Video
import com.google.android.material.bottomsheet.BottomSheetBehavior
import com.google.android.material.bottomsheet.BottomSheetDialog

/** Frosted bottom sheet of actions for one video. It can be flicked down to close. */
class VideoActionsSheet(private val context: Context, private val video: Video) {

    class Action(
        val rowId: Int,
        val icon: Int,
        val title: Int,
        val destructive: Boolean = false,
        val run: () -> Unit,
    )

    fun show(actions: List<Action>) {
        val dialog = BottomSheetDialog(context)
        val content = LayoutInflater.from(context).inflate(R.layout.dialog_video_context_menu, null)
        content.findViewById<TextView>(R.id.contextMenuStats).text = header()
        content.findViewById<TextView>(R.id.contextMenuTitle).text = video.title
        actions.forEach { action ->
            val row = content.findViewById<View>(action.rowId)
            val tint = ContextCompat.getColor(
                context,
                if (action.destructive) R.color.video_destructive else R.color.video_icon_tint
            )
            row.findViewById<ImageView>(R.id.actionIcon).apply {
                setImageResource(action.icon)
                setColorFilter(tint)
            }
            row.findViewById<TextView>(R.id.actionTitle).apply {
                setText(action.title)
                if (action.destructive) setTextColor(tint)
            }
            row.setOnClickListener {
                dialog.dismiss()
                action.run()
            }
        }
        dialog.setContentView(content)
        dialog.behavior.skipCollapsed = true
        dialog.behavior.state = BottomSheetBehavior.STATE_EXPANDED
        // The backdrop gets lighter as the sheet is pulled down
        dialog.behavior.addBottomSheetCallback(object : BottomSheetBehavior.BottomSheetCallback() {
            override fun onStateChanged(bottomSheet: View, newState: Int) = Unit

            override fun onSlide(bottomSheet: View, slideOffset: Float) {
                dialog.window?.setDimAmount(DIM * (1f + slideOffset.coerceIn(-1f, 0f)))
            }
        })
        dialog.setOnShowListener {
            (content.parent as View).setBackgroundColor(Color.TRANSPARENT)
            dialog.window?.let { window ->
                window.setDimAmount(DIM)
                if (Build.VERSION.SDK_INT >= Build.VERSION_CODES.S) {
                    window.addFlags(WindowManager.LayoutParams.FLAG_BLUR_BEHIND)
                    window.attributes = window.attributes.apply {
                        blurBehindRadius = (24 * context.resources.displayMetrics.density).toInt()
                    }
                }
            }
            content.translationY = 48 * context.resources.displayMetrics.density
            content.animate().translationY(0f).setInterpolator(OvershootInterpolator(1.6f))
                .setDuration(360L).start()
        }
        dialog.show()
    }

    /** Counts and creator when the file name carries them, otherwise facts about the file. */
    private fun header(): String {
        val stats = STAT.findAll(video.title).map { it.value.trim() }.toList()
        if (stats.isNotEmpty()) {
            val parts = video.title.split('|', '｜').map { it.trim() }
            val creator = parts.lastOrNull().takeIf { parts.size > 2 }
            return (stats + listOfNotNull(creator)).joinToString(" • ")
        }
        return listOfNotNull(
            VideoAdapter.formatDuration(video.duration).takeIf { video.duration > 0L },
            "${video.height}p".takeIf { video.height > 0 },
            Formatter.formatShortFileSize(context, video.size).takeIf { video.size > 0L },
            video.bucketName.takeIf { it.isNotBlank() }
        ).joinToString(" • ")
    }

    private companion object {
        const val DIM = 0.6f
        val STAT = Regex("[\\d.,]+[KMB]?\\s+(views|reactions|shares)")
    }
}
