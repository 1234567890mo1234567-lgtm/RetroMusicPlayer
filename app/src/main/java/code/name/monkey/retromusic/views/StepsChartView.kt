package code.name.monkey.retromusic.views

import android.content.Context
import android.graphics.Canvas
import android.graphics.Color
import android.graphics.Paint
import android.util.AttributeSet
import android.view.View

/** One bar per day for steps, with a dot under days that have a saved run. Oldest first. */
class StepsChartView @JvmOverloads constructor(
    context: Context,
    attrs: AttributeSet? = null,
) : View(context, attrs) {

    data class Day(val label: String, val steps: Int, val runs: Int)

    private var days = emptyList<Day>()
    private var goal = 1
    private val density = resources.displayMetrics.density
    private val bar = Paint(Paint.ANTI_ALIAS_FLAG)
    private val text = Paint(Paint.ANTI_ALIAS_FLAG).apply {
        color = Color.parseColor("#B3FFFFFF")
        textAlign = Paint.Align.CENTER
        textSize = 10 * resources.displayMetrics.scaledDensity
    }

    fun show(newDays: List<Day>, newGoal: Int) {
        days = newDays
        goal = newGoal.coerceAtLeast(1)
        contentDescription = newDays.takeLast(7).joinToString { "${it.label} ${it.steps}" }
        invalidate()
    }

    override fun onDraw(canvas: Canvas) {
        if (days.isEmpty()) return
        val slot = width / days.size.toFloat()
        val top = 16 * density
        val bottom = height - 26 * density
        val max = maxOf(goal, days.maxOf { it.steps }).toFloat()
        val roomForText = days.size <= 7
        days.forEachIndexed { index, day ->
            // Newest sits on the reading-end side in both directions
            val position = if (layoutDirection == LAYOUT_DIRECTION_RTL) days.size - 1 - index else index
            val center = slot * position + slot / 2
            val half = slot * 0.3f
            val barTop = bottom - (bottom - top) * day.steps / max
            bar.color = Color.parseColor(if (day.steps >= goal) "#32D787" else "#3DDCFF")
            canvas.drawRoundRect(
                center - half, minOf(barTop, bottom - 2 * density), center + half, bottom,
                4 * density, 4 * density, bar
            )
            if (day.runs > 0) {
                bar.color = Color.parseColor("#FF6B4A")
                canvas.drawCircle(center, bottom + 6 * density, 2.5f * density, bar)
            }
            if (roomForText) {
                val value = if (day.steps >= 1000) "%.1fK".format(day.steps / 1000f) else "${day.steps}"
                canvas.drawText(value, center, barTop - 4 * density, text)
            }
            if (roomForText || index % 5 == 4) {
                canvas.drawText(day.label, center, height - 4 * density, text)
            }
        }
    }
}
