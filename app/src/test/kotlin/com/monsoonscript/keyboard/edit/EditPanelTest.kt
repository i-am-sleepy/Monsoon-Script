package com.monsoonscript.keyboard.edit

import com.monsoonscript.keyboard.modes.KeyboardModes
import com.monsoonscript.keyboard.modes.ModeEntry
import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertNotNull
import org.junit.Assert.assertTrue
import org.junit.Test

/** The pure parts of the edit panel (L17, D127): which key each button sends, the hold-to-repeat rhythm and where the buttons sit. */
class EditPanelTest {
    private fun cell(cells: List<EditCell>, b: EditButton): Box = cells.first { it.button == b }.box

    private fun overlap(a: Box, b: Box): Boolean = a.l < b.r && b.l < a.r && a.t < b.b && b.t < a.b

    @Test fun cursorButtonsSendTheEditorsOwnCursorKeys() {
        assertEquals(19, EditButton.UP.keyCode)
        assertEquals(20, EditButton.DOWN.keyCode)
        assertEquals(21, EditButton.LEFT.keyCode)
        assertEquals(22, EditButton.RIGHT.keyCode)
        assertEquals(122, EditButton.HOME.keyCode)
        assertEquals(123, EditButton.END.keyCode)
        for (b in listOf(EditButton.SELECT, EditButton.SELECT_ALL, EditButton.CUT, EditButton.COPY, EditButton.PASTE, EditButton.BACKSPACE, EditButton.ABC)) {
            assertFalse("$b is not a cursor key", b.isMove)
        }
    }

    @Test fun onlyArrowsAndBackspaceRepeat() {
        val repeating = EditButton.values().filter { it.repeats }.toSet()
        assertEquals(setOf(EditButton.UP, EditButton.DOWN, EditButton.LEFT, EditButton.RIGHT, EditButton.BACKSPACE), repeating)
    }

    @Test fun textActionsAreTheFourCommands() {
        val actions = EditButton.values().filter { it.isAction }.toSet()
        assertEquals(setOf(EditButton.SELECT_ALL, EditButton.CUT, EditButton.COPY, EditButton.PASTE), actions)
    }

    @Test fun selectAddsTheShiftMetaState() {
        assertEquals(0, EditKeys.meta(false))
        val m = EditKeys.meta(true)
        assertTrue(m and 0x1 != 0) // META_SHIFT_ON
        assertTrue(m and 0x40 != 0) // META_SHIFT_LEFT_ON
    }

    @Test fun repeatPausesThenSpeedsUp() {
        assertEquals(EditRepeat.FIRST_MS, EditRepeat.delay(0))
        var last = EditRepeat.delay(1)
        for (n in 2..60) {
            val d = EditRepeat.delay(n)
            assertTrue("repeat $n must not slow down", d <= last)
            assertTrue(d > 0)
            last = d
        }
        assertTrue(EditRepeat.delay(1) < EditRepeat.FIRST_MS)
    }

    @Test fun everyButtonHasExactlyOneCell() {
        val cells = EditLayout.compute(360f, 260f, 1f)
        assertEquals(EditButton.values().size, cells.size)
        for (b in EditButton.values()) assertEquals("$b", 1, cells.count { it.button == b })
    }

    @Test fun buttonsStayInsideThePanelAndNeverTouch() {
        for ((w, h) in listOf(360f to 260f, 411f to 300f, 320f to 220f, 700f to 150f, 800f to 190f, 240f to 160f)) {
            val cells = EditLayout.compute(w, h, 1f)
            for (c in cells) {
                assertTrue("${c.button} has room at ${w}x$h", c.box.width > 0f && c.box.height > 0f)
                assertTrue("${c.button} inside at ${w}x$h", c.box.l >= 0f && c.box.t >= 0f && c.box.r <= w + 0.01f && c.box.b <= h + 0.01f)
            }
            for (i in cells.indices) for (j in i + 1 until cells.size) {
                assertFalse("${cells[i].button} / ${cells[j].button} overlap at ${w}x$h", overlap(cells[i].box, cells[j].box))
            }
        }
    }

    @Test fun theArrowsFormACrossOnTheLeft() {
        val cells = EditLayout.compute(360f, 260f, 1f)
        val up = cell(cells, EditButton.UP)
        val down = cell(cells, EditButton.DOWN)
        val left = cell(cells, EditButton.LEFT)
        val right = cell(cells, EditButton.RIGHT)
        assertEquals(up.centerX, down.centerX, 0.01f)
        assertEquals(left.centerY, right.centerY, 0.01f)
        assertTrue(up.centerY < left.centerY && left.centerY < down.centerY)
        assertTrue(left.centerX < up.centerX && up.centerX < right.centerX)
        val selectBox = cell(cells, EditButton.SELECT)
        assertTrue("the cross is left of the column", right.r <= selectBox.l)
    }

    @Test fun theColumnIsSelectSelectAllCutCopyPasteTopToBottom() {
        val cells = EditLayout.compute(360f, 260f, 1f)
        val order = listOf(EditButton.SELECT, EditButton.SELECT_ALL, EditButton.CUT, EditButton.COPY, EditButton.PASTE)
        for (i in 0 until order.size - 1) assertTrue(cell(cells, order[i]).b <= cell(cells, order[i + 1]).t)
        assertEquals(cell(cells, EditButton.SELECT).l, cell(cells, EditButton.PASTE).l, 0.01f)
    }

    @Test fun theBottomRowIsAbcHomeEndBackspaceLeftToRight() {
        val cells = EditLayout.compute(360f, 260f, 1f)
        val order = listOf(EditButton.ABC, EditButton.HOME, EditButton.END, EditButton.BACKSPACE)
        for (i in 0 until order.size - 1) assertTrue(cell(cells, order[i]).r <= cell(cells, order[i + 1]).l)
        val bottom = cell(cells, EditButton.ABC)
        assertTrue("the row is below the cross and the column", bottom.t >= cell(cells, EditButton.DOWN).b && bottom.t >= cell(cells, EditButton.PASTE).b)
        for (b in order) assertEquals(bottom.t, cell(cells, b).t, 0.01f)
    }

    @Test fun buttonsAreBigEnoughToTapOnAPhone() {
        // 2.75 density: a 1080 px wide phone is about 393 dp; the panel is about 280 dp tall in portrait
        val d = 2.75f
        val cells = EditLayout.compute(1080f, 280f * d, d)
        for (c in cells) assertTrue("${c.button} at least 30 dp high", c.box.height >= 30f * d - 0.5f)
        for (b in listOf(EditButton.UP, EditButton.DOWN, EditButton.LEFT, EditButton.RIGHT)) assertTrue("$b at least 44 dp wide", cell(cells, b).width >= 44f * d)
    }

    @Test fun theModesGridHasOneEditTileThatIsNoMode() {
        val edit = KeyboardModes.all.filter { it.tool == ModeEntry.Tool.EDIT }
        assertEquals(1, edit.size)
        assertEquals(null, edit[0].mode)
        assertNotNull(KeyboardModes.all.firstOrNull { it.mode != null })
        for (e in KeyboardModes.all.filter { it.tool != null }) assertEquals("a tool tile is no mode", null, e.mode)
    }
}
