package com.monsoonscript.vault

import java.net.URLEncoder

/**
 * E1.29 (D111): reads what another password manager hands over through Android's credential transfer (Credential Manager "providerevents"), which is the FIDO
 * Credential Exchange Format (CXF 1.0) as JSON. Pure Kotlin like [CsvImport], and it gives the same [CsvImport.Parsed] so ONE set of import rules (folder,
 * same-login check, "kept both", one-time codes, one save) serves both the CSV file and the direct transfer.
 *
 * Read: items of every account with a `basic-auth` credential (user name + password), `generated-password`, `totp` (becomes an `otpauth://` link) and `note`
 * (added to the notes). The item's `scope` gives the first address (more are added to the notes) and the Android apps it belongs to. `passkey` credentials
 * (E1.30.3, D112) are checked (site, credential id, user handle and a private key that can be read) and given as [CsvImport.PasskeyLogin]; the vault stores
 * them as KeePassXC / KeePassDX passkey entries. Items that are only notes, cards, addresses, keys, Wi-Fi and so on are counted as "not logins".
 * Collections (folders of the other app) are not kept, as with CSV: the owner names the folder.
 */
object CxfImport {
    /**
     * What the keyboard asks the other app for (the framework matches these against what the other app can export). They are the values of Android's
     * `CredentialTypes` constants (BASIC_AUTH, GENERATED_PASSWORD, TOTP, NOTE, PUBLIC_KEY), which are the CXF credential type names.
     */
    val REQUESTED_TYPES: Set<String> = linkedSetOf("basic-auth", "generated-password", "totp", "note", "passkey")

    /** The newest CXF major version this reader understands. */
    private const val SUPPORTED_MAJOR = 1L

    fun parse(text: String): CsvImport.Parsed {
        val parsed = try {
            MiniJson.parse(text)
        } catch (e: MiniJson.JsonException) {
            return failed("The other app sent data that this keyboard cannot read (it is not valid JSON).")
        }
        val root = parsed.map() ?: return failed("The other app sent data in a form this keyboard does not know.")
        val major = (root["version"].map()?.get("major") as? Number)?.toLong()
        if (major != null && major > SUPPORTED_MAJOR) {
            return failed("The other app uses a newer transfer format (version $major) than this keyboard understands. Export a CSV file from it instead.")
        }
        val accounts = root["accounts"] as? List<*> ?: return failed("The other app sent no accounts, so there is nothing to import.")
        val format = root["exporterDisplayName"].text().trim().take(60).ifEmpty { "Credential transfer" }
        val logins = ArrayList<CsvImport.Login>()
        val passkeyItems = ArrayList<CsvImport.PasskeyLogin>()
        var notLogins = 0
        var noPassword = 0
        var passkeys = 0
        for (account in accounts) {
            for (item in account.map()?.get("items").list()) {
                val entry = item.map() ?: continue
                val found = readItem(entry)
                logins.addAll(found.logins)
                notLogins += found.notLogins
                noPassword += found.noPassword
                passkeys += found.passkeys
                passkeyItems.addAll(found.passkeyItems)
            }
        }
        if (logins.isEmpty() && passkeyItems.isEmpty()) {
            val why = if (passkeys > 0) "The passkeys the other app handed over could not be read (a key or an id is missing or damaged)." else "The other app has no logins or passkeys to hand over."
            return CsvImport.Parsed(format, emptyList(), notLogins, noPassword, why, passkeys)
        }
        return CsvImport.Parsed(format, logins, notLogins, noPassword, null, passkeys, passkeyItems)
    }

    private class ItemRead(
        val logins: List<CsvImport.Login>,
        val notLogins: Int,
        val noPassword: Int,
        val passkeys: Int,
        val passkeyItems: List<CsvImport.PasskeyLogin> = emptyList(),
    )

