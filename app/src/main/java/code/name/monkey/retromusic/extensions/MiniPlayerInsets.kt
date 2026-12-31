package code.name.monkey.retromusic.extensions

import androidx.fragment.app.Fragment

/** The published FAB margin carries an extra 16dp; lists need only the player height. */
fun Fragment.miniPlayerPadding(fabMargin: Int): Int =
    (fabMargin - (16 * resources.displayMetrics.density).toInt()).coerceAtLeast(0)
