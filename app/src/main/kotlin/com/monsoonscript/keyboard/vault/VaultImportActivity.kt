package com.monsoonscript.keyboard.vault

import android.content.Intent
import android.net.Uri
import android.os.Build
import android.os.Bundle
import android.os.Handler
import android.os.Looper
import android.os.ParcelFileDescriptor
import android.provider.DocumentsContract
import android.widget.EditText
import android.widget.Toast
import com.monsoonscript.keyboard.R
import com.monsoonscript.keyboard.voice.CrashLog
import com.monsoonscript.vault.ImportResult
import com.monsoonscript.vault.VaultError
import com.monsoonscript.vault.VaultException
import java.io.IOException

/**
 * The vault's Import screen (E1.23, D104): bring the logins of another password manager (or Google Password Manager / Chrome) into the vault from the CSV file it
 * exported. Three steps on one page: choose the file, name the folder the logins go to, read the summary. The file is read INSIDE the vault process (only its
 * address travels), so no password passes through this process; the vault writes once at the end. A CSV file is plain text, so afterwards the screen offers to
 * delete it. Needs the vault unlocked and writable, like every screen that changes it.
 *
 * E1.29 (D111): the other way in is Android's direct transfer, no file at all: name the folder, Android shows the apps that can hand over their logins, the owner
 * confirms there, and the data comes back to this screen as one text (see [CredentialTransfer]). It is pushed into the vault process through a pipe, never
 * saved and never put in the screen's saved state; the vault then applies the same rules as for the CSV.
 */
internal class VaultImportActivity : VaultBaseActivity() {
    private var file: Uri? = null
    private var fileName = ""
    private var folder = ""
    private var result: ImportResult? = null
    /** null = not tried, true = the file is gone, false = it could not be deleted from here. */
    private var deleted: Boolean? = null
    private var box: EditText? = null

    /** The direct-transfer page is showing (E1.29). */
    private var transfer = false
    /** The summary on screen comes from a direct transfer, not from a file. */
    private var viaTransfer = false
    /** A sentence on the transfer page about what just happened (nothing offered, window closed, failed). */
    private var transferNote: String? = null
    /** A transfer was started and Android has not answered yet (E1.29): if the window never shows, a sentence says so instead of leaving the page silent. */
    private var waiting = false
    private var resumed = false
    private val stallHandler = Handler(Looper.getMainLooper())
    private val stalled = Runnable {
        if (!waiting || !resumed || !alive) return@Runnable
        waiting = false
        noteOnTransferPage(getString(R.string.import_transfer_silent) + "\n" + phoneLine())
    }

    override fun onResume() {
        super.onResume()
        resumed = true
        if (waiting) armStall(3000) // back from Android's window: the answer comes within moments, if there is one
    }

    override fun onPause() {
        resumed = false
        stallHandler.removeCallbacks(stalled)
        super.onPause()
    }

    override fun onDestroy() {
        stallHandler.removeCallbacksAndMessages(null)
        super.onDestroy()
    }

    private fun armStall(ms: Long) {
        stallHandler.removeCallbacks(stalled)
        stallHandler.postDelayed(stalled, ms)
    }

    override fun onCreate(savedInstanceState: Bundle?) {
        super.onCreate(savedInstanceState)
        if (savedInstanceState != null) {
            file = savedInstanceState.getString(KEY_FILE)?.let { Uri.parse(it) }
            fileName = savedInstanceState.getString(KEY_NAME).orEmpty()
            folder = savedInstanceState.getString(KEY_FOLDER).orEmpty()
            @Suppress("DEPRECATION")
            result = savedInstanceState.getParcelable(KEY_RESULT)
            deleted = if (savedInstanceState.containsKey(KEY_DELETED)) savedInstanceState.getBoolean(KEY_DELETED) else null
            transfer = savedInstanceState.getBoolean(KEY_TRANSFER)
            viaTransfer = savedInstanceState.getBoolean(KEY_VIA_TRANSFER)
        }
        render()
    }

