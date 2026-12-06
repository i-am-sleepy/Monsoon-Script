package com.monsoonscript.keyboard.modes

import com.monsoonscript.keyboard.R

/**
 * The list behind the Modes (4-square) icon in the strip: one tile per entry. A new mode is one more line here (the owner will add more later),
 * its [KeyboardMode] value, and the case in `MonsoonIme.applyMode`.
 */
object KeyboardModes {
    val all: List<ModeEntry> = listOf(
        ModeEntry(KeyboardMode.NORMAL, R.string.mode_normal, ModeEntry.Icon.FULL),
        ModeEntry(KeyboardMode.ONE_HANDED_LEFT, R.string.mode_one_left, ModeEntry.Icon.ONE_LEFT),
        ModeEntry(KeyboardMode.ONE_HANDED_RIGHT, R.string.mode_one_right, ModeEntry.Icon.ONE_RIGHT),
        ModeEntry(KeyboardMode.FLOATING, R.string.mode_floating, ModeEntry.Icon.FLOATING),
        ModeEntry(KeyboardMode.SPLIT, R.string.mode_split, ModeEntry.Icon.SPLIT),
    )
}
