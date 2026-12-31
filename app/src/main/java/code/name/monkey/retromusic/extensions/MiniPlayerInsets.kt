package code.name.monkey.retromusic.extensions

import androidx.core.view.ViewCompat
import androidx.core.view.WindowInsetsCompat
import androidx.fragment.app.Fragment
import code.name.monkey.retromusic.util.PreferenceUtil

/** The published FAB margin carries an extra 16dp; this is the player height alone. */
fun Fragment.miniPlayerPadding(fabMargin: Int): Int =
    (fabMargin - (16 * resources.displayMetrics.density).toInt()).coerceAtLeast(0)

/** Bottom padding for an InsetsRecyclerView, which also has to clear the navigation bar. */
fun Fragment.listBottomPadding(fabMargin: Int): Int {
    val navigationBar = if (PreferenceUtil.isFullScreenMode) {
        0
    } else {
        view?.let(ViewCompat::getRootWindowInsets)
            ?.getInsets(WindowInsetsCompat.Type.navigationBars())?.bottom ?: 0
    }
    return miniPlayerPadding(fabMargin) + navigationBar
}
