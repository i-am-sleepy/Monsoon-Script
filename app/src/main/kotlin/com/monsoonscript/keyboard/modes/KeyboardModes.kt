package com.monsoonscript.keyboard.modes

import com.monsoonscript.keyboard.R

/**
 * The list behind the Modes (4-square) icon in the strip: one tile per entry. A new mode is one more line here (the owner will add more later; a tile with a tool and no mode opens a panel),
 * its [KeyboardMode] value, and the case in `MonsoonIme.applyMode`.
 */
object KeyboardModes {
    val all: List<ModeEntry> = listOf(
        ModeEntry(KeyboardMode.NORMAL, R.string.mode_normal, ModeEntry.Icon.FULL),
        ModeEntry(KeyboardMode.ONE_HANDED_LEFT, R.string.mode_one_left, ModeEntry.Icon.ONE_LEFT),
        ModeEntry(KeyboardMode.ONE_HANDED_RIGHT, R.string.mode_one_right, ModeEntry.Icon.ONE_RIGHT),
        ModeEntry(KeyboardMode.FLOATING, R.string.mode_floating, ModeEntry.Icon.FLOATING),
        ModeEntry(KeyboardMode.SPLIT, R.string.mode_split, ModeEntry.Icon.SPLIT),
        ModeEntry(null, R.string.mode_edit, ModeEntry.Icon.EDIT, ModeEntry.Tool.EDIT), // L17, D127: not a mode, it opens the edit panel
        ModeEntry(null, R.string.mode_translate, ModeEntry.Icon.TRANSLATE, ModeEntry.Tool.TRANSLATE), // L18, D128: the translate panel
        ModeEntry(null, R.string.mode_numpad, ModeEntry.Icon.NUMPAD, ModeEntry.Tool.NUMPAD), // L20, D130: opens the number numpad by hand
    )
}
