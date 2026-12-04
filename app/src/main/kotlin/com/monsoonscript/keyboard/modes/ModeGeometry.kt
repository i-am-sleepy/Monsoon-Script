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

    /**
     * The width a "full" keyboard has for the sizes of the modes (D119): the window width in portrait, but in landscape the PORTRAIT width (the phone's short side,
     * [smallestWidthDp] from the configuration), so a floating or one-handed keyboard is the same size in both orientations instead of a stretched landscape one.
     */
    fun referenceWidth(totalPx: Int, smallestWidthDp: Int, density: Float): Int {
        val short = (smallestWidthDp * density).roundToInt()
        return if (short <= 0) totalPx else min(totalPx, short)
    }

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

    /**
     * The scale while a corner is dragged like the corner of a window (L14, D117): the opposite corner stays where it is, the finger is [dx] pixels across and [dy]
     * pixels down from it. The keyboard keeps its shape, so the bigger of the two wishes wins (the corner then follows the finger on that axis). [heightPerScale] is
     * the card's height divided by its scale when the drag began.
     */
    fun cornerScale(dx: Float, dy: Float, heightPerScale: Float, totalPx: Int, density: Float): Float {
        if (totalPx <= 0) return FLOAT_DEFAULT_SCALE
        val sw = max(0f, dx) / totalPx
        val sh = if (heightPerScale > 0f) max(0f, dy) / heightPerScale else 0f
        return clampScale(max(sw, sh), totalPx, density)
    }

    /**
     * A card dropped with its left edge at [left] docks to the left or the right edge of a room [roomW] wide when it is within [snapPx] of that edge: the left edge
     * it ends at, or null (it stays exactly where it is). Only the sides snap (D118): everywhere else a floating keyboard stays where it is put.
     */
    fun snapSide(left: Int, cw: Int, roomW: Int, snapPx: Int): Int? {
        val free = roomW - cw
        if (free <= 0) return null
        val toLeft = left
        val toRight = free - left
        if (toLeft <= snapPx && toLeft <= toRight) return 0
        if (toRight <= snapPx) return free
        return null
    }

    /** The finger wants the card at [wantTop] but it may not go lower than [maxTop]: pushing [pushPx] or more past it is "pushing at the bottom". */
    fun pushedPastBottom(wantTop: Float, maxTop: Float, pushPx: Float): Boolean = wantTop >= maxTop + pushPx
}
