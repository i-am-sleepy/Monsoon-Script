package com.monsoonscript.keyboard.modes

import kotlin.math.max
import kotlin.math.min
import kotlin.math.roundToInt

/**
 * The numbers of the one-handed and floating modes (L14, D116), pure so they can be tested. Sizes are pixels; places are FRACTIONS of the free room
 * (0 = left / top, 1 = right / bottom), so a place saved in portrait is still sensible in landscape.
 */
object ModeGeometry {
    /** One-handed: the keyboard takes this much of the screen width, the side column the rest. */
    const val ONE_HANDED_FRACTION = 0.80f

    /** Floating: the keyboard starts at this scale (1 = the full screen width), and never gets smaller than [FLOAT_MIN_SCALE] or [FLOAT_MIN_DP]. */
    const val FLOAT_DEFAULT_SCALE = 0.85f
    const val FLOAT_MIN_SCALE = 0.60f
    const val FLOAT_MIN_DP = 260f

    /** Where a fresh floating keyboard sits: centered, resting on the bottom. */
    const val FLOAT_DEFAULT_X = 0.5f
    const val FLOAT_DEFAULT_Y = 1f

    /** Width in pixels of the keyboard in one-handed mode. */
    fun oneHandedWidth(total: Int): Int = (total * ONE_HANDED_FRACTION).roundToInt()

    /** The smallest scale a floating keyboard may have on a screen [totalPx] wide ([density] = pixels per dp). */
    fun minScale(totalPx: Int, density: Float): Float {
        if (totalPx <= 0) return FLOAT_MIN_SCALE
        return min(1f, max(FLOAT_MIN_SCALE, FLOAT_MIN_DP * density / totalPx))
    }

    fun clampScale(scale: Float, totalPx: Int, density: Float): Float = scale.coerceIn(minScale(totalPx, density), 1f)

    fun clampFraction(f: Float): Float = if (f.isNaN()) 0.5f else f.coerceIn(0f, 1f)

    /** Pixel position of a keyboard of [size] inside [room] pixels, for the fraction [f]. A keyboard bigger than the room sits at 0. */
    fun place(f: Float, room: Int, size: Int): Int = (clampFraction(f) * max(0, room - size)).roundToInt()

    /** The fraction for a keyboard of [size] that has its edge at [px] inside [room]: the inverse of [place]. No free room = [fallback]. */
    fun fractionOf(px: Int, room: Int, size: Int, fallback: Float): Float {
        val free = room - size
        if (free <= 0) return fallback
        return clampFraction(px.toFloat() / free)
    }

    /** The new scale while the resize handle is dragged: [startWidth] pixels grow by [dx] (negative when the handle sits on the left, so the caller flips the sign). */
    fun scaleAfterResize(startWidth: Int, dx: Float, totalPx: Int, density: Float): Float {
        if (totalPx <= 0) return FLOAT_DEFAULT_SCALE
        return clampScale((startWidth + dx) / totalPx, totalPx, density)
    }

    /** A drag that ends within [snapPx] of the left or right edge docks to it (fraction 0 or 1). */
    fun snapX(leftPx: Int, room: Int, size: Int, snapPx: Int): Float {
        val free = room - size
        if (free <= 0) return FLOAT_DEFAULT_X
        if (leftPx <= snapPx) return 0f
        if (free - leftPx <= snapPx) return 1f
        return clampFraction(leftPx.toFloat() / free)
    }
}
