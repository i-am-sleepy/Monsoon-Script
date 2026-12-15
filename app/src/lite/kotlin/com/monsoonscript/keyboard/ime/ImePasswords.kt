package com.monsoonscript.keyboard.ime

import android.os.Bundle
import android.view.View
import android.view.inputmethod.EditorInfo
import android.view.inputmethod.InlineSuggestionsRequest
import android.view.inputmethod.InlineSuggestionsResponse
import com.monsoonscript.keyboard.view.KeyboardView

/** The lite app has no password manager (E5, D133): every call does nothing. */
@Suppress("UNUSED_PARAMETER")
internal class ImePasswords(ime: MonsoonIme) : PasswordPart {
    override fun attach() {}
    override fun detach() {}
    override fun forgetViews() {}
    override fun wrapInputView(column: View, keyboard: KeyboardView): View = column
    override fun inlineRequest(uiExtras: Bundle): InlineSuggestionsRequest? = null
    override fun inlineResponse(response: InlineSuggestionsResponse): Boolean = false
    override fun typed() {}
    override fun onField(info: EditorInfo?) {}
    override fun onNewField() {}
    override fun onFinishInputView() {}
    override fun onFinishInput() {}
    override fun onTrimMemory(level: Int) {}
    override fun returnAllowed(): Boolean = true
    override fun forgetReturn() {}
    override fun handleReturn(): Boolean = false
    override val learnBlocked: Boolean get() = false
    override fun queryLimit(panel: View?): Int? = null
    override fun show() {}
    override fun close() {}
}
