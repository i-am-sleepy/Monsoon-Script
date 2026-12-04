package com.monsoonscript.keyboard.modes

import android.content.Context
import android.provider.Settings

/** Whether the phone uses gesture navigation (no button bar at the bottom): the standard setting, and the MIUI / HyperOS one (L14, D121). */
object GestureNav {
    fun isOn(context: Context): Boolean {
        val cr = context.contentResolver
        try {
            if (Settings.Secure.getInt(cr, "navigation_mode", -1) == 2) return true // 0 = three buttons, 1 = two buttons, 2 = gestures
        } catch (_: Exception) {
        }
        try {
            if (Settings.Global.getInt(cr, "force_fsg_nav_bar", 0) == 1) return true // full-screen gestures on Xiaomi phones
        } catch (_: Exception) {
        }
        return false
    }
}
