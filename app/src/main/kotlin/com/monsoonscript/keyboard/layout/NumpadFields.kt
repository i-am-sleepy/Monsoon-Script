package com.monsoonscript.keyboard.layout

import android.text.InputType

/** Which numpad page a field gets by itself (L15, D124); [NONE] = the usual letters. Pure, so it can be tested. */
object NumpadFields {
    const val NONE = -1

    fun pageFor(inputType: Int): Int = when (inputType and InputType.TYPE_MASK_CLASS) {
        InputType.TYPE_CLASS_NUMBER -> Layouts.PAGE_NUMPAD // numbers, decimals, signed numbers and PINs (number password)
        InputType.TYPE_CLASS_PHONE -> Layouts.PAGE_NUMPAD_PHONE
        InputType.TYPE_CLASS_DATETIME -> Layouts.PAGE_NUMPAD_DATE // dates, times, both
        else -> NONE
    }
}