    private fun readItem(item: Map<String, Any?>): ItemRead {
        val title = item["title"].text().trim()
        val subtitle = item["subtitle"].text().trim()
        val scope = item["scope"].map()
        val urls = scope?.get("urls").list().map { it.text().trim() }.filter { it.isNotEmpty() }.toMutableList()
        val apps = ArrayList<String>()
        var appName = ""
        for (app in scope?.get("androidApps").list()) {
            val a = app.map() ?: continue
            val id = a["bundleId"].text().trim()
            if (id.isNotEmpty() && id !in apps) apps.add(id)
            if (appName.isEmpty()) appName = a["name"].text().trim()
        }
        val pairs = ArrayList<Pair<String, String>>() // user name, password
        var generated = ""
        var totp: Map<String, Any?>? = null
        val notes = ArrayList<String>()
        var sawLogin = false
        val passkeyCreds = ArrayList<Map<String, Any?>>()
        for (c in item["credentials"].list()) {
            val cred = c.map() ?: continue
            when (cred["type"].text()) {
                "basic-auth" -> {
                    sawLogin = true
                    val user = cred["username"].text()
                    val pass = cred["password"].text()
                    if (user.isNotEmpty() || pass.isNotEmpty()) pairs.add(user to pass)
                    for (u in cred["urls"].list()) u.text().trim().takeIf { it.isNotEmpty() && it !in urls }?.let { urls.add(it) } // older drafts had them here
                }
                "generated-password" -> {
                    sawLogin = true
                    if (generated.isEmpty()) generated = cred["password"].text()
                }
                "totp" -> {
                    sawLogin = true
                    if (totp == null && cred["secret"].text().isNotBlank()) totp = cred
                }
                "note" -> cred["content"].text().trim().takeIf { it.isNotEmpty() }?.let { notes.add(it) }
                "passkey", "public-key" -> passkeyCreds.add(cred) // "public-key" was the name in earlier drafts of the format
            }
        }
        val passkeys = passkeyCreds.size
        if (generated.isNotEmpty()) {
            if (pairs.isEmpty()) pairs.add("" to generated) else if (pairs[0].second.isEmpty()) pairs[0] = pairs[0].first to generated
        }
        val totpCred = totp
        if (pairs.isEmpty() && totpCred != null) pairs.add("" to "")
        val url = urls.firstOrNull().orEmpty()
        val name = title.ifEmpty { SiteMatch.hostOf(url) ?: appName.ifEmpty { apps.firstOrNull() ?: pairs.firstOrNull()?.first.orEmpty().ifEmpty { "Login" } } }
        val noteText = ArrayList<String>()
        if (subtitle.isNotEmpty() && subtitle != name && pairs.none { it.first == subtitle }) noteText.add(subtitle)
        noteText.addAll(notes)
        if (urls.size > 1) noteText.add("Other addresses: " + urls.drop(1).joinToString(", "))
        val noteJoined = noteText.joinToString("\n\n")
        val passkeyItems = passkeyCreds.mapNotNull { passkeyOf(it, title, noteJoined, apps) }
        if (pairs.isEmpty()) {
            return when {
                passkeys > 0 -> ItemRead(emptyList(), 0, 0, passkeys, passkeyItems) // a passkey-only item
                sawLogin -> ItemRead(emptyList(), 0, 1, 0)
                else -> ItemRead(emptyList(), 1, 0, 0)
            }
        }
        val out = ArrayList<CsvImport.Login>()
        var noPassword = 0
        for ((index, pair) in pairs.withIndex()) {
            val code = if (index == 0 && totpCred != null) totpLink(totpCred, name, pair.first) else ""
            if (pair.second.isEmpty() && code.isEmpty()) {
                if (passkeys == 0) noPassword++
                continue
            }
            out.add(CsvImport.Login(name, url, pair.first, pair.second, noteJoined, code, apps))
        }
        return ItemRead(out, 0, noPassword, passkeys, passkeyItems)
    }

    /**
     * One `passkey` credential as stored in the vault, or null when it cannot be used: no site, no credential id, no user handle, or a private key that is not a
     * readable PKCS#8 key (EC or RSA). Ids and the key come as base64url (CXF); they are written back in the one canonical form KeePassXC uses.
     */
    private fun passkeyOf(cred: Map<String, Any?>, title: String, notes: String, apps: List<String>): CsvImport.PasskeyLogin? {
        val rpId = cred["rpId"].text().trim().lowercase()
        if (rpId.isEmpty()) return null
        val credentialId = Passkeys.unb64(cred["credentialId"].text())?.takeIf { it.isNotEmpty() } ?: return null
        val handle = Passkeys.unb64(cred["userHandle"].text())?.takeIf { it.isNotEmpty() } ?: return null
        val der = Passkeys.unb64(cred["key"].text())?.takeIf { it.isNotEmpty() } ?: return null
        val pem = Passkeys.pemOfPkcs8(der)
        if (Passkeys.privateKeyOf(pem.toCharArray()) == null) return null
        val username = cred["username"].text().trim().ifEmpty { cred["userDisplayName"].text().trim() }
        return CsvImport.PasskeyLogin(title.ifEmpty { rpId }, rpId, username, Passkeys.b64(credentialId), Passkeys.b64(handle), pem, notes, apps)
    }

    /** The standard `otpauth://totp/...` link KeePassDX and KeePassXC also store; the vault checks it when it stores it (an unusable secret is dropped and counted). */
    internal fun totpLink(totp: Map<String, Any?>, label: String, username: String): String {
        val secret = totp["secret"].text().filter { !it.isWhitespace() && it != '-' }
        if (secret.isEmpty()) return ""
        val issuer = totp["issuer"].text().trim()
        val account = totp["username"].text().trim().ifEmpty { username.ifEmpty { label } }
        val algorithm = when (totp["algorithm"].text().lowercase().replace("-", "")) {
            "sha256" -> "SHA256"
            "sha512" -> "SHA512"
            else -> "SHA1"
        }
        val digits = (totp["digits"] as? Number)?.toInt()?.takeIf { it in 4..10 } ?: 6
        val period = (totp["period"] as? Number)?.toInt()?.takeIf { it in 1..3600 } ?: 30
        val who = if (issuer.isEmpty()) enc(account) else enc(issuer) + ":" + enc(account)
        val link = StringBuilder("otpauth://totp/").append(who).append("?secret=").append(secret)
        if (issuer.isNotEmpty()) link.append("&issuer=").append(enc(issuer))
        link.append("&algorithm=").append(algorithm).append("&digits=").append(digits).append("&period=").append(period)
        return link.toString()
    }

    private fun enc(s: String): String = URLEncoder.encode(s, "UTF-8").replace("+", "%20")

    private fun failed(problem: String) = CsvImport.Parsed("", emptyList(), 0, 0, problem)

    @Suppress("UNCHECKED_CAST")
    private fun Any?.map(): Map<String, Any?>? = this as? Map<String, Any?>

    private fun Any?.list(): List<Any?> = this as? List<*> ?: emptyList<Any?>()

    /** A value that is a text, or an "editable field" object whose text is in `value` (CXF). */
    private fun Any?.text(): String = when (this) {
        is String -> this
        is Map<*, *> -> (this["value"] as? String).orEmpty()
        else -> ""
    }
}