    override fun onSaveInstanceState(outState: Bundle) {
        super.onSaveInstanceState(outState)
        outState.putString(KEY_FILE, file?.toString())
        outState.putString(KEY_NAME, fileName)
        outState.putString(KEY_FOLDER, box?.text?.toString() ?: folder)
        outState.putParcelable(KEY_RESULT, result)
        deleted?.let { outState.putBoolean(KEY_DELETED, it) }
        outState.putBoolean(KEY_TRANSFER, transfer)
        outState.putBoolean(KEY_VIA_TRANSFER, viaTransfer)
    }

    private fun render() {
        val page = ui.page(getString(R.string.import_title), onBack = { finish() })
        with(ui) {
            val c = page.content
            val done = result
            box = null
            when {
                done != null -> showSummary(c, done)
                transfer && file == null -> {
                    c.add(header(getString(R.string.import_transfer_header)))
                    c.add(note(getString(R.string.import_transfer_how)))
                    transferNote?.let { c.add(note(it)) }
                    c.add(header(getString(R.string.import_folder_header)))
                    val field = textBox(getString(R.string.import_folder_hint)).also {
                        it.setText(folder.ifEmpty { getString(R.string.import_folder_default) })
                        it.setSelection(it.text.length)
                        box = it
                    }
                    c.add(padded(field, 20, 6))
                    c.add(note(getString(R.string.import_folder_note)))
                    c.add(gap(8))
                    c.add(padded(filledButton(getString(R.string.import_transfer_start)) { startTransfer() }, 20, 6))
                    c.add(padded(outlineButton(getString(R.string.import_transfer_back)) { backToStart() }, 20, 6))
                }
                file == null -> {
                    c.add(header(getString(R.string.import_transfer_header)))
                    c.add(note(getString(R.string.import_transfer_intro)))
                    c.add(padded(filledButton(getString(R.string.import_transfer_button)) { openTransferPage() }, 20, 6))
                    c.add(gap(8))
                    c.add(header(getString(R.string.import_how_header)))
                    c.add(note(getString(R.string.import_how)))
                    c.add(note(getString(R.string.import_plain_warning)))
                    c.add(gap(8))
                    c.add(padded(outlineButton(getString(R.string.import_choose)) { pick() }, 20, 6))
                }
                else -> {
                    c.add(header(getString(R.string.import_file)))
                    c.add(infoRow(fileName.ifEmpty { "?" }, null))
                    c.add(header(getString(R.string.import_folder_header)))
                    val field = textBox(getString(R.string.import_folder_hint)).also {
                        it.setText(folder)
                        it.setSelection(it.text.length)
                        box = it
                    }
                    c.add(padded(field, 20, 6))
                    c.add(note(getString(R.string.import_folder_note)))
                    c.add(gap(8))
                    c.add(padded(filledButton(getString(R.string.import_button)) { startImport() }, 20, 6))
                    c.add(padded(outlineButton(getString(R.string.import_other_file)) { pick() }, 20, 6))
                }
            }
        }
        setContentView(page.root)
    }

