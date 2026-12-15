package com.monsoonscript.keyboard.ime

import android.annotation.TargetApi
import android.content.Intent
import android.graphics.Color
import android.os.Build
import android.os.Bundle
import android.os.SystemClock
import android.text.InputType
import android.view.Gravity
import android.view.View
import android.view.ViewGroup
import android.view.inputmethod.EditorInfo
import android.view.inputmethod.InlineSuggestionsRequest
import android.view.inputmethod.InlineSuggestionsResponse
import android.widget.FrameLayout
import android.widget.LinearLayout
import com.monsoonscript.keyboard.autofill.InlineStrip
import com.monsoonscript.keyboard.autofill.InlineStripHost
import com.monsoonscript.keyboard.autofill.PendingSave
import com.monsoonscript.keyboard.autofill.SaveHandoff
import com.monsoonscript.keyboard.autofill.SaveRules
import com.monsoonscript.keyboard.vault.Browsers
import com.monsoonscript.keyboard.vault.EntryEditActivity
import com.monsoonscript.keyboard.vault.GeneratorDialog
import com.monsoonscript.keyboard.vault.VaultHub
import com.monsoonscript.keyboard.vault.VaultMainActivity
import com.monsoonscript.keyboard.vault.VaultPickerModel
import com.monsoonscript.keyboard.vault.VaultPrefs
import com.monsoonscript.keyboard.vault.VaultUnlockActivity
import com.monsoonscript.keyboard.view.KeyboardView
import com.monsoonscript.keyboard.view.VaultPanelView
import com.monsoonscript.keyboard.voice.CrashLog

/**
 * The password manager inside the keyboard service (E1.14, E1.21; moved out of MonsoonIme for the flavors, E5): the picker behind the strip's
 * key icon (D27 / D29 / D87), the way back after the see-through unlock card, and the Autofill chips in the strip (D102). What it types never
 * reaches the learning (D42).
 */
internal class ImePasswords(private val ime: MonsoonIme) : PasswordPart {

    private var vaultPanel: VaultPanelView? = null
    private var vaultModel: VaultPickerModel? = null
    private var vaultPrefsCache: VaultPrefs? = null
    private var vaultPackage = "" // the app whose field has the keyboard (EditorInfo.packageName), for "This app"
    private var openVaultAfterUnlock = 0L // uptime of the "Unlock" tap that opened the see-through unlock card, 0 = none
    private var vaultAfterUnlock = false // the unlock that just ended was the picker's (not the clipboard's)
    private var vaultCardUp = false // the see-through unlock card is on screen (from the "Unlock" tap until it has gone)
    private var vaultReturnPackage = "" // the app the picker was opened in: only a field of that app gets the keyboard / picker back after the card
    private var vaultLearnBlock = false // something from the vault was typed into this field: nothing typed after it is learned until the field is gone

    /** The bar over the strip that hosts the Autofill chips; null below Android 11 (the dropdown menu is used there). */
    private var inlineBar: InlineStripHost? = null

    override val learnBlocked: Boolean get() = vaultLearnBlock

    override fun attach() {
        VaultHub.onUnlockFinished = { ok -> vaultUnlockFinished(ok) }
    }

    override fun detach() {
        VaultHub.onUnlockFinished = null
    }

    override fun forgetViews() {
        vaultPanel = null
        vaultModel = null
    }

    // ---- E1.21 (D102): Autofill chips in the strip, Android 11+. The vault's Autofill service answers; this only asks and hosts what comes back (autofill/InlineStrip.kt).

    /** E1.21: Android 11+ Autofill chips sit in a bar over the strip, so the input view is a frame that holds the keyboard column and that bar. */
    override fun wrapInputView(column: View, keyboard: KeyboardView): View {
        inlineBar = null
        if (Build.VERSION.SDK_INT < 30) return column
        val frame = FrameLayout(ime)
        frame.addView(column, FrameLayout.LayoutParams(ViewGroup.LayoutParams.MATCH_PARENT, ViewGroup.LayoutParams.WRAP_CONTENT))
        val bar = InlineStripHost(ime) { (ime.keyboard?.palette?.bg ?: Color.BLACK) to (ime.keyboard?.palette?.textMuted ?: Color.GRAY) }
        frame.addView(bar, FrameLayout.LayoutParams(ViewGroup.LayoutParams.MATCH_PARENT, keyboard.stripHeightPx(), Gravity.TOP))
        inlineBar = bar
        return frame
    }

