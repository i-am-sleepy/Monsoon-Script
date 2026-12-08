package com.monsoonscript.keyboard.layout

import com.monsoonscript.keyboard.lang.Language
import org.junit.Assert.assertEquals
import org.junit.Assert.assertTrue
import org.junit.Test

class SplitRowsTest {
    private val everyLanguage = listOf(Language.ENGLISH, Language.AVRO, Language.PROBHAT, Language.NATIONAL)

    private fun halves(page: Array<Array<Key>>) = page.map { SplitRows.split(it) }

    @Test fun aRowOfTenEqualKeysIsCutInTheMiddle() {
        val row = Layouts.pages(Language.ENGLISH)[Layouts.PAGE_LETTERS][0]
        val h = SplitRows.split(row)
        assertEquals(5, h.left.size)
        assertEquals(5, h.right.size)
        assertEquals(h.leftWeight, h.rightWeight, 0.001f)
    }

    @Test fun anOddRowGivesTheExtraKeyToTheLeftHalf() {
        val row = Layouts.pages(Language.ENGLISH)[Layouts.PAGE_LETTERS][1] // a s d f g h j k l, with a spacer at each end
        val h = SplitRows.split(row)
        assertEquals(5, h.left.size)
        assertEquals(4, h.right.size)
        assertTrue("the spacers are dropped", (h.left + h.right).none { it.kind == Kind.SPACER })
    }

    @Test fun theSpaceBarIsCutInTwoAndTheHalvesAreEquallyWide() {
        val row = Layouts.pages(Language.ENGLISH)[Layouts.PAGE_LETTERS][3]
        val h = SplitRows.split(row)
        assertEquals(1, h.left.count { it.code == Codes.SPACE })
        assertEquals(1, h.right.count { it.code == Codes.SPACE })
        assertEquals(h.leftWeight, h.rightWeight, 0.01f)
        val original = row.first { it.code == Codes.SPACE }.weight
        val halves = (h.left + h.right).filter { it.code == Codes.SPACE }.sumOf { it.weight.toDouble() }.toFloat()
        assertEquals(original, halves, 0.001f)
    }

    @Test fun withTheEmojiKeyTheHalvesStillComeOutEqual() {
        for (l in everyLanguage) {
            val last = Layouts.withEmojiKey(Layouts.pages(l)[Layouts.PAGE_LETTERS]).last()
            val h = SplitRows.split(last)
            assertTrue("$l bottom row", Math.abs(h.leftWeight - h.rightWeight) < 0.01f)
        }
    }

    @Test fun noKeyIsLostOrInventedOnAnyPageOfAnyLanguage() {
        for (l in everyLanguage) for ((pi, page) in Layouts.pages(l).withIndex()) for (row in page) {
            val h = SplitRows.split(row)
            val want = row.filter { it.kind != Kind.SPACER }
            val got = (h.left + h.right).toMutableList()
            // a cut space bar shows up twice: count it once
            val spaces = got.filter { it.code == Codes.SPACE && it.weight < row.firstOrNull { k -> k.code == Codes.SPACE }?.weight ?: 99f }
            if (spaces.size == 2) got.remove(spaces[1])
            assertEquals("$l page $pi: same keys", want.map { it.code to it.text }, got.map { it.code to it.text })
            val wantW = want.sumOf { it.weight.toDouble() }.toFloat()
            assertTrue("$l page $pi: same total width", Math.abs(wantW - (h.leftWeight + h.rightWeight)) < 0.01f)
        }
    }

    @Test fun everyPageFitsHalvesOfAboutTheSameWidth() {
        for (l in everyLanguage) for ((pi, page) in Layouts.pages(l).withIndex()) {
            val hs = halves(page)
            for (h in hs) assertTrue("$l page $pi: halves within 2 of each other", Math.abs(h.leftWeight - h.rightWeight) <= 2f)
            assertTrue("$l page $pi: no half wider than 6.5", SplitRows.widestHalf(hs) <= 6.5f)
        }
    }

    @Test fun theNumpadSplitsIntoTwoColumnsAndTwoColumns() {
        for (p in Layouts.PAGE_NUMPAD until Layouts.PAGE_COUNT) for (row in Layouts.pages[p]) { // gaps count as keys: the grid stays two and two
            val h = SplitRows.split(row)
            assertEquals(2, h.left.size)
            assertEquals(2, h.right.size)
        }
    }
}
