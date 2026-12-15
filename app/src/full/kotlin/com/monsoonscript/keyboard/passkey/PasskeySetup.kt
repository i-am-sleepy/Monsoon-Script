package com.monsoonscript.keyboard.passkey

import android.annotation.TargetApi
import android.app.Activity
import android.content.ActivityNotFoundException
import android.content.Intent
import android.net.Uri
import android.os.Build
import android.provider.Settings
import android.widget.Toast
import com.monsoonscript.keyboard.R

/**
 * Turning the vault on as a passkey provider (E1.30.5, D113). Android has no question an app can start for this and no way to ask whether it is on: the owner
 * confirms in Android's own "Passwords, passkeys and accounts" page, which [open] brings up.
 */
internal object PasskeySetup {
    /** Credential providers exist from Android 14. */
    fun supported(): Boolean = Build.VERSION.SDK_INT >= Build.VERSION_CODES.UPSIDE_DOWN_CAKE

    /**
     * Opens Android's credential-provider settings with this app named (Android then asks to turn it on). Where that page does not exist, the phone's settings
     * open instead, with a hint on what to look for.
     */
    @TargetApi(Build.VERSION_CODES.UPSIDE_DOWN_CAKE)
    fun open(activity: Activity) {
        if (supported()) {
            try {
                activity.startActivity(Intent(Settings.ACTION_CREDENTIAL_PROVIDER, Uri.parse("package:${activity.packageName}")))
                return
            } catch (_: ActivityNotFoundException) {
            }
        }
        try {
            activity.startActivity(Intent(Settings.ACTION_SETTINGS))
        } catch (_: ActivityNotFoundException) {
        }
        Toast.makeText(activity, R.string.passkey_open_failed, Toast.LENGTH_LONG).show()
    }
}
