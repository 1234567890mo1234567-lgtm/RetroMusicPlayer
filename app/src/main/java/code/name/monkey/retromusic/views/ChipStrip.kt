/*
 * Copyright (c) 2026 Retro Plus contributors.
 * Based on Retro Music Player (GPL-3.0).
 *
 * Licensed under the GNU General Public License v3
 */
package code.name.monkey.retromusic.views

import android.content.Context
import android.view.Gravity
import android.widget.HorizontalScrollView
import android.widget.LinearLayout
import android.widget.TextView
import androidx.core.content.ContextCompat
import code.name.monkey.retromusic.R

/** A sideways row of glass pills that sits under the toolbar. */
class ChipStrip(context: Context) : HorizontalScrollView(context) {

    private val row = LinearLayout(context)
    private val density = resources.displayMetrics.density

    init {
        isHorizontalScrollBarEnabled = false
        clipToPadding = false
        setPadding(dp(16), dp(2), dp(16), dp(8))
        addView(row)
    }

    private fun dp(value: Int) = (value * density).toInt()

    fun setEntries(
        entries: List<CollapsibleEdgeNav.Entry>,
        selected: Int,
        onSelect: (Int) -> Unit
    ) {
        row.removeAllViews()
        for (entry in entries) {
            val chip = TextView(context)
            val active = entry.id == selected
            val color = ContextCompat.getColor(
                context, if (active) R.color.chip_text_active else R.color.chip_text
            )
            chip.text = entry.title
            chip.textSize = 13f
            chip.setTextColor(color)
            chip.gravity = Gravity.CENTER
            chip.isSelected = active
            chip.isFocusable = true
            chip.setBackgroundResource(if (active) R.drawable.bg_chip_active else R.drawable.bg_chip)
            chip.setPaddingRelative(dp(14), 0, dp(14), 0)
            chip.compoundDrawablePadding = dp(6)
            entry.icon?.constantState?.newDrawable()?.mutate()?.let { icon ->
                icon.setTint(color)
                icon.setBounds(0, 0, dp(16), dp(16))
                chip.setCompoundDrawablesRelative(icon, null, null, null)
            }
            chip.stateListAnimator = android.animation.AnimatorInflater
                .loadStateListAnimator(context, R.animator.press_bounce)
            chip.setOnClickListener { onSelect(entry.id) }
            val params = LinearLayout.LayoutParams(LinearLayout.LayoutParams.WRAP_CONTENT, dp(40))
            params.marginEnd = dp(8)
            row.addView(chip, params)
            if (active) post { smoothScrollTo((chip.left - dp(48)).coerceAtLeast(0), 0) }
        }
    }
}
