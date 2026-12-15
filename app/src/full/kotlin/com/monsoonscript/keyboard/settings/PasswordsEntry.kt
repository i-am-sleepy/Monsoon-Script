package com.monsoonscript.keyboard.settings

import android.content.Context
import android.content.Intent
import com.monsoonscript.keyboard.vault.VaultMainActivity

/** The door from the shared settings screens into the password manager (full app; the lite flavor's copy does nothing). */
internal object PasswordsEntry {
    fun open(context: Context) = context.startActivity(Intent(context, VaultMainActivity::class.java))
}