    private fun showSummary(c: android.widget.LinearLayout, r: ImportResult) {
        with(ui) {
            c.add(header(if (viaTransfer) getString(R.string.import_done_transfer, r.format.ifEmpty { "?" }) else getString(R.string.import_done_header, r.format.ifEmpty { "CSV" })))
            c.add(infoRow(getString(R.string.import_added), r.added.toString()))
            if (r.keptBoth > 0) c.add(infoRow(getString(R.string.import_kept_both), r.keptBoth.toString()))
            c.add(infoRow(getString(R.string.import_skipped), r.skipped.toString()))
            if (r.notLogins > 0) c.add(infoRow(getString(R.string.import_not_logins), r.notLogins.toString()))
            if (r.noPassword > 0) c.add(infoRow(getString(R.string.import_no_password), r.noPassword.toString()))
            if (r.codesDropped > 0) c.add(infoRow(getString(R.string.import_codes_dropped), r.codesDropped.toString()))
            if (r.failed > 0) c.add(infoRow(getString(R.string.import_failed), r.failed.toString()))
            if (r.passkeys > 0) {
                c.add(infoRow(getString(R.string.import_passkeys_found), r.passkeys.toString()))
                if (r.passkeysAdded > 0) c.add(infoRow(getString(R.string.import_passkeys_added), r.passkeysAdded.toString()))
                if (r.passkeysSkipped > 0) c.add(infoRow(getString(R.string.import_passkeys_skipped), r.passkeysSkipped.toString()))
                val lost = r.passkeys - r.passkeysAdded - r.passkeysSkipped
                if (lost > 0) c.add(infoRow(getString(R.string.import_passkeys_lost), lost.toString()))
            }
            val anything = r.added + r.keptBoth + r.passkeysAdded > 0
            if (anything) c.add(infoRow(getString(R.string.import_folder_header), folder))
            if (r.keptBoth > 0) c.add(note(getString(R.string.import_kept_both_note)))
            if (!anything) c.add(note(getString(R.string.import_nothing_new)))
            c.add(gap(8))
            when (deleted) {
                true -> c.add(note(getString(R.string.import_deleted)))
                false -> c.add(note(getString(R.string.import_not_deleted)))
                null -> if (file != null) {
                    c.add(note(getString(R.string.import_delete_note)))
                    c.add(padded(filledButton(getString(R.string.import_delete)) { deleteFile() }, 20, 6))
                }
            }
            c.add(padded(outlineButton(getString(R.string.import_another)) { again() }, 20, 6))
            c.add(padded(outlineButton(getString(R.string.import_close)) { finish() }, 20, 6))
        }
    }

    // ------------------------------------------------------------------------------------------------------------------------ steps

    private fun pick() {
        // The write flag is only a request, so the file can be deleted afterwards; the vault process reads the file with the same grant (same app).
        val intent = Intent(Intent.ACTION_OPEN_DOCUMENT)
            .addCategory(Intent.CATEGORY_OPENABLE)
            .setType("*/*")
            .addFlags(Intent.FLAG_GRANT_READ_URI_PERMISSION or Intent.FLAG_GRANT_WRITE_URI_PERMISSION)
        @Suppress("DEPRECATION")
        startActivityForResult(intent, REQ_FILE)
    }

    @Deprecated("Deprecated in Java")
    override fun onActivityResult(requestCode: Int, resultCode: Int, data: Intent?) {
        @Suppress("DEPRECATION")
        super.onActivityResult(requestCode, resultCode, data)
        val uri = data?.data
        if (requestCode != REQ_FILE || resultCode != RESULT_OK || uri == null) return
        file = uri
        fileName = VaultHub.displayName(this, uri)
        if (box?.text.isNullOrBlank() && folder.isBlank()) folder = suggestFolder(fileName)
        result = null
        deleted = null
        render()
    }

    /** "Google Passwords.csv" -> "Imported from Google Passwords" (the owner can change it). */
    private fun suggestFolder(name: String): String {
        val base = name.substringBeforeLast('.').trim().take(60)
        return if (base.isEmpty()) getString(R.string.import_folder_default) else getString(R.string.import_folder_suggestion, base)
    }

    private fun startImport() {
        val uri = file ?: return
        val name = box?.text?.toString().orEmpty().trim()
        if (name.isEmpty()) {
            Toast.makeText(this, R.string.import_folder_needed, Toast.LENGTH_LONG).show()
            return
        }
        folder = name
        busy.show(getString(R.string.import_working))
        call({ it.importLogins(uri, name) }, fail = { failed(it) }) { r ->
            busy.hide()
            viaTransfer = false
            if (r.saved) show(r) else askConflict { show(r) } // D50: the vault file changed elsewhere, the owner chooses first
        }
    }

    // ------------------------------------------------------------------------------------------------------------------------ direct transfer (E1.29)

    private fun openTransferPage() {
        transfer = true
        transferNote = null
        render()
    }

    private fun backToStart() {
        transfer = false
        transferNote = null
        render()
    }

