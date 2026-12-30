package code.name.monkey.retromusic.views

import android.animation.ValueAnimator
import android.content.Context
import android.graphics.Canvas
import android.graphics.Color
import android.graphics.Paint
import android.graphics.RectF
import android.graphics.SweepGradient
import android.util.AttributeSet
import android.view.View

/** Two glowing progress rings: the outer one for time, the inner one for steps. */
class RunRingView @JvmOverloads constructor(
    context: Context,
    attrs: AttributeSet? = null
) : View(context, attrs) {

    private val density = resources.displayMetrics.density
    private val track = stroke(10f).apply { color = 0x33888888 }
    private val outer = stroke(12f)
    private val inner = stroke(6f)
    private val outerBounds = RectF()
    private val innerBounds = RectF()
    private var glow = 8f

    private val pulse = ValueAnimator.ofFloat(4f, 18f).apply {
        duration = 900L
        repeatCount = ValueAnimator.INFINITE
        repeatMode = ValueAnimator.REVERSE
        addUpdateListener {
            glow = it.animatedValue as Float
            invalidate()
        }
    }

    var timeProgress = 0f
        set(value) {
            field = value.coerceIn(0f, 1f)
            invalidate()
        }

    var stepProgress = 0f
        set(value) {
            field = value.coerceIn(0f, 1f)
            invalidate()
        }

    fun setPulsing(pulsing: Boolean) {
        if (pulsing && !pulse.isStarted) {
            pulse.start()
        } else if (!pulsing) {
            pulse.cancel()
            glow = 8f
            invalidate()
        }
    }

    private fun stroke(width: Float) = Paint(Paint.ANTI_ALIAS_FLAG).apply {
        style = Paint.Style.STROKE
        strokeCap = Paint.Cap.ROUND
        strokeWidth = width * density
    }

    override fun onSizeChanged(w: Int, h: Int, oldw: Int, oldh: Int) {
        val size = minOf(w, h).toFloat()
        val x = w / 2f
        val y = h / 2f
        val outerRadius = size / 2f - 24 * density
        val innerRadius = outerRadius - 18 * density
        outerBounds.set(x - outerRadius, y - outerRadius, x + outerRadius, y + outerRadius)
        innerBounds.set(x - innerRadius, y - innerRadius, x + innerRadius, y + innerRadius)
        outer.shader = SweepGradient(x, y, intArrayOf(ORANGE, RED, ORANGE), null)
        inner.shader = SweepGradient(x, y, intArrayOf(CYAN, MINT, CYAN), null)
    }

    override fun onDraw(canvas: Canvas) {
        canvas.drawOval(outerBounds, track)
        canvas.drawOval(innerBounds, track)
        outer.setShadowLayer(glow * density, 0f, 0f, ORANGE)
        inner.setShadowLayer(glow * density / 2, 0f, 0f, CYAN)
        // A small arc is always visible so the ring never looks empty
        canvas.drawArc(outerBounds, -90f, maxOf(4f, 360f * timeProgress), false, outer)
        canvas.drawArc(innerBounds, -90f, maxOf(4f, 360f * stepProgress), false, inner)
    }

    override fun onDetachedFromWindow() {
        pulse.cancel()
        super.onDetachedFromWindow()
    }

    private companion object {
        val ORANGE = Color.parseColor("#FF7A3D")
        val RED = Color.parseColor("#FF3D5A")
        val CYAN = Color.parseColor("#3DDCFF")
        val MINT = Color.parseColor("#5CF2A8")
    }
}
