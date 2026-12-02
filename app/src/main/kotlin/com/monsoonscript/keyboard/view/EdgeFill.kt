package com.monsoonscript.keyboard.view

import android.graphics.Canvas
import android.graphics.ColorFilter
import android.graphics.PixelFormat
import android.graphics.drawable.Drawable

/**
 * The background of the whole keyboard window (L10 step 2c, D112): the theme's picture (or its plain color) over the area the keys do not cover: the bar at the bottom where
 * the phone draws its navigation buttons (the phone's own bar color is made see-through so this shows) and, with the window allowed under the camera cutout, the strip next to it.
 */
class EdgeFill(
    private val palette: () -> KeyboardView.Palette?,
    private val landscape: () -> Boolean,
    private val mode: () -> Int,
) : Drawable() {
    override fun draw(canvas: Canvas) {
        val pal = palette() ?: return
        val b = pal.backdropFor(mode()) // the bar at the bottom follows whichever look is showing: keys, secondary panel or small window
        val r = bounds
        if (r.isEmpty) return
        canvas.save()
        canvas.translate(r.left.toFloat(), r.top.toFloat())
        if (b != null) b.draw(canvas, r.width(), r.height(), landscape()) else canvas.drawColor(pal.bg)
        canvas.restore()
    }

    override fun setAlpha(alpha: Int) {}

    override fun setColorFilter(colorFilter: ColorFilter?) {}

    @Deprecated("Deprecated in Java")
    override fun getOpacity(): Int = PixelFormat.OPAQUE
}
