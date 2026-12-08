package com.monsoonscript.keyboard.layout

import android.text.InputType

/** Which numpad page a field gets by itself (L15, D124); [NONE] = the usual letters. Pure, so it can be tested. */
object NumpadFields {
    const val NONE = -1

    fun pageFor(inputType: Int): Int = when (inputType and InputType.TYPE_MASK_CLASS) {
        InputType.TYPE_CLASS_NUMBER -> numberPage(inputType) // numbers, decimals, signed numbers and PINs (number password)
        InputType.TYPE_CLASS_PHONE -> Layouts.PAGE_NUMPAD_PHONE
        InputType.TYPE_CLASS_DATETIME -> Layouts.PAGE_NUMPAD_DATE // dates, times, both
        else -> NONE
    }

    /**
     * A number field only takes a minus when it is "signed" and a point when it is "decimal" (L20, D129), so the numpad shows just the keys that will be accepted:
     * neither flag (age, quantity, PIN) = digits only; both = the full number numpad.
     */
    fun numberPage(inputType: Int): Int {
        val signed = inputType and InputType.TYPE_NUMBER_FLAG_SIGNED != 0
        val decimal = inputType and InputType.TYPE_NUMBER_FLAG_DECIMAL != 0
        return when {
            signed && decimal -> Layouts.PAGE_NUMPAD
            signed -> Layouts.PAGE_NUMPAD_SIGNED
            decimal -> Layouts.PAGE_NUMPAD_DECIMAL
            else -> Layouts.PAGE_NUMPAD_WHOLE
        }
    }
}
