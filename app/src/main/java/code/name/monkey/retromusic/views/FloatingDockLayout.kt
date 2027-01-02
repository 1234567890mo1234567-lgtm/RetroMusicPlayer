package code.name.monkey.retromusic.views

import android.annotation.SuppressLint
import android.content.Context
import android.util.AttributeSet
import android.view.MotionEvent
import android.view.View
import android.view.ViewConfiguration
import android.view.ViewGroup
import android.view.animation.DecelerateInterpolator
import android.widget.LinearLayout
import kotlin.math.abs

/**
 * A pill of buttons that can be dragged anywhere inside its parent, rests against the nearer side
 * and slides mostly off screen when left alone. Only translation and alpha are animated.
 */
class FloatingDockLayout @JvmOverloads constructor(
    context: Context,
    attrs: AttributeSet? = null
) : LinearLayout(context, attrs) {

    private val prefs = context.getSharedPreferences("floating_dock", Context.MODE_PRIVATE)
    private var onRight = prefs.getBoolean(KEY_RIGHT, true)
    private var heightFraction = prefs.getFloat(KEY_HEIGHT, 0.75f)
    private val slop = ViewConfiguration.get(context).scaledTouchSlop
    private var downX = 0f
    private var downY = 0f
    private var startX = 0f
    private var startY = 0f
    private var dragging = false
    private var peeking = false
    private var waking = false

    /** The strip at the top of the pill that starts a drag. */
    var handle: View? = null

    val isOnRight: Boolean get() = onRight

    private val peek = Runnable {
        if (dragging) return@Runnable
        peeking = true
        val hidden = width * PEEK_HIDDEN
        animate().x(restingX() + if (onRight) hidden else -hidden).alpha(0.6f)
            .setDuration(250L).start()
    }

    private val parentListener = OnLayoutChangeListener { _, _, _, _, _, _, _, _, _ -> place() }

    override fun onAttachedToWindow() {
        super.onAttachedToWindow()
        (parent as? View)?.addOnLayoutChangeListener(parentListener)
    }

    override fun onDetachedFromWindow() {
        (parent as? View)?.removeOnLayoutChangeListener(parentListener)
        removeCallbacks(peek)
        super.onDetachedFromWindow()
    }

    override fun onLayout(changed: Boolean, l: Int, t: Int, r: Int, b: Int) {
        super.onLayout(changed, l, t, r, b)
        if (!dragging) place()
    }

    private fun roomX() = ((parent as ViewGroup).width - width).coerceAtLeast(0)

    private fun roomY() = ((parent as ViewGroup).height - height).coerceAtLeast(0)

    private fun margin() = 8 * resources.displayMetrics.density

    private fun restingX() = if (onRight) roomX() - margin() else margin()

    private fun place() {
        if (parent == null || width == 0) return
        animate().cancel()
        peeking = false
        alpha = 1f
        x = restingX()
        y = heightFraction * roomY()
        schedulePeek()
    }

    private fun schedulePeek() {
        removeCallbacks(peek)
        postDelayed(peek, PEEK_DELAY)
    }

    private fun wake() {
        removeCallbacks(peek)
        peeking = false
        animate().x(restingX()).alpha(1f).setDuration(180L).start()
    }

    override fun dispatchTouchEvent(event: MotionEvent): Boolean {
        when (event.actionMasked) {
            MotionEvent.ACTION_DOWN -> {
                // The first touch on a hidden pill only brings it back
                waking = peeking
                wake()
                if (waking) {
                    schedulePeek()
                    return true
                }
            }
            MotionEvent.ACTION_UP, MotionEvent.ACTION_CANCEL -> schedulePeek()
        }
        return if (waking) true else super.dispatchTouchEvent(event)
    }

    override fun onInterceptTouchEvent(event: MotionEvent): Boolean {
        val grip = handle ?: return false
        return event.actionMasked == MotionEvent.ACTION_DOWN && event.y <= grip.bottom + paddingTop
    }

    @SuppressLint("ClickableViewAccessibility")
    override fun onTouchEvent(event: MotionEvent): Boolean {
        when (event.actionMasked) {
            MotionEvent.ACTION_DOWN -> {
                downX = event.rawX
                downY = event.rawY
                startX = restingX()
                startY = y
                dragging = false
            }
            MotionEvent.ACTION_MOVE -> {
                val dx = event.rawX - downX
                val dy = event.rawY - downY
                if (dragging || abs(dx) > slop || abs(dy) > slop) {
                    dragging = true
                    removeCallbacks(peek)
                    animate().cancel()
                    x = (startX + dx).coerceIn(0f, roomX().toFloat())
                    y = (startY + dy).coerceIn(0f, roomY().toFloat())
                }
            }
            MotionEvent.ACTION_UP -> if (dragging) {
                dragging = false
                onRight = x + width / 2f > (parent as ViewGroup).width / 2f
                heightFraction = if (roomY() == 0) 0f else y / roomY()
                prefs.edit().putBoolean(KEY_RIGHT, onRight)
                    .putFloat(KEY_HEIGHT, heightFraction).apply()
                animate().x(restingX()).setInterpolator(DecelerateInterpolator())
                    .setDuration(220L).start()
                schedulePeek()
            } else {
                handle?.performClick()
            }
            MotionEvent.ACTION_CANCEL -> {
                dragging = false
                place()
            }
        }
        return true
    }

    companion object {
        private const val PEEK_DELAY = 3000L
        private const val PEEK_HIDDEN = 0.6f
        private const val KEY_RIGHT = "right"
        private const val KEY_HEIGHT = "height"
    }
}
