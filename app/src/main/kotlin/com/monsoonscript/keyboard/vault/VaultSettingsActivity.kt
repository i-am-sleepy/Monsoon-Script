package com.monsoonscript.keyboard.vault

import android.app.AlertDialog
import android.content.Intent
import android.content.res.ColorStateList
import android.os.Bundle
import android.view.View
import android.widget.Switch
import android.widget.TextView
import android.widget.Toast
import com.monsoonscript.keyboard.R
import com.monsoonscript.keyboard.autofill.AutofillSetup
import com.monsoonscript.keyboard.passkey.PasskeySetup
import com.monsoonscript.vault.VaultInfo

/**
 * The vault's settings (E1.13): how long it stays unlocked (D38), the fingerprint switch (E1.15), facts about the open vault, the Backups screen (E1.16),
 * locking it and choosing another one.
 */
internal class VaultSettingsActivity : VaultBaseActivity() {
    override val needsUnlocked: Boolean get() = false
    private var info: VaultInfo? = null

    override fun onCreate(savedInstanceState: Bundle?) {
        super.onCreate(savedInstanceState)
        render()
    }

    override fun onStart() {
        super.onStart()
        call({ it.info() }, fail = { }) { i ->
            info = i
            render()
        }
    }

    private fun render() {
        val page = ui.page(getString(R.string.vault_settings), onBack = { finish() })
        with(ui) {
            val c = page.content
            c.add(header(getString(R.string.vault_security)))
            c.add(choiceRow(getString(R.string.vault_lock_after), "autolock",
                VaultPrefs.AUTO_LOCK_MINUTES.map { resources.getQuantityString(R.plurals.vault_minutes, it.toInt(), it.toInt()) }, VaultPrefs.DEFAULT_AUTO_LOCK))
            c.add(note(getString(R.string.vault_lock_after_note)))
            val store = FingerprintStore(this@VaultSettingsActivity)
            if (store.availability() == FingerprintStore.Availability.UNSUPPORTED) {
                c.add(note(getString(R.string.fp_setting_no_sensor)))
            } else {
                c.add(fingerprintRow(store))
                c.add(note(getString(R.string.fp_setting_note)))
            }
            c.add(header(getString(R.string.autofill_setting_header)))
            if (AutofillSetup.supported(this@VaultSettingsActivity)) {
                c.add(autofillRow())
                c.add(note(getString(R.string.autofill_setting_note)))
                c.add(choiceRow(getString(R.string.autofill_save_setting), VaultPrefs.SAVE_KEY, listOf(getString(R.string.autofill_save_screen), getString(R.string.autofill_save_at_once)), 0))
                c.add(note(getString(R.string.autofill_save_note)))
            } else {
                c.add(note(getString(R.string.autofill_setting_unsupported)))
            }
            c.add(header(getString(R.string.passkey_setting_header)))
            if (PasskeySetup.supported()) {
                c.add(passkeyRow())
                c.add(note(getString(R.string.passkey_setting_note)))
            } else {
                c.add(note(getString(R.string.passkey_setting_unsupported)))
            }
            c.add(header(getString(R.string.vault_this_vault)))
            c.add(infoRow(getString(R.string.vault_file), prefs.fileName.ifEmpty { "-" }))
            info?.let { i ->
                c.add(infoRow(getString(R.string.vault_entries), i.entryCount.toString()))
                c.add(infoRow(getString(R.string.vault_encryption), i.cipher))
                c.add(infoRow(getString(R.string.vault_format), "KDBX ${i.formatVersion}"))
            }
            if (!prefs.writable) c.add(note(getString(R.string.vault_read_only_note)))
            c.add(gap(12))
            c.add(buttonRow(getString(R.string.vault_backups_title), getString(R.string.vault_backups_row_summary)) {
                startActivity(Intent(this@VaultSettingsActivity, VaultBackupsActivity::class.java))
            })
            c.add(buttonRow(getString(R.string.check_title), getString(R.string.check_row_summary)) {
                startActivity(Intent(this@VaultSettingsActivity, VaultCheckActivity::class.java))
            })
            if (prefs.writable) {
                c.add(buttonRow(getString(R.string.import_title), getString(R.string.import_row_summary)) {
                    startActivity(Intent(this@VaultSettingsActivity, VaultImportActivity::class.java))
                })
            }
            c.add(buttonRow(getString(R.string.vault_lock_now), null) { lockNow() })
            c.add(header(getString(R.string.vaults_header)))
            val book = prefs.book
            for (v in book.all) {
                val isCurrent = v.file == book.current?.file
                val row = buttonRow(v.name.ifEmpty { getString(R.string.vault_title) }, getString(if (isCurrent) R.string.vaults_current else R.string.vaults_tap_switch)) {
                    if (isCurrent) lockNow() else VaultSwitcher.switchTo(prefs, v.file, ::lockThen) { finish() } // the page behind shows the unlock page of the new vault
                }
                row.setOnLongClickListener {
                    VaultSwitcher.confirmRemove(this@VaultSettingsActivity, ui, prefs, v, ::lockThen) { if (prefs.hasVault) render() else finish() }
                    true
                }
                c.add(row)
            }
            c.add(buttonRow(getString(R.string.vaults_add), getString(R.string.vaults_add_summary)) { VaultSwitcher.addAnother(prefs, ::lockThen) { finish() } }) // the page behind shows Create / Open
            c.add(note(getString(R.string.vaults_note)))
        }
        setContentView(page.root)
    }

