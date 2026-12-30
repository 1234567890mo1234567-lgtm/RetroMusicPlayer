/*
 * Copyright (c) 2026 Retro Plus contributors.
 * Based on Retro Music Player (GPL-3.0).
 *
 * Licensed under the GNU General Public License v3
 */
package code.name.monkey.retromusic.views

import android.animation.ValueAnimator
import android.annotation.SuppressLint
import android.content.Context
import android.graphics.Color
import android.graphics.Rect
import android.graphics.drawable.Drawable
import android.graphics.drawable.GradientDrawable
import android.os.Build
import android.view.animation.OvershootInterpolator
import android.util.AttributeSet
import android.view.Gravity
import android.view.HapticFeedbackConstants
import android.view.MotionEvent
import android.view.View
import android.view.ViewConfiguration
import android.widget.FrameLayout
import android.widget.ImageView
import androidx.core.content.edit
import code.name.monkey.retromusic.R
import kotlin.math.abs
import kotlin.math.cos
import kotlin.math.sin

/**
 * A frosted drawer that floats over the content and never resizes it.
 * Closed, only a thin handle is left on one screen edge. The handle can be tapped,
 * swiped inwards, dragged up and down, or long pressed and moved to the other edge.
 */
class CollapsibleEdgeNav @JvmOverloads constructor(
    context: Context,
    attrs: AttributeSet? = null
) : FrameLayout(context, attrs) {

    class Entry(val id: Int, val title: CharSequence, val icon: Drawable?)

    var onSelect: (Int) -> Unit = {}
    var onOpenChanged: (Boolean) -> Unit = {}

    /** Views that are blurred while the drawer is open (Android 12 and newer). */
    var backdrop: () -> List<View> = { emptyList() }

    var isOpen = false
        private set

    var onRightEdge = false
        private set

    private val density = resources.displayMetrics.density
    private val prefs = context.getSharedPreferences("edge_nav", Context.MODE_PRIVATE)
    private var position = 0.5f

    private val scrim = View(context)
    private val arc = FrameLayout(context)
    private val handle = FrameLayout(context)

    private val rest = Runnable { handle.animate().alpha(IDLE_ALPHA).setDuration(400L).start() }

    init {
        onRightEdge = prefs.getBoolean(KEY_RIGHT, false)
        position = prefs.getFloat(KEY_POSITION, 0.5f)

        scrim.visibility = GONE
        scrim.setOnClickListener { close() }
        scrim.contentDescription = context.getString(R.string.nav_close)
        addView(scrim, LayoutParams(LayoutParams.MATCH_PARENT, LayoutParams.MATCH_PARENT))
        arc.clipChildren = false
        addView(arc, LayoutParams(LayoutParams.MATCH_PARENT, LayoutParams.MATCH_PARENT))

        val bar = View(context)
        bar.background = GradientDrawable().apply {
            cornerRadius = dp(3).toFloat()
            setColor(Color.parseColor("#B33DDCFF"))
        }
        handle.addView(bar, LayoutParams(dp(HANDLE_BAR_WIDTH), dp(56), Gravity.CENTER_VERTICAL))
        handle.contentDescription = context.getString(R.string.side_menu)
        handle.isClickable = true
        handle.isFocusable = true
        handle.alpha = IDLE_ALPHA
        handle.setOnClickListener { open() }
        setHandleTouch()
        addView(handle, LayoutParams(dp(HANDLE_TOUCH_WIDTH), dp(HANDLE_HEIGHT)))

        applySide()
    }

    private fun dp(value: Int) = (value * density).toInt()

    private fun applySide() {
        val gravity = if (onRightEdge) Gravity.RIGHT else Gravity.LEFT
        val bar = handle.getChildAt(0)
        (bar.layoutParams as LayoutParams).gravity = Gravity.CENTER_VERTICAL or gravity
        bar.requestLayout()
        placeHandle()
    }

    private fun placeHandle() {
        if (width == 0) return
        handle.x = if (onRightEdge) (width - dp(HANDLE_TOUCH_WIDTH)).toFloat() else 0f
        handle.y = position * (height - dp(HANDLE_HEIGHT))
        excludeFromBackGesture()
    }

    /** Stops the system back gesture from stealing swipes that start on the handle. */
    private fun excludeFromBackGesture() {
        if (Build.VERSION.SDK_INT < Build.VERSION_CODES.Q) return
        val left = if (onRightEdge) width - dp(40) else 0
        val top = handle.y.toInt() - dp(20)
        systemGestureExclusionRects =
            listOf(Rect(left, top, left + dp(40), top + dp(HANDLE_HEIGHT + 40)))
    }

    override fun onLayout(changed: Boolean, left: Int, top: Int, right: Int, bottom: Int) {
        super.onLayout(changed, left, top, right, bottom)
        placeHandle()
    }

    @SuppressLint("ClickableViewAccessibility")
    private fun setHandleTouch() {
        var downX = 0f
        var downY = 0f
        var startY = 0f
        var dragging = false
        var moving = false
        val slop = ViewConfiguration.get(context).scaledTouchSlop
        val startMove = Runnable {
            moving = true
            handle.performHapticFeedback(HapticFeedbackConstants.LONG_PRESS)
            handle.animate().scaleY(1.3f).setDuration(150L).start()
        }
        handle.setOnTouchListener { view, event ->
            val dx = event.rawX - downX
            val dy = event.rawY - downY
            when (event.actionMasked) {
                MotionEvent.ACTION_DOWN -> {
                    downX = event.rawX
                    downY = event.rawY
                    startY = view.y
                    dragging = false
                    moving = false
                    wake()
                    view.postDelayed(startMove, ViewConfiguration.getLongPressTimeout().toLong())
                }

                MotionEvent.ACTION_MOVE -> {
                    if (!dragging && (abs(dx) > slop || abs(dy) > slop)) {
                        dragging = true
                        if (!moving) view.removeCallbacks(startMove)
                    }
                    val inwards = if (onRightEdge) -dx else dx
                    if (moving) {
                        view.x = (event.rawX - view.width / 2f)
                            .coerceIn(0f, (width - view.width).toFloat())
                        view.y = (startY + dy).coerceIn(0f, (height - view.height).toFloat())
                    } else if (dragging && abs(dy) > abs(dx)) {
                        view.y = (startY + dy).coerceIn(0f, (height - view.height).toFloat())
                    } else if (inwards > dp(SWIPE_OPEN_DISTANCE) && !isOpen) {
                        open()
                    }
                }

                MotionEvent.ACTION_UP, MotionEvent.ACTION_CANCEL -> {
                    view.removeCallbacks(startMove)
                    view.animate().scaleY(1f).setDuration(150L).start()
                    if (moving) {
                        onRightEdge = view.x + view.width / 2f > width / 2f
                    }
                    if (moving || (dragging && abs(dy) > abs(dx))) {
                        position = view.y / (height - view.height).coerceAtLeast(1)
                        prefs.edit {
                            putBoolean(KEY_RIGHT, onRightEdge)
                            putFloat(KEY_POSITION, position)
                        }
                        applySide()
                    } else if (!dragging && event.actionMasked == MotionEvent.ACTION_UP) {
                        view.performClick()
                    }
                    rest()
                }
            }
            true
        }
    }

    private var entries: List<Entry> = emptyList()
    private var selected: Int? = null
    private val animators = mutableListOf<ValueAnimator>()

    fun setEntries(entries: List<Entry>, selected: Int?) {
        this.entries = entries
        this.selected = selected
    }

    /** Round buttons on a half circle around the handle. */
    fun open() {
        if (isOpen || entries.isEmpty()) return
        isOpen = true
        removeCallbacks(rest)
        stopAnimations()
        arc.removeAllViews()
        val cell = dp(CELL)
        // Grow the circle when there are many buttons, so that they never overlap
        val gap = Math.PI / (entries.size - 1).coerceAtLeast(1)
        val wanted = ((cell + dp(6)) / (2 * sin(gap / 2))).toFloat()
        val radius = wanted.coerceAtLeast(dp(112).toFloat())
            .coerceAtMost(minOf(width - cell, height / 2 - cell).toFloat())
        val originY = handle.y + handle.height / 2f
        val lowest = radius + cell / 2f
        val centerY = originY.coerceIn(lowest, (height - lowest).coerceAtLeast(lowest))
        entries.forEachIndexed { index, entry ->
            val step = if (entries.size == 1) 0.5 else index / (entries.size - 1.0)
            val target = -90 + 180 * step
            val item = button(entry)
            arc.addView(item, LayoutParams(cell, cell))
            // Each button unrolls along the circle from the top to its place
            fun place(t: Float) {
                val angle = Math.toRadians(-90 + (target + 90) * t)
                val reach = (cos(angle) * radius * t).toFloat()
                item.x = if (onRightEdge) width - cell - reach else reach
                item.y = originY + (centerY - originY) * t +
                    (sin(angle) * radius * t).toFloat() - cell / 2f
                val size = 0.3f + 0.7f * t
                item.scaleX = size
                item.scaleY = size
                item.alpha = t.coerceIn(0f, 1f)
                item.rotation = (if (onRightEdge) 120f else -120f) * (1f - t)
            }
            place(0f)
            animators += ValueAnimator.ofFloat(0f, 1f).apply {
                startDelay = index * 30L
                duration = 420L
                interpolator = OvershootInterpolator(0.9f)
                addUpdateListener { place(it.animatedValue as Float) }
                start()
            }
        }
        arc.visibility = VISIBLE
        scrim.visibility = VISIBLE
        handle.visibility = INVISIBLE
        onOpenChanged(true)
    }

    private fun stopAnimations() {
        animators.forEach { it.cancel() }
        animators.clear()
    }

    private fun button(entry: Entry): View {
        val active = entry.id == selected
        val color = Color.parseColor(if (active) "#FF3DDCFF" else "#FFE8EEF8")
        return ImageView(context).apply {
            // Icons only; the name is still read out by screen readers
            contentDescription = entry.title
            scaleType = ImageView.ScaleType.FIT_CENTER
            setPadding(dp(11), dp(11), dp(11), dp(11))
            background = GradientDrawable().apply {
                shape = GradientDrawable.OVAL
                setColor(Color.parseColor(if (active) "#F0123A52" else "#E6141B2D"))
                setStroke(dp(1), Color.parseColor("#55FFFFFF"))
            }
            entry.icon?.constantState?.newDrawable()?.mutate()?.let { icon ->
                icon.setTint(color)
                setImageDrawable(icon)
            }
            isClickable = true
            isFocusable = true
            setOnClickListener {
                close()
                onSelect(entry.id)
            }
        }
    }

    fun close() {
        if (!isOpen) return
        isOpen = false
        stopAnimations()
        scrim.visibility = GONE
        val originY = handle.y + handle.height / 2f
        for (index in 0 until arc.childCount) {
            val item = arc.getChildAt(index)
            item.animate().setStartDelay(0L).setDuration(160L)
                .x(if (onRightEdge) (width - item.width).toFloat() else 0f)
                .y(originY - item.height / 2f).alpha(0f).scaleX(0.3f).scaleY(0.3f).rotation(0f)
                .withEndAction { if (!isOpen) arc.visibility = GONE }
                .start()
        }
        handle.visibility = VISIBLE
        rest()
        onOpenChanged(false)
    }

    /** Shows the handle clearly, then lets it fade again. */
    fun wake() {
        removeCallbacks(rest)
        handle.animate().alpha(1f).setDuration(120L).start()
        rest()
    }

    /** Takes the handle out of the way while the content is scrolling. */
    fun hideForScroll() {
        removeCallbacks(rest)
        handle.animate().alpha(0f).setDuration(150L).start()
        postDelayed(rest, 1200L)
    }

    private fun rest() {
        removeCallbacks(rest)
        postDelayed(rest, IDLE_DELAY)
    }

    /** Follows the player sheet: the handle is not needed over the full player. */
    fun setHandleFade(expanded: Float) {
        handle.visibility = if (expanded > 0.5f || isOpen) INVISIBLE else VISIBLE
    }

    companion object {
        // Animation speed: a higher stiffness is faster, a lower damping bounces more
        const val STIFFNESS = 300f
        const val DAMPING = 30f
        const val SCRIM_DURATION = 220L

        // Swipe sensitivity, in dp
        const val SWIPE_OPEN_DISTANCE = 24
        const val EDGE_SWIPE_ZONE = 32

        const val BLUR_RADIUS = 6
        private const val PANEL_WIDTH = 248
        private const val HANDLE_BAR_WIDTH = 5
        private const val HANDLE_TOUCH_WIDTH = 24
        private const val HANDLE_HEIGHT = 96
        private const val IDLE_ALPHA = 0.6f
        private const val CELL = 48
        private const val IDLE_DELAY = 2500L
        private const val KEY_RIGHT = "right_edge"
        private const val KEY_POSITION = "position"
    }
}
