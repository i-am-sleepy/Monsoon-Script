package com.monsoonscript.keyboard.vault

import android.app.AlertDialog
import android.content.Context
import android.content.Intent
import android.os.Bundle
import android.text.format.DateFormat
import android.widget.LinearLayout
import android.widget.Toast
import com.monsoonscript.keyboard.R
import com.monsoonscript.vault.EntryDetail
import com.monsoonscript.vault.HistoryItem
import java.util.Date

/**
 * The older versions of one entry (E1.24, D106). A KeePass entry keeps a copy of itself each time a change is saved. This screen lists them (newest first), shows
 * one read only (the password masked until the owner taps "Show password", masked again when the screen is left) and can make one the entry's current version:
 * what the entry is now goes into the history first, so a restore can be undone by restoring again.
 */
internal class EntryHistoryActivity : VaultBaseActivity() {
    private lateinit var entryId: String
    private var versions: List<HistoryItem>? = null
    private var open: HistoryItem? = null
    private var detail: EntryDetail? = null
    private var shownPassword: String? = null

    override fun onCreate(savedInstanceState: Bundle?) {
        super.onCreate(savedInstanceState)
        entryId = intent.getStringExtra(EXTRA_ID) ?: run { finish(); return }
        open = null
    }

    override fun onStart() {
        super.onStart()
        loadList()
    }

    override fun onPause() {
        shownPassword = null // nothing revealed is left on screen when the owner comes back
        super.onPause()
    }

    @Deprecated("Deprecated in Java")
    override fun onBackPressed() {
        if (open != null) showList() else super.onBackPressed()
    }

    private fun loadList() {
        call({ it.history(entryId) }, fail = { e ->
            report(e)
            if (!VaultHub.isLocked(e)) finish()
        }) { list ->
            versions = list
            if (open == null) showList()
        }
    }

    private fun title(item: HistoryItem): String = DateFormat.getMediumDateFormat(this).format(Date(item.modified)) + "  " + DateFormat.getTimeFormat(this).format(Date(item.modified))

    private fun showList() {
        open = null
        detail = null
        shownPassword = null
        val list = versions ?: emptyList()
        val page = ui.page(getString(R.string.vault_history_title), onBack = { finish() })
        with(ui) {
            val c = page.content
            if (list.isEmpty()) {
                c.add(note(getString(R.string.vault_history_empty)))
            } else {
                list.forEach { v ->
                    val summary = listOf(v.title, v.username).filter { it.isNotEmpty() }.joinToString("  ·  ")
                    c.add(buttonRow(title(v), summary.ifEmpty { null }) { showVersion(v) })
                }
                c.add(note(getString(R.string.vault_history_note)))
            }
        }
        setContentView(page.root)
    }

    private fun showVersion(v: HistoryItem) {
        call({ it.historyEntry(entryId, v.index) }) { d ->
            open = v
            detail = d
            shownPassword = null
            buildVersion(v, d)
        }
    }

    private fun buildVersion(v: HistoryItem, d: EntryDetail) {
        val page = ui.page(title(v), onBack = { showList() })
        with(ui) {
            val c = page.content
            fill(c, d)
            c.add(gap(8))
            c.add(padded(filledButton(getString(R.string.vault_history_restore)) { confirmRestore(v) }, 20, 6))
        }
        setContentView(page.root)
    }

    private fun fill(c: LinearLayout, d: EntryDetail) {
        with(ui) {
            if (d.summary.title.isNotEmpty()) c.add(infoRow(getString(R.string.vault_title_hint), d.summary.title))
            if (d.summary.username.isNotEmpty()) c.add(infoRow(getString(R.string.vault_username), d.summary.username))
            if (d.summary.hasPassword) {
                val shown = shownPassword
                c.add(buttonRow(getString(R.string.vault_password), if (shown == null) MASK else shown) { togglePassword() })
                c.add(note(getString(if (shown == null) R.string.vault_history_show else R.string.vault_history_hide)))
            }
            if (d.summary.url.isNotEmpty()) c.add(infoRow(getString(R.string.vault_url), d.summary.url))
            for (f in d.fields) {
                val value = f.value
                if (f.protect || value == null) c.add(infoRow(f.name, MASK)) else if (value.isNotEmpty()) c.add(infoRow(f.name, value))
            }
            if (d.notes.isNotEmpty()) c.add(infoRow(getString(R.string.vault_notes), d.notes))
        }
    }

    /** Shows the old password (fetched only now) or hides it again. */
    private fun togglePassword() {
        val v = open ?: return
        val d = detail ?: return
        if (shownPassword != null) {
            shownPassword = null
            buildVersion(v, d)
            return
        }
        call({ api ->
            val chars = api.historyPassword(entryId, v.index)
            try {
                String(chars)
            } finally {
                chars.fill('\u0000')
            }
        }) { text ->
            shownPassword = text
            buildVersion(v, d)
        }
    }

    private fun confirmRestore(v: HistoryItem) {
        val dialog = AlertDialog.Builder(this)
            .setTitle(R.string.vault_history_restore_title)
            .setMessage(R.string.vault_history_restore_text)
            .setPositiveButton(R.string.vault_history_restore) { _, _ ->
                change(R.string.vault_saving, { it.restoreVersion(entryId, v.index) }) {
                    Toast.makeText(this, R.string.vault_history_restored, Toast.LENGTH_SHORT).show()
                    finish() // the entry screen behind reloads in onStart
                }
            }
            .setNegativeButton(android.R.string.cancel, null)
            .show()
        ui.styleDialog(dialog)
    }

    companion object {
        private const val EXTRA_ID = "id"
        private const val MASK = "••••••••"

        fun intent(context: Context, entryId: String): Intent = Intent(context, EntryHistoryActivity::class.java).putExtra(EXTRA_ID, entryId)
    }
}