    @TargetApi(Build.VERSION_CODES.R)
    override fun inlineRequest(uiExtras: Bundle): InlineSuggestionsRequest? {
        val kb = ime.keyboard ?: return null
        if (!VaultPrefs(ime).hasVault) return null // nothing of ours to suggest; another Autofill service may still use the dropdown
        return try {
            InlineStrip.request(ime, uiExtras, kb.stripHeightPx())
        } catch (_: RuntimeException) {
            null // never let Autofill break typing: the dropdown stays
        }
    }

    @TargetApi(Build.VERSION_CODES.R)
    override fun inlineResponse(response: InlineSuggestionsResponse): Boolean {
        val bar = inlineBar ?: return false
        if (ime.panelSearch || ime.shownPanel != null) return false // the strip is not on screen: Android falls back to its dropdown
        return try {
            bar.show(response.inlineSuggestions)
            true
        } catch (_: RuntimeException) {
            bar.clear()
            false
        }
    }

    override fun typed() {
        if (Build.VERSION.SDK_INT >= 30) inlineBar?.let { if (it.showing) it.dismiss() }
    }

    // ---- the field and the keyboard's life

    override fun onField(info: EditorInfo?) {
        vaultPackage = info?.packageName ?: ""
    }

    override fun onNewField() {
        if (Build.VERSION.SDK_INT >= 30) inlineBar?.reset() // may show Autofill chips again
    }

    override fun onFinishInputView() {
        if (Build.VERSION.SDK_INT >= 30) inlineBar?.clear()
    }

    override fun onFinishInput() {
        vaultLearnBlock = false // the field the vault typed into is gone
    }

    override fun onTrimMemory(level: Int) {
        if (vaultCardUp) CrashLog.note(ime, "memory warning (trim level $level) while the vault unlock card is up")
    }

    // ---- the way back after an unlock prompt

    /** True when a real field of the app the picker was opened in has the keyboard again and the unlock card is gone (E1.14: never for the card's own field or another app). */
    private fun vaultEditorIsBack(info: EditorInfo? = ime.currentInputEditorInfo): Boolean =
        !vaultCardUp && ime.currentInputStarted && info != null && info.inputType != InputType.TYPE_NULL && info.packageName == vaultReturnPackage

    override fun returnAllowed(): Boolean = !vaultAfterUnlock || vaultEditorIsBack()

    override fun forgetReturn() {
        vaultAfterUnlock = false
    }

    override fun handleReturn(): Boolean {
        if (!vaultAfterUnlock) return false
        // the picker's unlock card: unlocked = the picker opens again; cancelled = the keys stay (the owner closed it on purpose)
        if (!ime.unlockOk || !vaultEditorIsBack()) return true
        vaultAfterUnlock = false // used up: later fields start on the keys
        ime.unlockEndedAt = 0L
        ime.mainHandler.post { if (ime.shownPanel?.visibility != View.VISIBLE && vaultEditorIsBack()) show() }
        return true
    }

    /** The unlock card ended ([VaultHub.onUnlockFinished]). Like the clipboard prompt: the keyboard and the picker come back by themselves. */
    private fun vaultUnlockFinished(ok: Boolean) {
        val pressed = openVaultAfterUnlock
        openVaultAfterUnlock = 0L
        vaultCardUp = false
        CrashLog.note(ime, "vault unlock card: ended ok=$ok after ${SystemClock.uptimeMillis() - pressed} ms")
        if (pressed == 0L || SystemClock.uptimeMillis() - pressed >= UNLOCK_OPEN_MS) return // not ours, or too long ago
        vaultAfterUnlock = true
        ime.unlockEndedAt = SystemClock.uptimeMillis()
        ime.unlockOk = ok
        ime.unlockRetries = 0
        // The card is gone now. The app's field usually starts again by itself a moment later (onStartInput / onStartInputView carry on from there); if it is already back, carry on now.
        if (vaultEditorIsBack()) {
            if (ime.isInputViewShown) ime.openPanelAfterUnlock() else ime.showKeyboardAfterUnlock()
        }
    }

    // ---- the picker (E1.14)

    private fun vaultPrefs(): VaultPrefs = vaultPrefsCache ?: VaultPrefs(ime).also { vaultPrefsCache = it }

