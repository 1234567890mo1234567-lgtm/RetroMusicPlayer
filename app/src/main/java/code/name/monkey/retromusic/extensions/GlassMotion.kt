/*
 * Copyright (c) 2026 Retro Plus contributors.
 * Based on Retro Music Player (GPL-3.0).
 *
 * Licensed under the GNU General Public License v3
 */
package code.name.monkey.retromusic.extensions

import android.animation.ObjectAnimator
import android.animation.PropertyValuesHolder
import android.animation.ValueAnimator
import android.annotation.SuppressLint
import android.view.MotionEvent
import android.view.View
import android.view.animation.DecelerateInterpolator
import android.view.animation.OvershootInterpolator
import androidx.core.view.isVisible
import androidx.dynamicanimation.animation.DynamicAnimation
import androidx.dynamicanimation.animation.SpringAnimation
import androidx.dynamicanimation.animation.SpringForce
import android.content.Context
import android.provider.Settings
import androidx.viewpager2.widget.ViewPager2
import code.name.monkey.retromusic.R
import kotlin.math.abs

/** True when the system has animations switched off. */
val Context.motionReduced: Boolean
    get() = Settings.Global.getFloat(
        contentResolver, Settings.Global.ANIMATOR_DURATION_SCALE, 1f
    ) == 0f

/**
 * Slowly zooms a full screen blurred background so the glass looks alive.
 * The animation stops when [running] is false or the view leaves the window.
 */
fun View.setDrifting(running: Boolean) {
    (getTag(R.id.glass_drift) as? ObjectAnimator)?.cancel()
    setTag(R.id.glass_drift, null)
    if (!running) return
    val animator = ObjectAnimator.ofPropertyValuesHolder(
        this,
        PropertyValuesHolder.ofFloat(View.SCALE_X, 1f, 1.28f),
        PropertyValuesHolder.ofFloat(View.SCALE_Y, 1f, 1.28f),
        PropertyValuesHolder.ofFloat(View.ROTATION, 0f, 4f)
    ).apply {
        duration = 16_000L
        repeatCount = ValueAnimator.INFINITE
        repeatMode = ValueAnimator.REVERSE
    }
    setTag(R.id.glass_drift, animator)
    addOnAttachStateChangeListener(object : View.OnAttachStateChangeListener {
        override fun onViewAttachedToWindow(v: View) = Unit

        override fun onViewDetachedFromWindow(v: View) {
            animator.cancel()
            v.removeOnAttachStateChangeListener(this)
        }
    })
    animator.start()
}

/** Pops a view in, after [delay] milliseconds. */
fun View.popIn(delay: Long = 0L) {
    animate().cancel()
    alpha = 0f
    scaleX = 0.78f
    scaleY = 0.78f
    animate()
        .alpha(1f)
        .scaleX(1f)
        .scaleY(1f)
        .setStartDelay(delay)
        .setDuration(320L)
        .setInterpolator(OvershootInterpolator(1.1f))
        .start()
}

/** Staggered slide-up reveal for terminal log cards and frosted list items. */
fun View.slideUpStaggered(index: Int, baseDelay: Long = 36L) {
    val offset = 18f * resources.displayMetrics.density
    animate().cancel()
    alpha = 0f
    translationY = offset
    animate()
        .alpha(1f)
        .translationY(0f)
        .setStartDelay((index.coerceAtLeast(0).coerceAtMost(8)) * baseDelay)
        .setDuration(260L)
        .setInterpolator(DecelerateInterpolator(1.6f))
        .start()
}

/** Smooth alpha fade toggle used by full-screen viewer chrome and overlays. */
fun View.fadeToggle(visible: Boolean, duration: Long = 200L) {
    animate().cancel()
    if (visible) {
        if (!isVisible) {
            alpha = 0f
            isVisible = true
        }
        animate()
            .alpha(1f)
            .setDuration(duration)
            .withEndAction(null)
            .start()
    } else if (isVisible) {
        animate()
            .alpha(0f)
            .setDuration(duration)
            .withEndAction { isVisible = false }
            .start()
    }
}

/**
 * Liquid-glass spring press feedback (scale down to [pressedScale] on touch, spring back to 1.0).
 * Always returns false so normal click/long-click listeners continue to work unchanged.
 */
@SuppressLint("ClickableViewAccessibility")
fun View.attachLiquidGlassPress(pressedScale: Float = 0.94f) {
    if (context.motionReduced) return
    val springX = SpringAnimation(this, DynamicAnimation.SCALE_X, 1f).apply {
        spring = SpringForce(1f).apply {
            stiffness = SpringForce.STIFFNESS_MEDIUM
            dampingRatio = SpringForce.DAMPING_RATIO_MEDIUM_BOUNCY
        }
    }
    val springY = SpringAnimation(this, DynamicAnimation.SCALE_Y, 1f).apply {
        spring = SpringForce(1f).apply {
            stiffness = SpringForce.STIFFNESS_MEDIUM
            dampingRatio = SpringForce.DAMPING_RATIO_MEDIUM_BOUNCY
        }
    }
    setOnTouchListener { _, event ->
        when (event.actionMasked) {
            MotionEvent.ACTION_DOWN -> {
                springX.spring.finalPosition = pressedScale
                springY.spring.finalPosition = pressedScale
                springX.start()
                springY.start()
            }
            MotionEvent.ACTION_UP, MotionEvent.ACTION_CANCEL -> {
                springX.spring.finalPosition = 1f
                springY.spring.finalPosition = 1f
                springX.start()
                springY.start()
            }
        }
        false
    }
}

/**
 * Vertical spring-feel PageTransformer for TikTok-style full-screen video swipe:
 * scales pages cleanly from 0.96 -> 1.0 with subtle vertical parallax and gentle alpha falloff.
 */
class VerticalSpringPageTransformer : ViewPager2.PageTransformer {
    override fun transformPage(page: View, position: Float) {
        val clamped = position.coerceIn(-1f, 1f)
        val absPos = abs(clamped)
        val scale = 0.96f + (1f - absPos) * 0.04f
        page.scaleX = scale
        page.scaleY = scale
        page.alpha = 0.78f + (1f - absPos) * 0.22f
        page.translationY = -clamped * page.height * 0.06f
        page.findViewById<View?>(R.id.overlayMeta)?.translationY = clamped * page.height * 0.09f
    }
}
