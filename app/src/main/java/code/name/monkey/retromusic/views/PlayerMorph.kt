package code.name.monkey.retromusic.views

import android.view.View
import android.view.ViewGroup
import code.name.monkey.retromusic.R
import code.name.monkey.retromusic.extensions.motionReduced
import kotlin.math.min

/**
 * Carries the cover, title and play button of the full player from their places in the mini
 * player as the panel is dragged. Only translation and scale change, so nothing is laid out again.
 */
class PlayerMorph(private val panel: ViewGroup) {

    /** [progress] is 0 with the panel collapsed and 1 with it open. */
    fun update(progress: Float, mini: View?, player: View?) {
        if (mini == null || player == null) return
        val rest = progress <= 0f || progress >= 1f || panel.context.motionReduced
        move(progress, rest, mini, player, R.id.image, R.id.playerAlbumCoverFragment, Kind.COVER)
        move(progress, rest, mini, player, R.id.miniPlayerTitle, R.id.title, Kind.TEXT)
        move(progress, rest, mini, player, R.id.miniPlayerPlayPauseButton, R.id.playPauseButton,
            Kind.BUTTON)
    }

    private enum class Kind { COVER, TEXT, BUTTON }

    private fun move(
        progress: Float,
        rest: Boolean,
        mini: View,
        player: View,
        fromId: Int,
        toId: Int,
        kind: Kind,
    ) {
        val from = mini.findViewById<View>(fromId) ?: return
        val to = player.findViewById<View>(toId) ?: return
        if (rest || from.width == 0 || to.width == 0 || to.height == 0) {
            to.translationX = 0f
            to.translationY = 0f
            to.scaleX = 1f
            to.scaleY = 1f
            return
        }
        letOut(to)
        val start = position(from)
        val end = position(to)
        val scale = when (kind) {
            // The cover is the centred square inside its wider container
            Kind.COVER -> from.width.toFloat() / min(to.width, to.height)
            Kind.TEXT -> from.height.toFloat() / to.height
            Kind.BUTTON -> from.width.toFloat() / to.width
        }
        // A short title sits at the start of the wide mini title, not in its middle
        val fromWidth =
            if (kind == Kind.TEXT) min(from.width.toFloat(), to.width * scale) else from.width * 1f
        val left = 1f - progress
        to.translationX = (start.first + fromWidth / 2f - end.first - to.width / 2f) * left
        to.translationY =
            (start.second + from.height / 2f - end.second - to.height / 2f) * left
        val current = scale + (1f - scale) * progress
        to.scaleX = current
        to.scaleY = current
    }

    /** Where a view is laid out inside the panel, ignoring any transforms. */
    private fun position(view: View): Pair<Float, Float> {
        var x = 0f
        var y = 0f
        var current = view
        while (current !== panel) {
            val parent = current.parent as? View ?: break
            x += current.left - parent.scrollX
            y += current.top - parent.scrollY
            current = parent
        }
        return x to y
    }

    private fun letOut(view: View) {
        var parent = view.parent
        while (parent is ViewGroup && parent !== panel) {
            parent.clipChildren = false
            parent.clipToPadding = false
            parent = parent.parent
        }
    }
}
