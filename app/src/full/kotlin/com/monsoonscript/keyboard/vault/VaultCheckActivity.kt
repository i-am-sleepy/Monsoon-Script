package com.monsoonscript.keyboard.vault

import android.app.AlertDialog
import android.os.Bundle
import android.widget.LinearLayout
import android.widget.Toast
import com.monsoonscript.keyboard.R
import com.monsoonscript.vault.CheckGroup
import com.monsoonscript.vault.CheckKind
import com.monsoonscript.vault.CheckReport
import com.monsoonscript.vault.EntrySummary

/**
 * "Find and clean up" (E1.28, D106): copies of the same login, one login saved with different passwords, one password used on several sites. The vault process
 * does the looking (it compares password fingerprints, so no password reaches this screen); everything stays on the phone. The one action is "Move extra copies
 * to the recycle bin" for exact copies (same login, same password; the newest stays, a restore from the bin is always possible). Different passwords for one
 * login and reused passwords are only listed: opening a row shows the entry, and the owner decides.
 */
internal class VaultCheckActivity : VaultBaseActivity() {
    private var report: CheckReport? = null

    override fun onStart() {
        super.onStart()
        load() // also when coming back from an entry that was changed or deleted
    }

    private fun load() {
        call({ it.check() }, fail = { report(it) }) { r ->
            report = r
            render(r)
        }
    }

    private fun render(r: CheckReport) {
        val page = ui.page(getString(R.string.check_title), onBack = { finish() })
        val exact = r.groups.filter { it.kind == CheckKind.EXACT }
        val same = r.groups.filter { it.kind == CheckKind.SAME_LOGIN }
        val reused = r.groups.filter { it.kind == CheckKind.REUSED }
        with(ui) {
            val c = page.content
            c.add(note(getString(R.string.check_looked, r.logins)))
            if (r.groups.isEmpty()) c.add(note(getString(R.string.check_nothing)))
            if (exact.isNotEmpty()) {
                val extra = exact.sumOf { it.items.size - 1 }
                c.add(header(getString(R.string.check_exact_header)))
                c.add(note(getString(R.string.check_exact_note)))
                exact.forEach { addGroup(c, it) }
                if (prefs.writable) {
                    c.add(gap(8))
                    c.add(padded(filledButton(resources.getQuantityString(R.plurals.check_clean_button, extra, extra)) { confirmClean(extra) }, 20, 6))
                }
            }
            if (same.isNotEmpty()) {
                c.add(header(getString(R.string.check_same_header)))
                c.add(note(getString(R.string.check_same_note)))
                same.forEach { addGroup(c, it) }
            }
            if (reused.isNotEmpty()) {
                c.add(header(getString(R.string.check_reused_header)))
                c.add(note(getString(R.string.check_reused_note)))
                reused.forEach { addGroup(c, it) }
            }
        }
        setContentView(page.root)
    }

    /** One group: its entries as rows (a tap opens the entry); in a copies group the first is marked as the one that stays. */
    private fun addGroup(c: LinearLayout, g: CheckGroup) {
        with(ui) {
            g.items.forEachIndexed { i, e ->
                val detail = listOf(e.username, e.url).filter { it.isNotEmpty() }.joinToString("  ·  ")
                val mark = when {
                    g.kind != CheckKind.EXACT -> ""
                    i == 0 -> getString(R.string.check_stays)
                    else -> getString(R.string.check_extra)
                }
                val summary = listOf(mark, detail).filter { it.isNotEmpty() }.joinToString("  ·  ")
                c.add(buttonRow(e.title.ifEmpty { getString(R.string.vault_untitled) }, summary.ifEmpty { null }) { open(e) })
            }
            c.add(gap(6))
        }
    }

    private fun open(e: EntrySummary) {
        startActivity(EntryActivity.intent(this, e.id, e.groupId))
    }

    private fun confirmClean(extra: Int) {
        val dialog = AlertDialog.Builder(this)
            .setTitle(R.string.check_clean_title)
            .setMessage(resources.getQuantityString(R.plurals.check_clean_text, extra, extra))
            .setPositiveButton(R.string.check_clean_yes) { _, _ -> clean() }
            .setNegativeButton(android.R.string.cancel, null)
            .show()
        ui.styleDialog(dialog)
    }

    private fun clean() {
        busy.show(getString(R.string.vault_saving))
        call({ it.cleanDuplicates() }, fail = { report(it) }) { r ->
            busy.hide()
            val done = {
                Toast.makeText(this, resources.getQuantityString(R.plurals.check_cleaned, r.moved, r.moved), Toast.LENGTH_SHORT).show()
                load()
            }
            if (r.saved) done() else askConflict { done() } // D50: the vault file changed elsewhere, the owner chooses first
        }
    }
}
