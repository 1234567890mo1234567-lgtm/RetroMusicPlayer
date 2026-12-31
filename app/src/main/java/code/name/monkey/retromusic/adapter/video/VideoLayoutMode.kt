package code.name.monkey.retromusic.adapter.video

import code.name.monkey.retromusic.R

/** Saved by name, so the order here can change safely. */
enum class VideoLayoutMode(val titleRes: Int) {
    SPACIOUS(R.string.layout_two_spacious),
    COMPACT(R.string.layout_two_compact),
    DENSE(R.string.layout_dense),
    LIST(R.string.layout_list);

    fun columns(screenWidthDp: Int): Int = when (this) {
        LIST -> if (screenWidthDp >= 600) 2 else 1
        DENSE -> if (screenWidthDp >= 600) 4 else 3
        else -> when {
            screenWidthDp >= 900 -> 4
            screenWidthDp >= 600 -> 3
            else -> 2
        }
    }
}
