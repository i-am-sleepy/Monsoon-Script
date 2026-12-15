package com.monsoonscript.keyboard.ime

import android.os.Bundle
import android.view.View
import android.view.inputmethod.EditorInfo
import android.view.inputmethod.InlineSuggestionsRequest
import android.view.inputmethod.InlineSuggestionsResponse
import com.monsoonscript.keyboard.view.KeyboardView

/**
 * Everything the password manager does inside the keyboard service (E5): the picker panel, the unlock card's way back, and the Autofill
 * chips over the strip. Each flavor has its own `ImePasswords` that implements this: the full one in app/src/full, a do-nothing one in
 * app/src/lite (the lite app has no password manager). The keyboard service talks to it only through these calls.
 */
internal interface PasswordPart {
    /** The keyboard service started / is going away. */
    fun attach()
    fun detach()

    /** The input view is being built again: views of the old one are gone. */
    fun forgetViews()

    /** Wraps the keyboard [column] for what is drawn over the strip (Autofill chips); returns [column] itself when there is nothing. */
    fun wrapInputView(column: View, keyboard: KeyboardView): View

    fun inlineRequest(uiExtras: Bundle): InlineSuggestionsRequest?
    fun inlineResponse(response: InlineSuggestionsResponse): Boolean

    /** The owner typed: Autofill chips make way. */
    fun typed()

    /** A field was started. */
    fun onField(info: EditorInfo?)

    /** A NEW field (not a restart of the same one): chips may show again. */
    fun onNewField()

    fun onFinishInputView()
    fun onFinishInput()
    fun onTrimMemory(level: Int)

    /** May the keyboard come back by itself after an unlock prompt? False only while the picker waits for its own app's field. */
    fun returnAllowed(): Boolean

    /** The unlock prompt is somebody else's now (the clipboard's): the picker no longer wants to come back. */
    fun forgetReturn()

    /** The keyboard is back after a prompt: true when the return belongs to the picker (handled, or still waiting). */
    fun handleReturn(): Boolean

    /** True while something from the vault was typed into this field: nothing typed after it is learned. */
    val learnBlocked: Boolean

    /** The longest text the panel's own input may hold, or null when [panel] is not the picker's form. */
    fun queryLimit(panel: View?): Int?

    /** The key icon: the picker replaces the keys. */
    fun show()

    /** Back to the keys. Safe when the picker was never shown. */
    fun close()
}
