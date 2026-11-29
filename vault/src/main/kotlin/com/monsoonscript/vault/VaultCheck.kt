package com.monsoonscript.vault

/**
 * The vault check (E1.28, D106): which logins are copies of each other and which passwords are used on several sites. Pure logic on opaque keys, so it is tested on
 * the JVM; [VaultSession] feeds it (a login key from [CsvImport.loginKey], a fingerprint of the password, never the password) and turns the ids back into entries.
 * Nothing here reads or compares real passwords, and nothing leaves the phone.
 */
object VaultCheck {
    /** One login of the vault: [login] = which site and user (the same text for the same login), [secret] = a fingerprint of its password, "" when it has none. */
    class Item(val id: String, val login: String, val secret: String, val modified: Long)

    /**
     * Ids by group. [exact]: copies of the same login with the same password, the newest first (it is the one that stays when the extra copies are cleaned up).
     * [sameLogin]: the same login saved with different passwords, one id per password (the newest of each), newest first. [reused]: one password used by logins
     * of different sites or users, one id per login (the newest), newest first. Logins without a password are left out of everything.
     */
    class Groups(val exact: List<List<String>>, val sameLogin: List<List<String>>, val reused: List<List<String>>) {
        /** The copies a clean-up moves to the recycle bin: every id of an [exact] group except its first. */
        val extraCopies: List<String> get() = exact.flatMap { it.drop(1) }
    }

    private val newestFirst = Comparator<Item> { a, b -> if (a.modified != b.modified) b.modified.compareTo(a.modified) else a.id.compareTo(b.id) }

    fun analyse(all: List<Item>): Groups {
        val items = all.filter { it.secret.isNotEmpty() }.sortedWith(newestFirst)
        val exact = items.groupBy { it.login + "\u0001" + it.secret }.values.filter { it.size >= 2 }
        val byLogin = items.groupBy { it.login }.values
        val sameLogin = byLogin.map { sameUser -> sameUser.distinctBy { it.secret } }.filter { it.size >= 2 }
        val bySecret = items.groupBy { it.secret }.values
        val reused = bySecret.map { sameSecret -> sameSecret.distinctBy { it.login } }.filter { it.size >= 2 }
        fun ids(groups: Collection<List<Item>>) = groups.sortedWith(compareByDescending<List<Item>> { it.size }.thenBy { it.first().id }).map { g -> g.map { it.id } }
        return Groups(ids(exact), ids(sameLogin), ids(reused))
    }
}