    /** Every vault call goes to the vault process on the client's own worker thread; the answers come back on the main thread. */
    private val vaultBackend = object : VaultPickerModel.Backend {
        private fun client() = VaultHub.client(ime)
        override fun status(done: (Result<com.monsoonscript.vault.VaultStatus>) -> Unit) = client().async({ it.status() }, done)
        override fun info(done: (Result<com.monsoonscript.vault.VaultInfo>) -> Unit) = client().async({ it.info() }, done)
        override fun forApp(packageName: String, done: (Result<List<com.monsoonscript.vault.EntrySummary>>) -> Unit) = client().async({ it.forApp(packageName) }, done)
        override fun summaries(ids: List<String>, done: (Result<List<com.monsoonscript.vault.EntrySummary>>) -> Unit) = client().async({ it.summaries(ids) }, done)
        override fun list(groupId: String?, done: (Result<com.monsoonscript.vault.GroupListing>) -> Unit) = client().async({ it.list(groupId) }, done)
        override fun search(query: String, done: (Result<List<com.monsoonscript.vault.EntrySummary>>) -> Unit) = client().async({ it.search(query) }, done)
        override fun password(id: String, done: (Result<CharArray>) -> Unit) = client().async({ it.password(id) }, done)
        override fun otpCode(id: String, done: (Result<com.monsoonscript.vault.OtpCode?>) -> Unit) = client().async({ it.otpCode(id) }, done)
        override fun addLogin(login: VaultPickerModel.NewLogin, done: (Result<com.monsoonscript.vault.Change>) -> Unit) {
            // A website is found again by its address; an app by the custom field KeePassDX writes for it (D32). The keyboard cannot see a site, so only the app is tied.
            val draft = com.monsoonscript.vault.EntryDraft(
                id = null,
                groupId = login.groupId,
                title = login.title,
                username = login.username,
                password = login.password,
                url = "",
                notes = "",
                fields = login.appPackage?.let { listOf(com.monsoonscript.vault.FieldItem(SaveRules.APP_FIELD, it, false)) } ?: emptyList(),
            )
            client().async({ it.saveEntry(draft) }, done)
        }
    }

    private val vaultHost = object : VaultPickerModel.Host {
        override val vaultConfigured: Boolean get() = vaultPrefs().hasVault
        override fun fieldIsPassword(): Boolean = ime.fieldIsPassword
        override fun typeText(text: String) = typeFromVault(text)
        override fun typePassword(chars: CharArray) = typeFromVault(java.nio.CharBuffer.wrap(chars))
        override fun recentIds(): List<String> = vaultPrefs().recentIds
        override fun noteUsed(id: String) {
            val prefs = vaultPrefs()
            prefs.recentIds = VaultPickerModel.pushRecent(prefs.recentIds, id)
        }

        override fun describe(e: Throwable): String = VaultHub.message(ime, e)
        override fun changed() {
            vaultPanel?.onModelChanged()
        }

        override fun closePicker() {
            close()
            ime.refreshAutoCaps()
            ime.dropSuggestions() // no suggestions made from what the vault just typed
        }

        override fun after(delayMs: Long, block: () -> Unit) {
            ime.mainHandler.postDelayed(block, delayMs) // the model drops it when the panel or entry changed meanwhile
        }

        override fun suggestedTitle(): String {
            val pkg = vaultPackage
            if (pkg.isBlank() || Browsers.isBrowser(pkg) || pkg == ime.packageName) return ""
            return try {
                ime.packageManager.getApplicationLabel(ime.packageManager.getApplicationInfo(pkg, 0)).toString()
            } catch (_: Exception) {
                "" // Android may hide the app from the keyboard: the owner types the title
            }
        }

        override fun appToTie(): String? = Browsers.tiePackage(vaultPackage, ime.packageName)

        override fun generatePassword(): String = GeneratorDialog.generateSaved(ime)

        override fun openAddScreen(login: VaultPickerModel.NewLogin) {
            val token = SaveHandoff.put(PendingSave(login.appPackage.orEmpty(), null, login.username, login.password, login.title, login.groupId))
            ime.launch(EntryEditActivity.intentFromKeyboard(ime, login.groupId, token))
        }
    }

