package com.monsoonscript.keyboard.view

import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertTrue
import org.junit.Test

/** The click volume setting (L22, D129): a percentage turned into a gain that grows like a volume knob. */
class KeyVolumeTest {
    @Test fun theTopOfTheSliderIsFullVolumeAsBefore() {
        assertTrue(KeyVolume.isFull(100))
        assertEquals(1f, KeyVolume.gain(100), 0.0001f)
        assertFalse(KeyVolume.isFull(99))
    }

    @Test fun gainGrowsWithThePercentageAndNeverReachesSilence() {
        var last = 0f
        for (p in KeyVolume.MIN..KeyVolume.MAX) {
            val g = KeyVolume.gain(p)
            assertTrue("$p% must not be quieter than ${p - 1}%", g >= last)
            assertTrue(g > 0f && g <= 1f)
            last = g
        }
        assertEquals(0.01f, KeyVolume.gain(KeyVolume.MIN), 0.0001f)
    }

    @Test fun halfWayOnTheSliderIsAQuarterOfTheAmplitudeLikeAVolumeKnob() {
        assertEquals(0.25f, KeyVolume.gain(50), 0.0001f)
    }

    @Test fun savedValuesOutsideTheRangeAreBroughtBack() {
        assertEquals(KeyVolume.MIN, KeyVolume.clamp(-5))
        assertEquals(KeyVolume.MIN, KeyVolume.clamp(0))
        assertEquals(KeyVolume.MAX, KeyVolume.clamp(500))
        assertEquals(KeyVolume.gain(KeyVolume.MAX), KeyVolume.gain(9999), 0f)
    }
}
