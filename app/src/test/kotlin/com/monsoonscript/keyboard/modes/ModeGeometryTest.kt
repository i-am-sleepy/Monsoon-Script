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

    @Test fun onlyTheSidesSnapEverywhereElseTheCardStaysPut() {
        assertEquals(0, ModeGeometry.snapSide(20, 800, 1080, 60)) // 280 free: the left edge is 20 away
        assertEquals(280, ModeGeometry.snapSide(250, 800, 1080, 60)) // the right edge is 30 away
        assertEquals(null, ModeGeometry.snapSide(140, 800, 1080, 60)) // the middle is NOT special any more (D118)
        assertEquals(null, ModeGeometry.snapSide(100, 800, 1080, 60))
        assertEquals(null, ModeGeometry.snapSide(0, 1080, 1080, 60)) // as wide as the room: nothing to dock to
        assertEquals(0, ModeGeometry.snapSide(30, 1000, 1080, 100)) // 80 free: both sides are near, the nearer wins
        assertEquals(80, ModeGeometry.snapSide(50, 1000, 1080, 100))
    }

    @Test fun pushingPastTheBottomNeedsRealPushing() {
        assertTrue(!ModeGeometry.pushedPastBottom(1000f, 1000f, 60f)) // just reaching the bottom does not count
        assertTrue(!ModeGeometry.pushedPastBottom(1050f, 1000f, 60f))
        assertTrue(ModeGeometry.pushedPastBottom(1060f, 1000f, 60f))
        assertTrue(ModeGeometry.pushedPastBottom(1400f, 1000f, 60f))
    }

    @Test fun landscapeUsesThePortraitWidthForTheSizesOfTheModes() {
        assertEquals(1080, ModeGeometry.referenceWidth(1080, 360, density)) // portrait: the window width
        assertEquals(1080, ModeGeometry.referenceWidth(2340, 360, density)) // landscape: still the phone's short side
        assertEquals(1000, ModeGeometry.referenceWidth(1000, 360, density)) // a window narrower than that: the window
        assertEquals(2340, ModeGeometry.referenceWidth(2340, 0, density)) // unknown: the window
        // a floating keyboard at scale .85 is the same width in both orientations
        assertEquals(918, (ModeGeometry.referenceWidth(1080, 360, density) * 0.85f).toInt())
        assertEquals(918, (ModeGeometry.referenceWidth(2340, 360, density) * 0.85f).toInt())
    }

    @Test fun savedModesComeBackAndUnknownOnesFallBackToNormal() {
        for (m in KeyboardMode.values()) assertEquals(m, KeyboardMode.fromId(m.id))
        assertEquals(KeyboardMode.NORMAL, KeyboardMode.fromId("nonsense"))
        assertEquals(KeyboardMode.NORMAL, KeyboardMode.fromId(null))
    }

    @Test fun everyModeHasATileAndIdsAreUnique() {
        assertEquals(KeyboardMode.values().size, KeyboardModes.all.count { it.mode != null }) // the edit panel tile (L17) opens a panel and is no mode
        assertEquals(KeyboardMode.values().size, KeyboardMode.values().map { it.id }.toSet().size)
    }
}
