package code.name.monkey.retromusic.extensions

import android.widget.ImageView
import androidx.core.view.isVisible
import androidx.fragment.app.Fragment
import code.name.monkey.retromusic.glide.BlurTransformation
import code.name.monkey.retromusic.glide.RetroGlideExtension
import code.name.monkey.retromusic.glide.RetroGlideExtension.simpleSongCoverOptions
import code.name.monkey.retromusic.helper.MusicPlayerRemote
import code.name.monkey.retromusic.model.Song
import com.bumptech.glide.Glide
import com.bumptech.glide.load.resource.drawable.DrawableTransitionOptions.withCrossFade

private const val GLASS_BLUR_RADIUS = 25f
private const val GLASS_FADE_MILLIS = 600

/** Shows the blurred cover of the current song, or hides the view when nothing is queued. */
fun Fragment.loadGlassBackground(view: ImageView) {
    val song = MusicPlayerRemote.currentSong
    view.isVisible = song.id != Song.emptySong.id
    if (!view.isVisible) return
    Glide.with(this)
        .load(RetroGlideExtension.getSongModel(song))
        .simpleSongCoverOptions(song)
        .transform(BlurTransformation.Builder(requireContext()).blurRadius(GLASS_BLUR_RADIUS).build())
        .transition(withCrossFade(GLASS_FADE_MILLIS))
        .into(view)
}
