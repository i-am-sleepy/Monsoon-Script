package com.monsoonscript.keyboard.edit

/** A plain rectangle (the layout is pure so it can be tested without Android's RectF). */
class Box(val l: Float, val t: Float, val r: Float, val b: Float) {
    val width: Float get() = r - l
    val height: Float get() = b - t
    val centerX: Float get() = (l + r) / 2f
    val centerY: Float get() = (t + b) / 2f
    fun contains(x: Float, y: Float): Boolean = x >= l && x < r && y >= t && y < b
}

/** One button of the edit panel and where it sits. */
class EditCell(val button: EditButton, val box: Box)

/**
 * Where the buttons of the edit panel go (L17, D127; the Gboard-style look the owner picked): an arrow cross on the left, a column on the right
 * (Select, Select all, Cut, Copy, Paste) and one row along the bottom (ABC, Home, End, Backspace). Sizes are in pixels; [density] turns dp into px.
 */
object EditLayout {
    fun compute(w: Float, h: Float, density: Float): List<EditCell> {
        fun dp(v: Float) = v * density
        val pad = dp(8f)
        val gap = dp(6f)
        val inner = h - 2 * pad
        // the bottom row: about a fifth of the panel, but never a sliver and never a slab
        val bottomH = (inner * 0.22f).coerceIn(minOf(dp(30f), inner * 0.3f), minOf(dp(52f), inner * 0.3f))
        val mainH = inner - bottomH - gap
        val maxCol = (w - 2 * pad) * 0.45f
        val colW = ((w - 2 * pad) * 0.34f).coerceIn(minOf(dp(96f), maxCol), maxCol)
        val midGap = dp(10f)
        val crossW = maxOf(0f, w - 2 * pad - colW - midGap)
        val out = ArrayList<EditCell>(13)

        // the arrow cross: a plus of four buttons in a 3 x 3 grid, the corners and the middle stay empty
        val cw = (crossW - 2 * gap) / 3f
        val ch = (mainH - 2 * gap) / 3f
        fun cross(button: EditButton, col: Int, row: Int) {
            val l = pad + col * (cw + gap)
            val t = pad + row * (ch + gap)
            out.add(EditCell(button, Box(l, t, l + cw, t + ch)))
        }
        cross(EditButton.UP, 1, 0)
        cross(EditButton.LEFT, 0, 1)
        cross(EditButton.RIGHT, 2, 1)
        cross(EditButton.DOWN, 1, 2)

        // the right column
        val colL = w - pad - colW
        val column = arrayOf(EditButton.SELECT, EditButton.SELECT_ALL, EditButton.CUT, EditButton.COPY, EditButton.PASTE)
        val bh = (mainH - (column.size - 1) * gap) / column.size
        for (i in column.indices) {
            val t = pad + i * (bh + gap)
            out.add(EditCell(column[i], Box(colL, t, colL + colW, t + bh)))
        }

        // the bottom row, weights as on the real keys' bottom row
        val row = arrayOf(EditButton.ABC, EditButton.HOME, EditButton.END, EditButton.BACKSPACE)
        val weights = floatArrayOf(1.3f, 1f, 1f, 1.3f)
        val total = weights.sum()
        val room = w - 2 * pad - (row.size - 1) * gap
        val top = pad + mainH + gap
        var x = pad
        for (i in row.indices) {
            val bw = room * weights[i] / total
            out.add(EditCell(row[i], Box(x, top, x + bw, top + bottomH)))
            x += bw + gap
        }
        return out
    }
}
