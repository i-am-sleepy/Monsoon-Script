package com.monsoonscript.keyboard.view

import android.graphics.Canvas
import android.graphics.Matrix
import android.graphics.Paint
import android.graphics.Path

/**
 * Draws the icons whose shapes are paths in unit-square coordinates (0..1) at their pixel size.
 *
 * Why not `canvas.scale(size, size)` and `drawPath(unitPath)`: Android 8.x phones (the owner's Oppo A3s) draw a path as a small picture made at the
 * path's own size and then stretch it to the canvas scale. A path of 1 x 1 units becomes a picture of a few pixels, stretched 40 times: the shift, backspace,
 * Enter, clipboard and emoji-panel icons came out as soft glowing blobs. Here the path itself is scaled to pixels once (cached per path and size), the stroke
 * width is scaled with it, and the canvas is only moved, so every Android version draws the same sharp icon. Shapes drawn with drawCircle / drawLine / drawArc
 * under a scaled canvas were never affected.
 */
internal class PathIcons {
    private class Scaled {
        val path = Path()
        var size = -1f
        var mirror = false
    }

    private val matrix = Matrix()
    private val cache = HashMap<Path, Scaled>()

    /**
     * Draws the unit-square [path] with its top left corner at ([left], [top]), [size] pixels wide and high, with [paint], whose stroke width is in unit
     * coordinates (it is scaled here and put back). [mirror] flips the icon left to right.
     */
    fun draw(c: Canvas, path: Path, left: Float, top: Float, size: Float, paint: Paint, mirror: Boolean = false) {
        val scaled = cache.getOrPut(path) { Scaled() }
        if (scaled.size != size || scaled.mirror != mirror) {
            matrix.setScale(if (mirror) -size else size, size)
            if (mirror) matrix.postTranslate(size, 0f)
            scaled.path.rewind()
            path.transform(matrix, scaled.path)
            scaled.size = size
            scaled.mirror = mirror
        }
        val unitStroke = paint.strokeWidth
        paint.strokeWidth = unitStroke * size
        c.save()
        c.translate(left, top)
        c.drawPath(scaled.path, paint)
        c.restore()
        paint.strokeWidth = unitStroke
    }
}
