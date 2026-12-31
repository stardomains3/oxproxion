package io.github.stardomains3.oxproxion

import android.content.Context
import android.util.AttributeSet
import android.view.View
import android.widget.LinearLayout
import kotlin.math.max

/**
 * Vertical LinearLayout that measures its last child (footer) first at its natural height
 * and caps the children above it to whatever height remains, so action buttons are never
 * squished when space above the IME shrinks.
 *
 * Note: keep default top gravity (do not set gravity="bottom" or "center_vertical").
 */
class PinnedFooterLinearLayout @JvmOverloads constructor(
    context: Context,
    attrs: AttributeSet? = null,
    defStyleAttr: Int = 0
) : LinearLayout(context, attrs, defStyleAttr) {

    init {
        orientation = VERTICAL
    }

    override fun onMeasure(widthMeasureSpec: Int, heightMeasureSpec: Int) {
        val heightMode = MeasureSpec.getMode(heightMeasureSpec)
        if (orientation != VERTICAL || childCount < 2 || heightMode == MeasureSpec.UNSPECIFIED) {
            super.onMeasure(widthMeasureSpec, heightMeasureSpec)
            return
        }

        val maxHeight = MeasureSpec.getSize(heightMeasureSpec)
        val unspecifiedHeightSpec = MeasureSpec.makeMeasureSpec(0, MeasureSpec.UNSPECIFIED)

        var usedHeight = 0
        var maxWidth = 0

        // 1. Measure footer (last child) first at its full natural height
        val footerIndex = childCount - 1
        val footer = getChildAt(footerIndex)
        if (footer.visibility != View.GONE) {
            measureChildWithMargins(footer, widthMeasureSpec, 0, unspecifiedHeightSpec, 0)
            val lp = footer.layoutParams as MarginLayoutParams
            usedHeight += footer.measuredHeight + lp.topMargin + lp.bottomMargin
            maxWidth = max(maxWidth, footer.measuredWidth + lp.leftMargin + lp.rightMargin)
        }

        // 2. Measure content above it with whatever height is left
        for (i in 0 until footerIndex) {
            val child = getChildAt(i)
            if (child.visibility == View.GONE) continue
            measureChildWithMargins(child, widthMeasureSpec, 0, heightMeasureSpec, usedHeight)
            val lp = child.layoutParams as MarginLayoutParams
            usedHeight += child.measuredHeight + lp.topMargin + lp.bottomMargin
            maxWidth = max(maxWidth, child.measuredWidth + lp.leftMargin + lp.rightMargin)
        }

        val desiredWidth = maxWidth + paddingLeft + paddingRight
        val desiredHeight = usedHeight + paddingTop + paddingBottom
        val finalHeight = when (heightMode) {
            MeasureSpec.EXACTLY -> maxHeight
            MeasureSpec.AT_MOST -> desiredHeight.coerceAtMost(maxHeight)
            else -> desiredHeight
        }
        setMeasuredDimension(resolveSize(desiredWidth, widthMeasureSpec), finalHeight)
    }
}
