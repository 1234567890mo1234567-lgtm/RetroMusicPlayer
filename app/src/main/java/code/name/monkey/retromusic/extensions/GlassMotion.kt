package code.name.monkey.retromusic.extensions

import android.animation.ObjectAnimator
import android.animation.PropertyValuesHolder
import android.animation.ValueAnimator
import android.view.View
import android.view.animation.OvershootInterpolator
import code.name.monkey.retromusic.R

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
        PropertyValuesHolder.ofFloat(View.SCALE_X, 1f, 1.35f),
        PropertyValuesHolder.ofFloat(View.SCALE_Y, 1f, 1.35f),
        PropertyValuesHolder.ofFloat(View.ROTATION, 0f, 6f)
    ).apply {
        duration = 14_000L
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
    scaleX = 0.7f
    scaleY = 0.7f
    animate()
        .alpha(1f)
        .scaleX(1f)
        .scaleY(1f)
        .setStartDelay(delay)
        .setDuration(350L)
        .setInterpolator(OvershootInterpolator())
        .start()
}