    private fun startTransfer() {
        val name = box?.text?.toString().orEmpty().trim()
        if (name.isEmpty()) {
            Toast.makeText(this, R.string.import_folder_needed, Toast.LENGTH_LONG).show()
            return
        }
        folder = name
        transferNote = null
        waiting = true
        armStall(12000)
        CredentialTransfer.start(this) { outcome ->
            waiting = false
            stallHandler.removeCallbacks(stalled)
            if (!alive) return@start
            when (outcome) {
                is CredentialTransfer.Outcome.Data -> sendTransfer(outcome.json, name)
                CredentialTransfer.Outcome.Cancelled -> noteOnTransferPage(getString(R.string.import_transfer_cancelled))
                CredentialTransfer.Outcome.NoExporter -> noteOnTransferPage(getString(R.string.import_transfer_none) + "\n" + phoneLine())
                CredentialTransfer.Outcome.Unavailable -> noteOnTransferPage(getString(R.string.import_transfer_unavailable) + "\n" + phoneLine())
                is CredentialTransfer.Outcome.Failed -> {
                    try {
                        CrashLog.record(this, "Credential transfer", outcome.error)
                    } catch (x: Throwable) {
                        // the record must never be the next problem
                    }
                    noteOnTransferPage(getString(R.string.import_transfer_failed, errorText(outcome.error)) + "\n" + phoneLine())
                }
            }
        }
    }

    /** The error's name and its short message (no logins are ever in it), so a report says which step went wrong. */
    private fun errorText(e: Throwable): String = e.javaClass.simpleName + (e.message?.takeIf { it.isNotBlank() }?.let { ": " + it.take(90) } ?: "")

    /** Which Android and Google Play services the phone has: the first thing a report about a transfer that shows nothing needs. */
    private fun phoneLine(): String {
        val gms = try {
            packageManager.getPackageInfo("com.google.android.gms", 0).versionName
        } catch (e: Exception) {
            null
        }
        return getString(R.string.import_transfer_phone, Build.VERSION.RELEASE, gms ?: getString(R.string.import_transfer_unknown))
    }

    private fun noteOnTransferPage(text: String) {
        transferNote = text
        render()
    }

    /** Hands the text to the vault process through a pipe: it never has to fit in one Binder message and is never written to a file. */
    private fun sendTransfer(json: String, name: String) {
        busy.show(getString(R.string.import_working))
        call({ v ->
            val pipe = ParcelFileDescriptor.createPipe()
            Thread {
                try {
                    ParcelFileDescriptor.AutoCloseOutputStream(pipe[1]).use { it.write(json.toByteArray(Charsets.UTF_8)) }
                } catch (e: IOException) {
                    // the vault stopped reading (locked, too big): its answer says why
                }
            }.start()
            try {
                v.importTransfer(pipe[0], name)
            } finally {
                try {
                    pipe[0].close()
                } catch (e: IOException) {
                    // already closed
                }
            }
        }, fail = { failed(it) }) { r ->
            busy.hide()
            viaTransfer = true
            if (r.saved) show(r) else askConflict { show(r) } // D50, as for the CSV
        }
    }

    private fun failed(e: Throwable) {
        if ((e as? VaultException)?.code == VaultError.TOO_BIG) {
            busy.hide()
            Toast.makeText(this, R.string.import_too_big, Toast.LENGTH_LONG).show()
        } else {
            report(e)
        }
    }

    private fun show(r: ImportResult) {
        result = r
        deleted = null
        render()
    }

    private fun again() {
        file = null
        fileName = ""
        folder = ""
        result = null
        deleted = null
        transfer = false
        viaTransfer = false
        transferNote = null
        render()
    }

    /** Tries to delete the picked CSV (it holds every password in plain text); not every place allows it, then the owner is told to do it himself. */
    private fun deleteFile() {
        val uri = file ?: return
        Thread {
            val ok = try {
                DocumentsContract.deleteDocument(contentResolver, uri)
            } catch (e: Exception) {
                false
            }
            runOnUiThread {
                if (!alive) return@runOnUiThread
                deleted = ok
                render()
            }
        }.start()
    }

    private companion object {
        const val REQ_FILE = 1
        const val KEY_FILE = "file"
        const val KEY_NAME = "name"
        const val KEY_FOLDER = "folder"
        const val KEY_RESULT = "result"
        const val KEY_DELETED = "deleted"
        const val KEY_TRANSFER = "transfer"
        const val KEY_VIA_TRANSFER = "viaTransfer"
    }
}
