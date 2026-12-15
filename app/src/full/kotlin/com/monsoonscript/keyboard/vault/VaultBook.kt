package com.monsoonscript.keyboard.vault

/**
 * One vault the app knows about (E1.27, D109): where the file is (the owner picked it with the file picker), its name, an optional key file, whether it can be
 * written, and the ids typed last for the keyboard's "Recent" view. Never a password.
 */
internal class SavedVault(val file: String, val name: String, val key: String?, val writable: Boolean, val recent: List<String>) {
    fun withRecent(ids: List<String>) = SavedVault(file, name, key, writable, ids)

    override fun equals(other: Any?) = other is SavedVault && file == other.file && name == other.name && key == other.key && writable == other.writable && recent == other.recent
    override fun hashCode() = file.hashCode()
}

/**
 * The vaults the app knows about: the [current] one (the one the keyboard, Autofill and the vault screens use; at most one is open at a time) and the [others]
 * in a fixed order. Pure logic, so it is tested on the JVM; [VaultPrefs] keeps it. Nothing here touches a vault file: removing a vault only forgets it.
 */
internal class VaultBook(val current: SavedVault?, val others: List<SavedVault>) {
    /** The current vault first, then the others. */
    val all: List<SavedVault> get() = listOfNotNull(current) + others

    val count: Int get() = all.size

    /** "Add another vault": the current one goes to the list and nothing is current until the owner creates or opens a file. */
    fun park(): VaultBook = if (current == null) this else VaultBook(null, others + current)

    /** [file] becomes the current vault and the one that was current takes its place in the list. An unknown [file] changes nothing. */
    fun switchTo(file: String): VaultBook {
        if (current?.file == file) return this
        if (others.none { it.file == file }) return this
        val target = others.first { it.file == file }
        val swapped = if (current == null) others.filter { it.file != file } else others.map { if (it.file == file) current else it }
        return VaultBook(target, swapped)
    }

    /**
     * A vault the owner just created or picked becomes the current one. A file that is already known is only switched to (its details and recent list stay);
     * a new one is added, and the vault that was current goes to the end of the list.
     */
    fun use(v: SavedVault): VaultBook {
        if (current?.file == v.file || others.any { it.file == v.file }) return switchTo(v.file)
        return VaultBook(v, if (current == null) others else others + current)
    }

    /** Forgets [file] (the file itself stays where it is). When it was the current one, the first other vault becomes current. */
    fun remove(file: String): VaultBook {
        if (current?.file == file) return VaultBook(others.firstOrNull(), others.drop(1))
        return VaultBook(current, others.filter { it.file != file })
    }

    companion object {
        private const val FIELD = '\t'
        private const val RECORD = '\n'

        /** The list of other vaults as one string for the preferences: one line per vault, tab separated, with \, tab and newline escaped. */
        fun encode(list: List<SavedVault>): String = list.joinToString(RECORD.toString()) { v ->
            listOf(esc(v.file), esc(v.name), esc(v.key.orEmpty()), if (v.writable) "1" else "0", esc(v.recent.joinToString(","))).joinToString(FIELD.toString())
        }

        fun decode(text: String): List<SavedVault> {
            if (text.isEmpty()) return emptyList()
            return text.split(RECORD).mapNotNull { line ->
                val f = line.split(FIELD)
                if (f.size < 5 || f[0].isEmpty()) null
                else SavedVault(unesc(f[0]), unesc(f[1]), unesc(f[2]).ifEmpty { null }, f[3] == "1", unesc(f[4]).split(',').filter { it.isNotEmpty() })
            }
        }

        private fun esc(s: String): String {
            val b = StringBuilder(s.length + 4)
            for (ch in s) when (ch) {
                '\\' -> b.append("\\\\")
                FIELD -> b.append("\\t")
                RECORD -> b.append("\\n")
                else -> b.append(ch)
            }
            return b.toString()
        }

        private fun unesc(s: String): String {
            if (s.indexOf('\\') < 0) return s
            val b = StringBuilder(s.length)
            var i = 0
            while (i < s.length) {
                val ch = s[i]
                if (ch == '\\' && i + 1 < s.length) {
                    i++
                    b.append(when (s[i]) { 't' -> '\t'; 'n' -> '\n'; else -> s[i] })
                } else {
                    b.append(ch)
                }
                i++
            }
            return b.toString()
        }
    }
}
