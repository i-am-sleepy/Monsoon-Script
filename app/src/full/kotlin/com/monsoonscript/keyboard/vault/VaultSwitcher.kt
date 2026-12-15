package com.monsoonscript.keyboard.vault

import android.app.Activity
import android.app.AlertDialog
import com.monsoonscript.keyboard.R
import com.monsoonscript.keyboard.settings.SettingsUi

/**
 * The questions and steps of "several vaults" (E1.27, D109), shared by the vault settings and both unlock screens. Only one vault is open at a time: every step
 * that changes which vault is current first locks the open one through [lockThen] (the caller says how: the activity's vault client), then keeps the new list
 * in [VaultPrefs]. A vault file is never touched here; "remove" only makes the app forget it.
 */
internal object VaultSwitcher {
    /**
     * "Switch vault": a list of the known vaults (the current one marked) and, with [withAdd], "Add another vault...". Another vault becomes current and [onSwitched]
     * runs; "Add another vault" parks the current one (nothing is current, so the welcome page with Create / Open shows) and [onAdd] runs.
     */
    fun choose(
        activity: Activity, ui: SettingsUi, prefs: VaultPrefs, lockThen: (() -> Unit) -> Unit, withAdd: Boolean,
        onSwitched: () -> Unit, onAdd: () -> Unit = {},
    ) {
        val book = prefs.book
        val vaults = book.all
        val labels = ArrayList<String>()
        for (v in vaults) labels.add((if (v.file == book.current?.file) "✓  " else "") + v.name.ifEmpty { activity.getString(R.string.vault_title) })
        if (withAdd) labels.add(activity.getString(R.string.vaults_add_item))
        val dialog = AlertDialog.Builder(activity)
            .setTitle(R.string.vaults_switch)
            .setItems(labels.toTypedArray()) { _, which ->
                if (which >= vaults.size) addAnother(prefs, lockThen, onAdd) else switchTo(prefs, vaults[which].file, lockThen, onSwitched)
            }
            .setNegativeButton(android.R.string.cancel, null)
            .show()
        ui.styleDialog(dialog)
    }

    fun switchTo(prefs: VaultPrefs, file: String, lockThen: (() -> Unit) -> Unit, then: () -> Unit) {
        if (prefs.book.current?.file == file) return
        lockThen {
            prefs.keep(prefs.book.switchTo(file))
            then()
        }
    }

    fun addAnother(prefs: VaultPrefs, lockThen: (() -> Unit) -> Unit, then: () -> Unit) {
        lockThen {
            prefs.keep(prefs.book.park())
            then()
        }
    }

    /** Asks, then makes the app forget [v] (never deletes the file). Forgetting the current vault makes the next one current, or leaves none. */
    fun confirmRemove(activity: Activity, ui: SettingsUi, prefs: VaultPrefs, v: SavedVault, lockThen: (() -> Unit) -> Unit, then: () -> Unit) {
        val dialog = AlertDialog.Builder(activity)
            .setTitle(activity.getString(R.string.vaults_remove_title, v.name.ifEmpty { activity.getString(R.string.vault_title) }))
            .setMessage(R.string.vaults_remove_text)
            .setPositiveButton(R.string.vaults_remove_yes) { _, _ ->
                if (prefs.book.current?.file == v.file) {
                    lockThen {
                        prefs.keep(prefs.book.remove(v.file))
                        then()
                    }
                } else {
                    prefs.keep(prefs.book.remove(v.file))
                    then()
                }
            }
            .setNegativeButton(android.R.string.cancel, null)
            .show()
        ui.styleDialog(dialog)
    }
}
