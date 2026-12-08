package com.monsoonscript.keyboard.view

/**
 * Which look of the theme picture the bar at the very bottom (behind the phone's navigation buttons) and the window edges follow (L10 step 2c, D112).
 * Pure so it can be tested. The bar sits right under whatever is at the bottom of the window, so it must continue THAT picture: if it used another look it would
 * show a second, differently placed copy of the wallpaper with a visible seam (seen in the translate panel, D131).
 */
object EdgeLook {
    /**
     * [voicePanelUp] the voice typing panel is showing; [searchTyping] typing goes to a panel's search bar; [translateUp] the translate panel is showing and
     * [translatePickerOpen] its language list covers the whole panel (the keys are hidden then); [otherPanelUp] any other panel replaces the keys.
     */
    fun mode(voicePanelUp: Boolean, searchTyping: Boolean, translateUp: Boolean, translatePickerOpen: Boolean, otherPanelUp: Boolean): Int = when {
        // the translate panel keeps the real keys right above the bar: the bar continues the KEYS picture, not a second small-window copy
        translateUp -> if (translatePickerOpen) KeyboardView.MODE_SECONDARY else KeyboardView.MODE_KEYS
        voicePanelUp || searchTyping -> KeyboardView.MODE_SMALL
        otherPanelUp -> KeyboardView.MODE_SECONDARY
        else -> KeyboardView.MODE_KEYS
    }
}
