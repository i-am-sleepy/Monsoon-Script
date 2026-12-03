package com.monsoonscript.keyboard.modes

import org.junit.Assert.assertEquals
import org.junit.Assert.assertTrue
import org.junit.Test

class ModeGeometryTest {
    private val density = 3f // a 1080 px wide phone is 360 dp

    @Test fun oneHandedTakesEightyPercentOfTheWidth() {
        assertEquals(864, ModeGeometry.oneHandedWidth(1080))
    }

    @Test fun placeMapsFractionsOntoTheFreeRoom() {
        assertEquals(0, ModeGeometry.place(0f, 1000, 400))
        assertEquals(300, ModeGeometry.place(0.5f, 1000, 400))
        assertEquals(600, ModeGeometry.place(1f, 1000, 400))
        assertEquals(0, ModeGeometry.place(1f, 300, 400)) // bigger than the room: stays at the edge
        assertEquals(600, ModeGeometry.place(7f, 1000, 400)) // out of range is clamped
    }

    @Test fun fractionOfIsTheInverseOfPlace() {
        for (f in listOf(0f, 0.25f, 0.5f, 1f)) {
            val px = ModeGeometry.place(f, 1000, 400)
            assertEquals(f, ModeGeometry.fractionOf(px, 1000, 400, 0.5f), 0.002f)
        }
        assertEquals(0.5f, ModeGeometry.fractionOf(10, 300, 400, 0.5f), 0f) // no free room: the fallback
    }

    @Test fun minimumScaleKeepsTheKeyboardUsable() {
        assertEquals(0.722f, ModeGeometry.minScale(1080, density), 0.001f) // 260 dp of 360 dp
        assertEquals(0.6f, ModeGeometry.minScale(2400, density), 0.001f) // landscape: the fixed floor
        assertEquals(1f, ModeGeometry.minScale(600, density), 0f) // a tiny screen: no room to shrink
    }

    @Test fun resizeFollowsTheFingerAndStaysInRange() {
        assertEquals(0.9f, ModeGeometry.scaleAfterResize(864, 108f, 1080, density), 0.001f)
        assertEquals(1f, ModeGeometry.scaleAfterResize(864, 900f, 1080, density), 0f)
        assertEquals(ModeGeometry.minScale(1080, density), ModeGeometry.scaleAfterResize(864, -900f, 1080, density), 0f)
    }

    @Test fun releasingNearAnEdgeDocksToIt() {
        assertEquals(0f, ModeGeometry.snapX(40, 1000, 800, 72), 0f)
        assertEquals(1f, ModeGeometry.snapX(150, 1000, 800, 72), 0f) // 200 free, 50 left of it
        val mid = ModeGeometry.snapX(100, 1000, 800, 72)
        assertTrue(mid > 0f && mid < 1f)
        assertEquals(0.5f, mid, 0f)
    }

    @Test fun savedModesComeBackAndUnknownOnesFallBackToNormal() {
        for (m in KeyboardMode.values()) assertEquals(m, KeyboardMode.fromId(m.id))
        assertEquals(KeyboardMode.NORMAL, KeyboardMode.fromId("nonsense"))
        assertEquals(KeyboardMode.NORMAL, KeyboardMode.fromId(null))
    }

    @Test fun everyModeHasATileAndIdsAreUnique() {
        assertEquals(KeyboardMode.values().size, KeyboardModes.all.size)
        assertEquals(KeyboardMode.values().size, KeyboardMode.values().map { it.id }.toSet().size)
    }
}