    private val vaultListener = object : VaultPanelView.Listener {
        override fun onBackspace() = ime.onBackspace()

        override fun onClose() {
            close()
            ime.refreshAutoCaps()
            ime.resyncAndPredict()
        }

        override fun onSearchTap() = ime.startSearchTyping()

        override fun onSearchBack() = ime.endSearchTyping(clear = true)

        override fun onSearchClear() = ime.clearSearch()

        override fun onUnlock() {
            if (vaultCardUp && SystemClock.uptimeMillis() - openVaultAfterUnlock < UNLOCK_OPEN_MS) return // already asking
            vaultCardUp = true
            vaultReturnPackage = vaultPackage
            vaultAfterUnlock = false
            openVaultAfterUnlock = SystemClock.uptimeMillis()
            ime.unlockEndedAt = 0L
            CrashLog.note(ime, "vault unlock card: started from $vaultPackage")
            ime.launch(Intent(ime, VaultUnlockActivity::class.java))
        }

        override fun onOpenApp() = ime.launch(Intent(ime, VaultMainActivity::class.java))

        override fun onLockNow() {
            VaultHub.client(ime).async({ it.lock() }) { vaultPanel?.open(vaultPackage) }
        }

        override fun onFormFlush() {
            if (ime.panelSearch) ime.flushSearchComposing() // the word in progress goes into the box that had the keys
        }

        override fun onFormEdit(text: String) {
            ime.composer?.clear()
            ime.searchBuf.setLength(0)
            ime.searchBuf.append(text) // the buffer holds the box's text before the keys come up, so nothing stale reaches the panel
            if (!ime.panelSearch) ime.startSearchTyping() else ime.updateSearchQuery()
        }

        override fun onRetry() {
            vaultPanel?.open(vaultPackage)
        }
    }

    /**
     * Text from the vault goes into the editor in one commit. It is not typed text: the word tracker forgets what it knew, and until the field is gone nothing typed
     * is learned any more (D42: a user name or password must never end up in the word lists, however a later re-reading of the field would see it).
     */
    private fun typeFromVault(text: CharSequence) {
        val ic = ime.currentInputConnection ?: return
        ic.commitText(text, 1)
        ime.lastEditAt = SystemClock.uptimeMillis()
        vaultLearnBlock = true
        ime.tracker.reset(null)
        ime.triggerRun.clear()
    }

    override fun queryLimit(panel: View?): Int? =
        if (vaultModel?.adding == true && panel === vaultPanel) FORM_TEXT_LIMIT else null // the add form's password may be long

    private fun ensureVaultPanel(): VaultPanelView? {
        vaultPanel?.let { return it }
        val r = ime.root ?: return null
        val kb = ime.keyboard ?: return null
        val model = VaultPickerModel(vaultBackend, vaultHost)
        val p = VaultPanelView(ime, kb.palette, model)
        p.listener = vaultListener
        p.visibility = View.GONE
        r.addView(p, 0, LinearLayout.LayoutParams(ViewGroup.LayoutParams.MATCH_PARENT, kb.desiredHeight()))
        vaultModel = model
        vaultPanel = p
        return p
    }

    /** The picker replaces the keys, at the same height so the window does not jump. */
    override fun show() {
        val kb = ime.keyboard ?: return
        val panel = ensureVaultPanel() ?: return
        ime.closeEmoji()
        ime.closeClipboard()
        ime.closeVoicePanel()
        kb.cancelAll()
        ime.panelSearch = false
        ime.searchBuf.setLength(0)
        ime.composer?.clear()
        ime.dropSuggestions()
        panel.setSearching(false)
        panel.setPalette(kb.palette)
        kb.setStripVisible(true)
        kb.visibility = View.GONE
        ime.shownPanel = panel
        ime.setPanelHeight(kb.desiredHeight())
        panel.visibility = View.VISIBLE
        panel.open(vaultPackage)
    }

    /** Back to the keys (ABC key, a password was typed, new field, keyboard hidden). Safe to call when the picker was never shown. */
    override fun close() {
        val panel = vaultPanel ?: return
        if (panel.visibility != View.VISIBLE) return
        if (ime.panelSearch) ime.composer?.clear()
        ime.panelSearch = false
        ime.searchBuf.setLength(0)
        panel.close()
        panel.setSearching(false)
        panel.visibility = View.GONE
        if (ime.shownPanel === panel) ime.shownPanel = null
        val kb = ime.keyboard ?: return
        kb.setStripVisible(true)
        kb.visibility = View.VISIBLE
    }

    private companion object {
        const val FORM_TEXT_LIMIT = 128
    }
}
