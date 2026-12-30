/*
 * Copyright (c) 2026 Retro Plus contributors.
 * Based on Retro Music Player (GPL-3.0).
 *
 * Licensed under the GNU General Public License v3
 */
package code.name.monkey.retromusic.views

import android.content.Context
import android.graphics.Canvas
import android.graphics.Paint
import android.os.SystemClock
import android.util.AttributeSet
import android.view.View
import code.name.monkey.retromusic.R
import kotlin.math.abs
import kotlin.math.sin

/** Small decorative bars that move while music plays. They do not measure the audio. */
class WaveformView @JvmOverloads constructor(
    context: Context,
    attrs: AttributeSet? = null
) : View(context, attrs) {

    private val paint = Paint(Paint.ANTI_ALIAS_FLAG).apply {
        color = context.getColor(R.color.wave)
        strokeCap = Paint.Cap.ROUND
        strokeWidth = 3 * resources.displayMetrics.density
    }

    var playing = false
        set(value) {
            field = value
            invalidate()
        }

    override fun onDraw(canvas: Canvas) {
        val time = SystemClock.uptimeMillis() / 180.0
        val step = width / BARS.toFloat()
        for (i in 0 until BARS) {
            val level = if (playing) 0.25f + 0.75f * abs(sin(time + i * 1.3)).toFloat() else 0.2f
            val half = height * 0.4f * level
            val x = step * (i + 0.5f)
            canvas.drawLine(x, height / 2f - half, x, height / 2f + half, paint)
        }
        // About 20 frames a second is enough for this and saves battery
        if (playing && isShown) postInvalidateDelayed(50L)
    }

    private companion object {
        const val BARS = 5
    }
}
