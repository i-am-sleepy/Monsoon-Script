package com.monsoonscript.keyboard.edit

import android.view.KeyEvent

/**
 * The buttons of the edit panel (L17, D127). [keyCode] is the key press the editor receives for a cursor button (0 for the rest),
 * [repeats] says that holding the button repeats it (arrows and Backspace, like a hardware key).
 * The key codes are Java constants, inlined by the compiler, so this file also runs in plain JVM tests.
 */
enum class EditButton(val keyCode: Int, val repeats: Boolean) {
    UP(KeyEvent.KEYCODE_DPAD_UP, true),
    DOWN(KeyEvent.KEYCODE_DPAD_DOWN, true),
    LEFT(KeyEvent.KEYCODE_DPAD_LEFT, true),
    RIGHT(KeyEvent.KEYCODE_DPAD_RIGHT, true),
    HOME(KeyEvent.KEYCODE_MOVE_HOME, false),
    END(KeyEvent.KEYCODE_MOVE_END, false),
    SELECT(0, false),
    SELECT_ALL(0, false),
    CUT(0, false),
    COPY(0, false),
    PASTE(0, false),
    BACKSPACE(0, true),
    ABC(0, false);

    /** A button that moves the cursor (and extends the selection while Select is on). */
    val isMove: Boolean get() = keyCode != 0

    /** A button that works on the text (not the cursor): Select all, Cut, Copy, Paste. */
    val isAction: Boolean get() = this == SELECT_ALL || this == CUT || this == COPY || this == PASTE
}

object EditKeys {
    /** The meta state of a cursor key press: Shift while the Select toggle is on, so the move grows the selection like Shift + arrow on a hardware keyboard. */
    fun meta(select: Boolean): Int = if (select) KeyEvent.META_SHIFT_ON or KeyEvent.META_SHIFT_LEFT_ON else 0
}

/** The hold-to-repeat rhythm of the arrows and Backspace: a pause, then steady steps that speed up the longer the button is held. */
object EditRepeat {
    const val FIRST_MS = 380L

    /** Milliseconds to wait before the next repeat, when [done] repeats have already happened (0 = the first one after the first press). */
    fun delay(done: Int): Long = when {
        done <= 0 -> FIRST_MS
        done < 8 -> 90L
        done < 24 -> 60L
        else -> 38L
    }
}
