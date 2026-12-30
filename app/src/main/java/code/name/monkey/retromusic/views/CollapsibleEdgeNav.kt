/*
 * Copyright (c) 2026 Retro Plus contributors.
 * Based on Retro Music Player (GPL-3.0).
 *
 * Licensed under the GNU General Public License v3
 */
package code.name.monkey.retromusic.views

import android.annotation.SuppressLint
import android.content.Context
import android.graphics.Color
import android.graphics.Rect
import android.graphics.RenderEffect
import android.graphics.Shader
import android.graphics.drawable.Drawable
import android.graphics.drawable.GradientDrawable
import android.os.Build
import android.util.AttributeSet
import android.view.Gravity
import android.view.HapticFeedbackConstants
import android.view.MotionEvent
import android.view.View
import android.view.ViewConfiguration
import android.widget.FrameLayout
import android.widget.LinearLayout
import android.widget.ScrollView
import android.widget.TextView
import androidx.core.content.edit
import androidx.core.view.ViewCompat
import androidx.core.view.WindowInsetsCompat
import androidx.dynamicanimation.animation.DynamicAnimation
import androidx.dynamicanimation.animation.SpringAnimation
import androidx.dynamicanimation.animation.SpringForce
import code.name.monkey.retromusic.R
import kotlin.math.abs
import kotlin.math.sqrt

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
    private val list = LinearLayout(context)
    private val panel = ScrollView(context)
    private val handle = FrameLayout(context)
    private val spring: SpringAnimation

    private val rest = Runnable { handle.animate().alpha(IDLE_ALPHA).setDuration(400L).start() }

    init {
        onRightEdge = prefs.getBoolean(KEY_RIGHT, false)
        position = prefs.getFloat(KEY_POSITION, 0.5f)

        scrim.setBackgroundColor(Color.parseColor("#80050810"))
        scrim.visibility = GONE
        scrim.setOnClickListener { close() }
        scrim.contentDescription = context.getString(R.string.nav_close)
        addView(scrim, LayoutParams(LayoutParams.MATCH_PARENT, LayoutParams.MATCH_PARENT))

        list.orientation = LinearLayout.VERTICAL
        list.setPadding(dp(12), dp(12), dp(12), dp(12))
        panel.addView(list)
        panel.visibility = GONE
        panel.isClickable = true
        panel.clipToPadding = false
        addView(panel, LayoutParams(dp(PANEL_WIDTH), LayoutParams.MATCH_PARENT))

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

        spring = SpringAnimation(panel, DynamicAnimation.TRANSLATION_X).apply {
            spring = SpringForce().apply {
                stiffness = STIFFNESS
                dampingRatio = DAMPING / (2f * sqrt(STIFFNESS))
            }
            addEndListener { _, _, _, _ ->
                if (!isOpen) panel.visibility = GONE
            }
        }
        applySide()

        ViewCompat.setOnApplyWindowInsetsListener(this) { _, insets ->
            val bars = insets.getInsets(WindowInsetsCompat.Type.systemBars())
            panel.setPadding(0, bars.top, 0, bars.bottom)
            insets
        }
    }

    private fun dp(value: Int) = (value * density).toInt()

    private fun applySide() {
        val gravity = if (onRightEdge) Gravity.RIGHT else Gravity.LEFT
        (panel.layoutParams as LayoutParams).gravity = gravity
        val radius = dp(20).toFloat()
        panel.background = GradientDrawable().apply {
            setColor(Color.parseColor("#E60E1524"))
            setStroke(dp(1), Color.parseColor("#1FFFFFFF"))
            cornerRadii = if (onRightEdge) {
                floatArrayOf(radius, radius, 0f, 0f, 0f, 0f, radius, radius)
            } else {
                floatArrayOf(0f, 0f, radius, radius, radius, radius, 0f, 0f)
            }
        }
        val bar = handle.getChildAt(0)
        (bar.layoutParams as LayoutParams).gravity =
            Gravity.CENTER_VERTICAL or gravity
        bar.requestLayout()
        panel.requestLayout()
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

    fun setEntries(entries: List<Entry>, selected: Int?) {
        list.removeAllViews()
        for (entry in entries) {
            val row = TextView(context)
            val active = entry.id == selected
            val color = Color.parseColor(if (active) "#FF3DDCFF" else "#FFE8EEF8")
            row.text = entry.title
            row.textSize = 15f
            row.setTextColor(color)
            row.gravity = Gravity.CENTER_VERTICAL
            row.minHeight = dp(52)
            row.compoundDrawablePadding = dp(16)
            row.setPaddingRelative(dp(14), 0, dp(14), 0)
            row.background = GradientDrawable().apply {
                cornerRadius = dp(16).toFloat()
                setColor(Color.parseColor(if (active) "#263DDCFF" else "#00000000"))
            }
            entry.icon?.constantState?.newDrawable()?.mutate()?.let { icon ->
                icon.setTint(color)
                icon.setBounds(0, 0, dp(22), dp(22))
                row.setCompoundDrawablesRelative(icon, null, null, null)
            }
            row.isFocusable = true
            row.setOnClickListener {
                close()
                onSelect(entry.id)
            }
            list.addView(
                row,
                LinearLayout.LayoutParams(LinearLayout.LayoutParams.MATCH_PARENT, dp(52))
            )
        }
    }

    fun open() {
        if (isOpen) return
        isOpen = true
        removeCallbacks(rest)
        scrim.visibility = VISIBLE
        scrim.alpha = 0f
        scrim.animate().alpha(1f).setDuration(SCRIM_DURATION).setListener(null).start()
        handle.visibility = INVISIBLE
        val hidden = if (onRightEdge) dp(PANEL_WIDTH).toFloat() else -dp(PANEL_WIDTH).toFloat()
        if (panel.visibility != VISIBLE) panel.translationX = hidden
        panel.visibility = VISIBLE
        spring.animateToFinalPosition(0f)
        blur(true)
        onOpenChanged(true)
    }

    fun close() {
        if (!isOpen) return
        isOpen = false
        scrim.animate().alpha(0f).setDuration(SCRIM_DURATION)
            .withEndAction { if (!isOpen) scrim.visibility = GONE }
            .start()
        handle.visibility = VISIBLE
        val hidden = if (onRightEdge) dp(PANEL_WIDTH).toFloat() else -dp(PANEL_WIDTH).toFloat()
        spring.animateToFinalPosition(hidden)
        blur(false)
        rest()
        onOpenChanged(false)
    }

    private fun blur(on: Boolean) {
        if (Build.VERSION.SDK_INT < Build.VERSION_CODES.S) return
        val radius = dp(BLUR_RADIUS).toFloat()
        val effect = if (on) {
            RenderEffect.createBlurEffect(radius, radius, Shader.TileMode.CLAMP)
        } else {
            null
        }
        backdrop().forEach { it.setRenderEffect(effect) }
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
        private const val IDLE_ALPHA = 0.35f
        private const val IDLE_DELAY = 2500L
        private const val KEY_RIGHT = "right_edge"
        private const val KEY_POSITION = "position"
    }
}
