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

    @Test fun aDraggedCornerFollowsTheFingerOnTheBiggerWish() {
        // 864 px wide card (scale .8), 600 px tall: 750 px of height per unit of scale
        assertEquals(0.9f, ModeGeometry.cornerScale(972f, 100f, 750f, 1080, density), 0.001f) // the width wants .9, the height only .13
        assertEquals(0.9f, ModeGeometry.cornerScale(100f, 675f, 750f, 1080, density), 0.001f) // the height wants .9
        assertEquals(1f, ModeGeometry.cornerScale(5000f, 5000f, 750f, 1080, density), 0f)
        assertEquals(ModeGeometry.minScale(1080, density), ModeGeometry.cornerScale(-50f, -50f, 750f, 1080, density), 0f) // finger across the anchor: smallest
    }

    @Test fun aDropNearAnEdgeOrTheMiddleSnapsAndSaysSo() {
        val s = ModeGeometry.snap(20, 400, 800, 600, 1080, 2000, 60) // 280 free wide: edges 0 and 280, middle 140
        assertEquals(0, s.left)
        assertTrue(s.x)
        assertEquals(400, s.top)
        assertTrue(!s.y)
        val mid = ModeGeometry.snap(150, 1390, 800, 600, 1080, 2000, 60) // 1400 free high: the bottom is 1400
        assertEquals(140, mid.left)
        assertTrue(mid.x)
        assertEquals(1400, mid.top)
        assertTrue(mid.y)
        val none = ModeGeometry.snap(70, 700, 800, 600, 1080, 2000, 60)
        assertTrue(!none.x && !none.y)
        assertEquals(70, none.left)
        assertEquals(700, none.top)
        assertTrue(!ModeGeometry.snap(0, 0, 1080, 600, 1080, 2000, 60).x) // as wide as the room: nothing to snap sideways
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
