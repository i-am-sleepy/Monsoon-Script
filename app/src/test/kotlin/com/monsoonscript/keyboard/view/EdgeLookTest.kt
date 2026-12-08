package com.monsoonscript.keyboard.view

import org.junit.Assert.assertEquals
import org.junit.Test

/** The look of the bottom bar (D131): under the translate panel's keys it must be the keys' picture, not a second small-window copy. */
class EdgeLookTest {
    private val keys = KeyboardView.MODE_KEYS
    private val secondary = KeyboardView.MODE_SECONDARY
    private val small = KeyboardView.MODE_SMALL

    private fun mode(voice: Boolean = false, search: Boolean = false, translate: Boolean = false, picker: Boolean = false, other: Boolean = false) =
        EdgeLook.mode(voice, search, translate, picker, other)

    @Test fun plainKeysFollowTheKeysLook() = assertEquals(keys, mode())

    @Test fun translatePanelWithTheKeysBelowItKeepsTheKeysPictureOnTheBar() {
        // translate types through the search machinery (searchTyping is on), but it must NOT get the small-window look
        assertEquals(keys, mode(search = true, translate = true, other = true))
    }

    @Test fun translateLanguageListCoversTheWholePanelSoTheBarFollowsTheSecondaryLook() {
        assertEquals(secondary, mode(search = true, translate = true, picker = true, other = true))
    }

    @Test fun otherSearchBarsAndVoiceTypingKeepTheirSmallWindowLook() {
        assertEquals(small, mode(search = true, other = true))
        assertEquals(small, mode(voice = true, other = true))
    }

    @Test fun aFullPanelFollowsTheSecondaryLook() = assertEquals(secondary, mode(other = true))
}
