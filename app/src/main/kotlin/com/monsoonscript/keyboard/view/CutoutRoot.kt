package com.monsoonscript.keyboard.view

import android.content.Context
import android.graphics.Canvas
import android.widget.LinearLayout

/**
 * The column that holds the keys and the panels in the keyboard window (L10 step 2c, D115). With the edges option on, the window reaches under the camera cutout
 * (landscape) and under the bar at the bottom: the column keeps the keys clear of the cutout with side padding and paints the background into that padding, and
 * with [windowAligned] every view draws the picture as one image over the WHOLE window ([KeyboardView.Palette]) so the keys, the padding, the strip beside the cutout
 * and the bottom bar line up. [mode] says which look of the picture is showing (keys, secondary panels, small windows).
 */
class CutoutRoot(context: Context, private val palette: () -> KeyboardView.Palette?) : LinearLayout(context) {
    /** True while the keyboard paints its own (rounded) backgrounds, as the split keyboard does (L16): then this column paints none. */
    var transparent: Boolean = false

    /** True while the picture is one image over the whole window (the edges option on and a picture set). */
    var windowAligned: Boolean = false

    /** Which look is showing now: [KeyboardView.MODE_KEYS], [KeyboardView.MODE_SECONDARY] or [KeyboardView.MODE_SMALL]. */
    var mode: () -> Int = { KeyboardView.MODE_KEYS }

    fun hasSidePadding(): Boolean = paddingLeft > 0 || paddingRight > 0

    /** Set the padding the cutout needs (0 = none). */
    fun setCutoutPadding(left: Int, right: Int) {
        if (left == paddingLeft && right == paddingRight) return
        setPadding(left, 0, right, 0)
        invalidate()
    }

    override fun dispatchDraw(canvas: Canvas) {
        if (!transparent && (hasSidePadding() || windowAligned)) palette()?.paintFor(mode(), this, canvas)
        super.dispatchDraw(canvas)
    }
}
