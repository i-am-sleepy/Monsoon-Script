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

    /** Where a dropped card lands: [left] / [top] in pixels, [x] / [y] true when that axis snapped to something (and the preview shows it). */
    class Snap(val left: Int, val top: Int, val x: Boolean, val y: Boolean)

    /**
     * A card of [cw] x [ch] dropped with its corner at ([left], [top]) inside a room of [roomW] x [roomH] snaps to the left edge, the middle or the right edge, and to the
     * top or the bottom, when it is within [snapPx] of one.
     */
    fun snap(left: Int, top: Int, cw: Int, ch: Int, roomW: Int, roomH: Int, snapPx: Int): Snap {
        val freeW = max(0, roomW - cw)
        val freeH = max(0, roomH - ch)
        var sx = left
        var gotX = false
        if (freeW > 0) {
            var best = snapPx + 1
            for (c in intArrayOf(0, freeW / 2, freeW)) {
                val d = kotlin.math.abs(left - c)
                if (d <= snapPx && d < best) {
                    best = d
                    sx = c
                    gotX = true
                }
            }
        }
        var sy = top
        var gotY = false
        if (freeH > 0) {
            var best = snapPx + 1
            for (c in intArrayOf(0, freeH)) {
                val d = kotlin.math.abs(top - c)
                if (d <= snapPx && d < best) {
                    best = d
                    sy = c
                    gotY = true
                }
            }
        }
        return Snap(sx, sy, gotX, gotY)
    }
}
