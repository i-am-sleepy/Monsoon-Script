package com.monsoonscript.keyboard.vault

/**
 * Web browsers by package name (E1.25). A login typed in the keyboard's add form is tied to the app in front (its package id goes into the entry, D32) so the picker
 * offers it there first. In a browser that would tie the login to the whole browser, whatever the site, so for these the form leaves the tie out. The list is a
 * short one of common browsers: a browser missing from it only means the owner can remove the tie by hand.
 */
internal object Browsers {
    private val packages = setOf(
        "com.android.chrome", "com.chrome.beta", "com.chrome.dev", "com.chrome.canary", "org.chromium.chrome", "com.google.android.apps.chrome",
        "org.mozilla.firefox", "org.mozilla.firefox_beta", "org.mozilla.fenix", "org.mozilla.focus", "org.mozilla.klar",
        "com.brave.browser", "com.brave.browser_beta", "com.microsoft.emmx", "com.opera.browser", "com.opera.mini.native", "com.opera.gx",
        "com.sec.android.app.sbrowser", "com.duckduckgo.mobile.android", "com.vivaldi.browser", "com.kiwibrowser.browser", "mark.via.gp",
        "com.UCMobile.intl", "com.android.browser", "com.mi.globalbrowser", "com.huawei.browser", "com.yandex.browser", "org.torproject.torbrowser",
    )

    fun isBrowser(packageName: String): Boolean = packageName in packages

    /** The package a new login may be tied to: null when it is blank, the keyboard's own app, or a browser. */
    fun tiePackage(packageName: String, ownPackage: String): String? =
        packageName.takeIf { it.isNotBlank() && it != ownPackage && !isBrowser(it) }
}
