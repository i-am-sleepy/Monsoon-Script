package com.monsoonscript.keyboard.modes

/**
 * The special keyboard modes (L14, D116). [id] is what is saved in the settings, so never change an id once it shipped.
 * To add a mode later: one value here, one entry in [KeyboardModes.all], and the case in `MonsoonIme.applyMode`.
 */
enum class KeyboardMode(val id: String) {
    NORMAL("normal"),
    ONE_HANDED_LEFT("one_left"),
    ONE_HANDED_RIGHT("one_right"),
    FLOATING("floating"),
    SPLIT("split"); // L16, D125: two halves with a gap between them (the app shows through), rounded corners

    val isOneHanded: Boolean get() = this == ONE_HANDED_LEFT || this == ONE_HANDED_RIGHT

    companion object {
        /** An unknown or missing saved id means the normal keyboard. */
        fun fromId(id: String?): KeyboardMode = values().firstOrNull { it.id == id } ?: NORMAL
    }
}

/**
 * What the Modes icon in the strip lists: one tile per entry, in this order. [icon] is drawn by `ModesPanelView`.
 * A tile with a [mode] switches the keyboard to it; a tile with a [tool] and no mode opens a panel instead (L17, D127: the edit panel; L18, D128: the translate panel; L20, D130: the numpad), is never saved and never "in use".
 */
class ModeEntry(val mode: KeyboardMode?, val labelRes: Int, val icon: Icon, val tool: Tool? = null) {
    enum class Icon { FULL, ONE_LEFT, ONE_RIGHT, FLOATING, SPLIT, EDIT, TRANSLATE, NUMPAD }

    /** The panels the Modes grid can open besides the keyboard modes. */
    enum class Tool { EDIT, TRANSLATE, NUMPAD }
}
