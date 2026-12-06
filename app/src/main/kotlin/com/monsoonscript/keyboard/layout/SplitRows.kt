package com.monsoonscript.keyboard.layout

import kotlin.math.abs

/**
 * How a keyboard row is cut into a left and a right half for the split keyboard (L16, D125). Pure, so it can be tested.
 *  - the empty spacers at the ends of a row are dropped (the halves have their own margins);
 *  - a row with a wide space bar is cut IN the space bar: it becomes two space keys, sized so that both halves are equally wide;
 *  - any other row is cut where the two halves are as equal as possible; with a tie the left half gets the extra key (a s d f g | h j k l).
 */
object SplitRows {
    class Halves(val left: List<Key>, val right: List<Key>) {
        val leftWeight: Float get() = left.sumOf { it.weight.toDouble() }.toFloat()
        val rightWeight: Float get() = right.sumOf { it.weight.toDouble() }.toFloat()
    }

    /** A space key at least this wide is the space bar that gets cut in two. */
    private const val SPACE_BAR_MIN = 3f
    private const val SPACE_HALF_MIN = 0.75f

    fun split(row: Array<Key>): Halves {
        val keys = row.filter { it.kind != Kind.SPACER }
        val spaceAt = keys.indexOfFirst { it.code == Codes.SPACE && it.weight >= SPACE_BAR_MIN }
        if (spaceAt >= 0) return splitAtSpace(keys, spaceAt)
        if (keys.size < 2) return Halves(keys, emptyList())
        val total = keys.sumOf { it.weight.toDouble() }.toFloat()
        var best = 1
        var bestDiff = Float.MAX_VALUE
        var left = 0f
        for (i in 1 until keys.size) {
            left += keys[i - 1].weight
            val diff = abs(left - (total - left))
            // strictly better, or equally good with the bigger left half
            if (diff < bestDiff - 0.0001f || (abs(diff - bestDiff) <= 0.0001f && left >= total - left)) {
                bestDiff = diff
                best = i
            }
        }
        return Halves(keys.subList(0, best), keys.subList(best, keys.size))
    }

    private fun splitAtSpace(keys: List<Key>, at: Int): Halves {
        val space = keys[at]
        val before = keys.subList(0, at)
        val after = keys.subList(at + 1, keys.size)
        val total = keys.sumOf { it.weight.toDouble() }.toFloat()
        val beforeW = before.sumOf { it.weight.toDouble() }.toFloat()
        var leftSpace = total / 2f - beforeW // the left half should be half of the row
        if (leftSpace < SPACE_HALF_MIN || space.weight - leftSpace < SPACE_HALF_MIN) leftSpace = space.weight / 2f
        val rightSpace = space.weight - leftSpace
        val l = ArrayList<Key>(before)
        l.add(Key(space.code, space.text, leftSpace, space.kind, space.hint, space.label))
        val r = ArrayList<Key>()
        r.add(Key(space.code, space.text, rightSpace, space.kind, space.hint, space.label))
        r.addAll(after)
        return Halves(l, r)
    }

    /** The widest half of all rows: the key width of a split page is the half's width divided by this. */
    fun widestHalf(rows: List<Halves>): Float {
        var m = 1f
        for (h in rows) m = maxOf(m, h.leftWeight, h.rightWeight)
        return m
    }
}