    /**
     * "Unlock with fingerprint" (D91): turning it on only says "finish at the next master password unlock" (the password is not kept anywhere to set it up right
     * now); turning it off throws the key and the stored password away at once. Looks like the other switch rows.
     */
    private fun fingerprintRow(store: FingerprintStore): View {
        val ready = store.availability() == FingerprintStore.Availability.READY
        fun summary(): String = when {
            !ready -> getString(R.string.fp_setting_not_enrolled)
            !prefs.fingerprintOn -> getString(R.string.fp_setting_off)
            store.armed -> getString(R.string.fp_setting_on)
            else -> getString(R.string.fp_setting_pending)
        }
        val labels = ui.texts(getString(R.string.fp_setting_title), summary())
        val summaryView = labels.getChildAt(1) as TextView
        val sw = Switch(this)
        var quiet = true
        sw.isChecked = prefs.fingerprintOn && ready
        val states = arrayOf(intArrayOf(android.R.attr.state_checked), intArrayOf())
        sw.thumbTintList = ColorStateList(states, intArrayOf(ui.colors.accent, ui.colors.muted))
        sw.trackTintList = ColorStateList(states, intArrayOf(ui.colors.accent, ui.colors.muted))
        sw.setOnCheckedChangeListener { _, on ->
            if (quiet) return@setOnCheckedChangeListener
            if (on && !ready) {
                quiet = true
                sw.isChecked = false
                quiet = false
                Toast.makeText(this, R.string.fp_setting_not_enrolled, Toast.LENGTH_LONG).show()
                return@setOnCheckedChangeListener
            }
            prefs.fingerprintOn = on
            summaryView.text = summary()
        }
        quiet = false
        return ui.row().apply {
            addView(labels, ui.weighted())
            addView(sw)
            setOnClickListener { sw.toggle() }
        }
    }

    private var autofillSummary: TextView? = null

    private fun autofillText(): String = getString(if (AutofillSetup.isOn(this)) R.string.autofill_setting_on else R.string.autofill_setting_off)

    /** "Autofill in other apps" (E1.19.3): shows whether Android uses the vault as its autofill service; a tap opens Android's own question to turn it on. */
    private fun autofillRow(): View {
        val labels = ui.texts(getString(R.string.autofill_setting_title), autofillText())
        autofillSummary = labels.getChildAt(1) as TextView
        return ui.row().apply {
            addView(labels, ui.weighted())
            addView(ui.chevron())
            setOnClickListener { AutofillSetup.request(this@VaultSettingsActivity, REQ_AUTOFILL) }
        }
    }

    /** "Passkeys in other apps and websites" (E1.30.5): a tap opens Android's passkey settings, where the owner picks the vault (Android does not tell an app whether it is picked). */
    private fun passkeyRow(): View {
        val labels = ui.texts(getString(R.string.passkey_setting_title), getString(R.string.passkey_setting_summary))
        return ui.row().apply {
            addView(labels, ui.weighted())
            addView(ui.chevron())
            setOnClickListener { PasskeySetup.open(this@VaultSettingsActivity) }
        }
    }

    override fun onResume() {
        super.onResume()
        autofillSummary?.text = autofillText() // the owner may just have come back from Android's question
    }

    private companion object {
        const val REQ_AUTOFILL = 1
    }

    override fun onLocked() {
        finish() // the list behind this page shows the unlock page
    }

    override fun onPause() {
        vault.async({ it.setAutoLock(prefs.autoLockMs) }) { } // the new idle time applies to the open vault right away
        super.onPause()
    }
}
