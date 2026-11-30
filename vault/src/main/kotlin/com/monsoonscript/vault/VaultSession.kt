package com.monsoonscript.vault

import com.kunzisoft.keepass.database.crypto.EncryptionAlgorithm
import com.kunzisoft.keepass.database.crypto.kdf.KdfFactory
import com.kunzisoft.keepass.database.crypto.kdf.KdfLimits
import com.kunzisoft.keepass.database.crypto.kdf.Limits
import com.kunzisoft.keepass.database.element.Attachment
import com.kunzisoft.keepass.database.element.Entry
import com.kunzisoft.keepass.database.element.Field
import com.kunzisoft.keepass.database.element.Group
import com.kunzisoft.keepass.database.element.MasterCredential
import com.kunzisoft.keepass.database.element.database.DatabaseKDBX
import com.kunzisoft.keepass.database.element.node.NodeId
import com.kunzisoft.keepass.database.element.node.NodeIdInt
import com.kunzisoft.keepass.database.element.node.NodeIdUUID
import com.kunzisoft.keepass.database.element.security.ProtectedString
import com.kunzisoft.keepass.database.exception.CorruptedDatabaseException
import com.kunzisoft.keepass.database.exception.DatabaseException
import com.kunzisoft.keepass.database.exception.DatabaseOutputException
import com.kunzisoft.keepass.database.exception.DuplicateUuidDatabaseException
import com.kunzisoft.keepass.database.exception.EmptyKeyDatabaseException
import com.kunzisoft.keepass.database.exception.FileNotFoundDatabaseException
import com.kunzisoft.keepass.database.exception.HardwareKeyDatabaseException
import com.kunzisoft.keepass.database.exception.HeaderHmacMismatchException
import com.kunzisoft.keepass.database.exception.InvalidAlgorithmDatabaseException
import com.kunzisoft.keepass.database.exception.InvalidCredentialsDatabaseException
import com.kunzisoft.keepass.database.exception.KDFIterationDatabaseException
import com.kunzisoft.keepass.database.exception.KDFMemoryDatabaseException
import com.kunzisoft.keepass.database.exception.KDFParallelismDatabaseException
import com.kunzisoft.keepass.database.exception.NoMemoryDatabaseException
import com.kunzisoft.keepass.database.exception.SignatureDatabaseException
import com.kunzisoft.keepass.database.exception.VersionDatabaseException
import com.kunzisoft.keepass.database.exception.XMLMalformedDatabaseException
import com.kunzisoft.keepass.database.file.DatabaseHeaderKDBX
import com.kunzisoft.keepass.hardware.HardwareKey
import com.kunzisoft.keepass.model.DatabaseInfo
import com.kunzisoft.keepass.model.PasskeyEntryFields
import android.net.Uri
import java.io.File
import java.io.FileNotFoundException
import java.io.IOException
import java.util.UUID

/**
 * E1.13 (D26, D44): one open vault. This and VaultEngine are the only classes that touch the KeePassDX engine (`:database`), so an
 * upstream API change is fixed here and nowhere else. The service in the `:vault` process owns exactly one session and calls it from
 * a single thread; every public method is also @Synchronized because the engine's KDF objects are shared singletons.
 *
 * Rules the code follows (all from docs/PASSWORD_MANAGER.md):
 * - D36 every change is saved right away, the engine writes the whole file to a private temp file first, and the version being
 *   replaced is kept as a backup (VaultBackups).
 * - D50 when the file changed since it was opened, nothing is written: the change stays in memory (`dirty` + `conflict`) until
 *   [resolve] is called with the owner's choice.
 * - D43 lists never contain secrets; a password or a protected field leaves the session only through [password] / [fieldValue].
 * - The password is NOT kept after unlocking: the engine keeps its own derived composite key, which later saves reuse.
 *
 * The edit sequences (add, edit with history, delete via the recycle bin) copy what KeePassDX itself does in its
 * AddEntryRunnable / UpdateEntryRunnable / DeleteNodesRunnable, so a file edited here stays valid for KeePassDX and KeePassXC.
 */
class VaultSession(
    private val workDir: File,
    private val limits: Limits = PERMISSIVE,
    private val kdfLimits: () -> KdfLimits = { DEFAULT_KDF_LIMITS },
    private val streams: UriStreams = UriStreams.NONE,
) {
    private var db: DatabaseInfo? = null
    private var store: VaultStore? = null
    private var openedStamp: String? = null
    private var dirty = false
    private var conflict = false
    private var backedUpThisSession = false

    // ---------------------------------------------------------------- opening, creating, locking

    /**
     * Creates a new vault at [store] and leaves it unlocked. [tune] runs the key-derivation benchmark (about a second) so the strength
     * fits this phone, like KeePassDX does; tests switch it off.
     */
    @Synchronized
    fun create(store: VaultStore, name: String, password: CharArray?, keyFile: ByteArray?, tune: Boolean = true) {
        lock()
        requireCredential(password, keyFile)
        val credential = MasterCredential(password?.copyOf(), keyFile?.copyOf())
        val database = DatabaseInfo()
        try {
            workDir.mkdirs()
            database.createData(name.ifBlank { "Vault" }, ROOT_NAME, null)
            database.kdfEngine = KdfFactory.argon2idKdf
            database.encryptionAlgorithm = EncryptionAlgorithm.AESRijndael
            val engine = database.kdfEngine ?: throw VaultException(VaultError.INTERNAL, "No key derivation engine")
            engine.randomize()
            if (tune) {
                val masterKey = credential.toMasterKey(database.passwordEncoding, database.transformSeed, NO_HARDWARE_KEY)
                try {
                    engine.optimizeByBenchmark(masterKey = masterKey, limits = kdfLimits())
                } finally {
                    masterKey.fill(0)
                }
            }
            database.enableRecycleBin(true, RECYCLE_BIN_NAME)
            database.loaded = true
            this.db = database
            this.store = store
            this.openedStamp = null
            this.backedUpThisSession = false
            writeToStore(credential) // the first save derives the master key from the credential
        } catch (e: Throwable) {
            wipe(database)
            this.db = null
            this.store = null
            throw map(e)
        } finally {
            credential.clear()
        }
    }

    /** Opens and decrypts the vault. The previous one (and any unsaved change in it) is dropped. */
    @Synchronized
    fun open(store: VaultStore, password: CharArray?, keyFile: ByteArray?, readOnly: Boolean = false) {
        lock()
        requireCredential(password, keyFile)
        val credential = MasterCredential(password?.copyOf(), keyFile?.copyOf())
        val database = DatabaseInfo()
        try {
            workDir.mkdirs()
            val stamp = store.stamp() // taken BEFORE reading, so a change during the read is noticed later
            checkKdfLimits(store)
            store.openInput().use { input ->
                database.loadData(
                    databaseStream = input,
                    masterCredential = credential,
                    challengeResponseRetriever = NO_HARDWARE_KEY,
                    readOnly = readOnly,
                    allowUserVerification = false,
                    cacheDirectory = workDir,
                    limits = limits,
                    fixDuplicateUUID = false,
                    progressTaskUpdater = null,
                )
            }
            this.db = database
            this.store = store
            this.openedStamp = stamp
            this.backedUpThisSession = false
            this.dirty = false
            this.conflict = false
        } catch (e: Throwable) {
            wipe(database)
            this.db = null
            this.store = null
            throw map(e)
        } finally {
            credential.clear()
        }
    }

    /** Wipes everything from memory (and the engine's attachment cache on disk). Unsaved changes are lost; there normally are none. */
    @Synchronized
    fun lock() {
        db?.let { wipe(it) }
        db = null
        store = null
        openedStamp = null
        dirty = false
        conflict = false
        backedUpThisSession = false
    }

    @Synchronized
    fun status(): VaultStatus = VaultStatus(db != null, dirty, conflict, db?.isReadOnly == true)

    // ---------------------------------------------------------------- backups (E1.16, D94)

    /** The earlier versions of the open vault that were kept before a save replaced them (D36), newest first. */
    @Synchronized
    fun backups(): List<BackupInfo> {
        requireDb()
        val st = store ?: throw VaultException(VaultError.LOCKED, "The vault is locked")
        return VaultBackups.list(st.backupDir).reversed().map { BackupInfo(it.name, it.lastModified(), it.length()) }
    }

    /** The two signature words every KDBX file starts with (the header reader alone would call a text file "unsupported"). */
    private fun startsLikeKeepass(file: File): Boolean = file.inputStream().use { input ->
        val b = ByteArray(8)
        var n = 0
        while (n < b.size) {
            val r = input.read(b, n, b.size - n)
            if (r < 0) break
            n += r
        }
        fun word(at: Int): UInt = (0..3).fold(0u) { acc, i -> acc or ((b[at + i].toUInt() and 0xFFu) shl (8 * i)) }
        n == b.size && DatabaseHeaderKDBX.matchesHeader(word(0), word(4))
    }

    /** Replaces the vault with a kept version, then locks (see [restore]). */
    @Synchronized
    fun restoreBackup(id: String) {
        val st = store ?: throw VaultException(VaultError.LOCKED, "The vault is locked")
        val kept = VaultBackups.list(st.backupDir).firstOrNull { it.name == id } // only a real backup of this vault: the id is never used as a path
            ?: throw VaultException(VaultError.NOT_FOUND, "That saved version is gone")
        restore { kept.inputStream() }
    }

    /** Replaces the vault with the KeePass file [source], then locks (see [restore]). */
    @Synchronized
    fun restoreFromFile(source: VaultStore) {
        restore { source.openInput() }
    }

    /**
     * The version being replaced is kept as a backup first (so a restore can be undone, D94). The new content is copied into a private file and checked
     * (a KeePass header the engine accepts, and its key-derivation memory within the limits) BEFORE the vault file is touched; then it is copied over the
     * vault. The vault is locked afterwards: the restored file has the master password and key file of its own time, and the open session would be stale.
     */
    private fun restore(open: () -> java.io.InputStream) {
        requireWritable()
        val st = store ?: throw VaultException(VaultError.LOCKED, "The vault is locked")
        workDir.mkdirs()
        val tmp = File(workDir, "restore-${System.nanoTime()}.tmp")
        try {
            open().use { input -> tmp.outputStream().use { out -> input.copyTo(out) } }
            if (!startsLikeKeepass(tmp)) throw VaultException(VaultError.NOT_A_VAULT, "This is not a valid KeePass file, or it is damaged")
            tmp.inputStream().use { input ->
                val probe = DatabaseKDBX()
                DatabaseHeaderKDBX(probe).loadFromFile(input)
                probe.kdfEngine?.checkLimits(limits)
            }
            VaultBackups.backup(st, force = true)
            tmp.inputStream().use { input -> st.openOutput().use { out -> input.copyTo(out) } }
        } catch (e: Throwable) {
            throw map(e)
        } finally {
            tmp.delete()
        }
        lock()
    }

    @Synchronized
    fun info(): VaultInfo {
        val d = requireDb()
        val root = d.rootGroup ?: throw VaultException(VaultError.INTERNAL, "The vault has no root folder")
        var count = 0
        walk(root, binId(d)) { count++ }
        return VaultInfo(
            name = d.name,
            entryCount = count,
            cipher = d.getEncryptionAlgorithmName(),
            formatVersion = d.version,
            rootId = idOf(root.nodeId),
            recycleBinId = binId(d),
        )
    }

    // ---------------------------------------------------------------- reading

    /** [groupId] null = the root folder. */
    @Synchronized
    fun list(groupId: String?): GroupListing {
        val d = requireDb()
        val group = group(d, groupId)
        return GroupListing(
            group = ref(group),
            path = pathOf(group),
            groups = group.getChildGroups().map { ref(it) }.sortedBy { it.name.lowercase() },
            entries = group.getChildEntries().map { summary(it) }.sortedBy { it.title.lowercase() },
        )
    }

    /** Case-insensitive; every word must appear in the title, user name, address or notes. The recycle bin is not searched. */
    @Synchronized
    fun search(query: String): List<EntrySummary> {
        val d = requireDb()
        val words = query.lowercase().split(' ', '\t').filter { it.isNotEmpty() }
        if (words.isEmpty()) return emptyList()
        val root = d.rootGroup ?: return emptyList()
        val found = ArrayList<EntrySummary>()
        walk(root, binId(d)) { e ->
            val haystack = "${e.title}\n${e.username}\n${e.url}\n${e.notes}".lowercase()
            if (words.all { haystack.contains(it) }) found.add(summary(e))
        }
        return found.sortedBy { it.title.lowercase() }
    }

    /**
     * The entries to offer for a login field (Autofill, E1.19, D100): when Android names the web address ([webDomain]) the entries whose address is that site
     * or a parent domain of it ([SiteMatch]), exact matches first; otherwise (a native app) the entries that store [packageName] as an app link, either as
     * "AndroidApp" fields (KeePassDX) or as an `androidapp://` address (Keepass2Android). The recycle bin is not searched; at most [MAX_MATCHES] come back.
     */
    @Synchronized
    fun matches(webDomain: String, packageName: String): List<EntrySummary> {
        val d = requireDb()
        val site = SiteMatch.hostOf(webDomain)
        if (site == null && packageName.isBlank()) return emptyList()
        val root = d.rootGroup ?: return emptyList()
        val found = ArrayList<Pair<Int, EntrySummary>>()
        walk(root, binId(d)) { e ->
            val rank = when {
                site != null -> SiteMatch.level(e.url, site)
                isAppLinkTo(e, packageName) -> SiteMatch.EXACT
                else -> SiteMatch.NONE
            }
            if (rank != SiteMatch.NONE) found.add(rank to summary(e))
        }
        return found.sortedWith(compareByDescending<Pair<Int, EntrySummary>> { it.first }.thenBy { it.second.title.lowercase() }).take(MAX_MATCHES).map { it.second }
    }

    private fun isAppLinkTo(e: Entry, packageName: String): Boolean =
        e.url.trim() == "$APP_URL_PREFIX$packageName" || e.getExtraFields().any { isAppField(it.name) && it.protectedValue.toString() == packageName }

    /**
     * Entries that store [packageName] as an app link (E1.14, D32): the custom field "AndroidApp", "AndroidApp1", ... that KeePassDX writes.
     * The recycle bin is not searched. A blank package name finds nothing.
     */
    @Synchronized
    fun forApp(packageName: String): List<EntrySummary> {
        val d = requireDb()
        if (packageName.isBlank()) return emptyList()
        val root = d.rootGroup ?: return emptyList()
        val found = ArrayList<EntrySummary>()
        walk(root, binId(d)) { e ->
            if (e.getExtraFields().any { isAppField(it.name) && it.protectedValue.toString() == packageName }) found.add(summary(e))
        }
        return found.sortedBy { it.title.lowercase() }
    }

    /** The summaries of [ids] in the same order; ids that do not exist any more (or are in the recycle bin) are left out. For the picker's "recent" list. */
    @Synchronized
    fun summaries(ids: List<String>): List<EntrySummary> {
        val d = requireDb()
        val bin = d.recycleBin
        val out = ArrayList<EntrySummary>(ids.size)
        for (id in ids) {
            val e = try {
                entryById(d, id)
            } catch (_: VaultException) {
                continue
            }
            if (bin != null && isUnder(e, bin)) continue
            out.add(summary(e))
        }
        return out
    }

    @Synchronized
    fun entry(id: String): EntryDetail {
        val d = requireDb()
        return detailOf(d, entryById(d, id))
    }

    private fun detailOf(d: DatabaseInfo, e: Entry): EntryDetail = EntryDetail(
        summary = summary(e),
        notes = e.notes,
        fields = e.getExtraFields().filter { it.name != OTP_FIELD }.map { f ->
            val protect = f.protectedValue.isProtected
            FieldItem(f.name, if (protect) null else f.protectedValue.toString(), protect)
        },
        created = e.creationTime.toMilliseconds(),
        expires = if (e.expires) e.expiryTime.toMilliseconds() else null,
        historyCount = if (e.isHistoric()) 0 else e.getHistory().size,
        attachments = e.getAttachments(d.attachmentPool, false).map { AttachmentItem(it.name, it.binaryData.getSize()) }.sortedBy { it.name.lowercase() },
        otp = otpKindOf(e),
    )

    // ---------------------------------------------------------------- older versions of an entry, moving, restoring (E1.24)

    private fun versionOf(e: Entry, index: Int): Entry = e.getHistory().getOrNull(index) ?: throw VaultException(VaultError.NOT_FOUND, "That older version is gone")

    /** The older versions of the entry, newest first. */
    @Synchronized
    fun history(id: String): List<HistoryItem> =
        entryById(requireDb(), id).getHistory().mapIndexed { i, h ->
            HistoryItem(i, h.lastModificationTime.toMilliseconds(), h.title.ifBlank { h.username.ifBlank { h.url } }, h.username)
        }.sortedByDescending { it.modified }

    /** One older version for reading (no password in it, see [historyPassword]). */
    @Synchronized
    fun historyEntry(id: String, index: Int): EntryDetail {
        val d = requireDb()
        return detailOf(d, versionOf(entryById(d, id), index))
    }

    @Synchronized
    fun historyPassword(id: String, index: Int): CharArray = versionOf(entryById(requireDb(), id), index).password.copyOf()

    /**
     * Makes the older version the entry's current one, the way KeePassDX does it: the normal update, so what the entry was until now goes into the history first.
     * The attached files stay as they are (only the fields come back).
     */
    @Synchronized
    fun restoreVersion(id: String, index: Int): Change {
        val d = requireWritable()
        val old = entryById(d, id)
        val version = versionOf(old, index)
        val updated = Entry(old)
        updated.removeAllFields()
        updated.addExtraFields(version.getExtraFields().map { Field(it.name, ProtectedString(it.protectedValue.isProtected, it.protectedValue.toString())) })
        updated.title = version.title
        updated.username = version.username
        updated.password = version.password.copyOf()
        updated.url = version.url
        updated.notes = version.notes
        updated.addParentFrom(old)
        updated.clearHistory()
        old.getHistory().forEach { updated.addEntryToHistory(it) }
        updated.touch(modified = true, touchParents = true)
        updated.addEntryToHistory(Entry(old, copyHistory = false))
        d.removeOldestEntryHistory(updated, d.attachmentPool)
        d.updateEntry(updated)
        return changed(id)
    }

    /** Every folder, the root first, sub-folders by name; the recycle bin and what is inside it are left out. */
    @Synchronized
    fun folders(): List<FolderItem> {
        val d = requireDb()
        val root = d.rootGroup ?: throw VaultException(VaultError.INTERNAL, "The vault has no root folder")
        val bin = binId(d)
        val out = ArrayList<FolderItem>()
        fun walkFolders(g: Group, depth: Int) {
            out.add(FolderItem(idOf(g.nodeId), g.title, depth))
            g.getChildGroups().filter { idOf(it.nodeId) != bin }.sortedBy { it.title.lowercase() }.forEach { walkFolders(it, depth + 1) }
        }
        walkFolders(root, 0)
        return out
    }

    /** Out of the recycle bin and back into the folder the entry was deleted from; the root when that folder no longer exists (or is itself in the bin). */
    @Synchronized
    fun restoreEntry(id: String): Change {
        val d = requireWritable()
        val entry = entryById(d, id)
        val bin = binId(d)
        val previous = entry.previousParentGroup
        val back = if (previous.mostSignificantBits == 0L && previous.leastSignificantBits == 0L) null else d.getGroupById(NodeIdUUID(previous))
        val target = back?.takeIf { !isInBin(it, bin) } ?: d.rootGroup ?: throw VaultException(VaultError.INTERNAL, "The vault has no root folder")
        entry.touch(modified = true, touchParents = true)
        d.moveEntryTo(entry, target)
        return changed(id)
    }

    private fun isInBin(g: Group, bin: String?): Boolean {
        if (bin == null) return false
        var current: Group? = g
        while (current != null) {
            if (idOf(current.nodeId) == bin) return true
            current = current.parent
        }
        return false
    }

    /**
     * Writes the decrypted attached file [name] of the entry to [dest] (the place the owner picked, E1.17). The only moment an attachment leaves the vault in
     * the clear; it goes straight from the vault process to that place.
     */
    @Synchronized
    fun saveAttachment(entryId: String, name: String, dest: Uri) {
        val d = requireDb()
        val attachment = entryById(d, entryId).getAttachments(d.attachmentPool, false).firstOrNull { it.name == name }
            ?: throw VaultException(VaultError.NOT_FOUND, "That attached file is gone")
        try {
            attachment.binaryData.getUnGzipInputDataStream(d.binaryCache).use { input ->
                streams.output(dest).use { out -> input.copyTo(out) }
            }
        } catch (e: Throwable) {
            throw map(e)
        }
    }

    /**
     * The current one-time code of the entry (E1.18), or null when the entry has none. The secret stays inside the vault process: only the short-lived code
     * is returned. Counter-based codes are shown for their stored counter and are not advanced here.
     */
    @Synchronized
    fun otpCode(id: String): OtpCode? {
        val element = entryById(requireDb(), id).getOtpElement() ?: return null
        try {
            return Otp.codeOf(element)
        } finally {
            element.clear()
        }
    }

    /**
     * Checks what the owner typed or pasted as the one-time code key (an `otpauth://` link or a bare secret key) and returns the code it gives right now, so the
     * edit screen can show that the key works before saving. Throws INVALID with a message that says what is wrong. Nothing is stored.
     */
    @Synchronized
    fun otpCheck(text: String): OtpCode {
        requireDb()
        val element = Otp.parseInput(text)
        try {
            return Otp.codeOf(element) ?: throw VaultException(VaultError.INVALID, "This is not a valid secret key")
        } finally {
            element.clear()
        }
    }

    /** The stored password. The caller should wipe the array after use. */
    @Synchronized
    fun password(id: String): CharArray = entryById(requireDb(), id).password.copyOf()

    @Synchronized
    fun fieldValue(id: String, name: String): String? =
        entryById(requireDb(), id).getExtraFields().firstOrNull { it.name == name }?.protectedValue?.toString()

    // ---------------------------------------------------------------- changing (each call saves, D36)

    @Synchronized
    fun saveEntry(draft: EntryDraft): Change {
        val d = requireWritable()
        checkFields(draft.fields)
        val parent = group(d, draft.groupId)
        val otp = otpFieldFor(d, draft) // checked first: an unusable key leaves the entry untouched
        val added = readNewAttachments(d, draft.newAttachments) // read first: a file that cannot be read leaves the entry untouched
        return try {
            saveChecked(d, draft, parent, added, otp)
        } catch (e: Throwable) {
            added.forEach { d.removeBinaryIfNotUsed(it.binaryData, clearCache = true) }
            throw e
        }
    }

    private fun saveChecked(d: DatabaseInfo, draft: EntryDraft, parent: Group, added: List<Attachment>, otp: Field?): Change {
        return if (draft.id == null) {
            val entry = d.createEntry() ?: throw VaultException(VaultError.INTERNAL, "The engine could not create an entry")
            fill(entry, draft, keepFrom = null, otp)
            applyAttachments(d, entry, added, emptySet())
            entry.touch(modified = true, touchParents = true)
            parent.touch(modified = true, touchParents = true)
            d.addEntryTo(entry, parent)
            changed(idOf(entry.nodeId))
        } else {
            val old = entryById(d, draft.id)
            val updated = Entry(old) // a clone, like KeePassDX: the old one goes into the history
            fill(updated, draft, keepFrom = old, otp)
            val dropped = applyAttachments(d, updated, added, draft.removeAttachments.toSet())
            updated.addParentFrom(old)
            updated.clearHistory()
            old.getHistory().forEach { updated.addEntryToHistory(it) }
            updated.touch(modified = true, touchParents = true)
            updated.addEntryToHistory(Entry(old, copyHistory = false))
            d.removeOldestEntryHistory(updated, d.attachmentPool)
            d.updateEntry(updated)
            if (idOf(parent.nodeId) != idOf(old.parent?.nodeId ?: parent.nodeId)) {
                d.moveEntryTo(entryById(d, draft.id), parent) // the form also lets the owner pick another folder
            }
            dropped.forEach { d.removeBinaryIfNotUsed(it, clearCache = false) } // still used by the entry's history? then it stays there (like KeePassDX)
            changed(draft.id)
        }
    }

    /**
     * Reads the picked files into the engine's attachment store (E1.17, D97: at most [MAX_ATTACHMENT_BYTES] each, not empty, named). On any problem the files
     * read so far are thrown away again and nothing else was touched.
     */
    private fun readNewAttachments(d: DatabaseInfo, files: List<NewAttachment>): List<Attachment> {
        if (files.isEmpty()) return emptyList()
        if (!d.allowMultipleAttachments) throw VaultException(VaultError.UNSUPPORTED, "This vault format cannot hold several attached files")
        val made = ArrayList<Attachment>()
        val names = HashSet<String>()
        try {
            for (f in files) {
                val name = f.name.trim()
                if (name.isEmpty()) throw VaultException(VaultError.INVALID, "An attached file needs a name")
                if (!names.add(name)) throw VaultException(VaultError.INVALID, "Two attached files have the same name: $name")
                val binary = d.buildNewBinaryAttachment() ?: throw VaultException(VaultError.INTERNAL, "The engine could not store a file")
                made.add(Attachment(name, binary)) // listed first, so the clean-up below also covers a half-read one
                var total = 0L
                streams.input(f.uri).use { input ->
                    binary.getGzipOutputDataStream(d.binaryCache).use { out ->
                        val buffer = ByteArray(64 * 1024)
                        while (true) {
                            val n = input.read(buffer)
                            if (n < 0) break
                            total += n
                            if (total > MAX_ATTACHMENT_BYTES) throw VaultException(VaultError.TOO_BIG, "$name is bigger than the limit of ${MAX_ATTACHMENT_BYTES / (1024 * 1024)} MB")
                            out.write(buffer, 0, n)
                        }
                    }
                }
                if (total == 0L) throw VaultException(VaultError.INVALID, "$name is empty")
            }
            return made
        } catch (e: Throwable) {
            made.forEach { d.removeBinaryIfNotUsed(it.binaryData, clearCache = true) }
            throw map(e)
        }
    }

    /**
     * The entry's attachments after an edit: what it had, minus [remove], minus any with the same name as a new one, plus [added]. Returns the stored files that
     * are no longer attached to this entry (their data is dropped once nothing else, such as the entry's history, uses them).
     */
    private fun applyAttachments(d: DatabaseInfo, entry: Entry, added: List<Attachment>, remove: Set<String>): List<com.kunzisoft.keepass.database.element.binary.BinaryData> {
        if (added.isEmpty() && remove.isEmpty()) return emptyList()
        val replaced = added.map { it.name }.toSet()
        val before = entry.getAttachments(d.attachmentPool, false)
        val keep = before.filter { it.name !in remove && it.name !in replaced }
        val dropped = before.filter { it.name in remove || it.name in replaced }.map { it.binaryData }
        entry.removeAllAttachments()
        keep.forEach { entry.putAttachment(it, d.attachmentPool) }
        added.forEach { entry.putAttachment(it, d.attachmentPool) }
        return dropped
    }

    /** Recycle bin when the vault has one and the entry is not in it yet, otherwise gone for good. */
    @Synchronized
    fun deleteEntry(id: String): Change {
        val d = requireWritable()
        val entry = entryById(d, id)
        recycleOrDelete(d, entry)
        return changed(id)
    }

    /** Into the recycle bin (remembering the folder, so a restore goes back there) when the vault has one and the entry is not in it, otherwise gone for good. */
    private fun recycleOrDelete(d: DatabaseInfo, entry: Entry) {
        val oldParent = entry.parent
        entry.touch(modified = true, touchParents = true)
        if (d.isRecycleBinEnabled) d.ensureRecycleBinExists(RECYCLE_BIN_NAME)
        if (d.canRecycle(entry)) {
            d.recycle(entry, RECYCLE_BIN_NAME)
            entry.setPreviousParentGroup(oldParent)
            entry.touch(modified = true, touchParents = true)
        } else {
            d.deleteEntry(entry)
        }
    }

    // ---------------------------------------------------------------- the vault check (E1.28, D106)

    /** Every login with a password, outside the recycle bin, as the check sees it; [summaries] answers for the ids it finds. */
    private class Checked(val items: List<VaultCheck.Item>, val summaries: Map<String, EntrySummary>)

    private fun checkedLogins(d: DatabaseInfo): Checked {
        val items = ArrayList<VaultCheck.Item>()
        val summaries = HashMap<String, EntrySummary>()
        walk(d.rootGroup ?: return Checked(items, summaries), binId(d)) { e ->
            val secret = fingerprintOf(e.password)
            if (secret.isNotEmpty()) {
                val s = summary(e)
                summaries[s.id] = s
                items.add(VaultCheck.Item(s.id, CsvImport.loginKey(e.title, e.url, e.username), secret, s.modified))
            }
        }
        return Checked(items, summaries)
    }

    // ------------------------------------------------------------------------------------------------------------------------ passkeys (E1.30, D112)

    /**
     * The passkeys stored for [rpId] (the site), narrowed to [credentialIds] when that list is not empty. They are the KeePassXC / KeePassDX "KPEX_PASSKEY_*"
     * fields of an entry. The recycle bin is not searched. NOTE: the engine's Passkey object points at the entry's own arrays, so it is never cleared here.
     */
    @Synchronized
    fun passkeysFor(rpId: String, credentialIds: List<String>): List<PasskeyItem> {
        val d = requireDb()
        val site = rpId.trim().lowercase()
        val root = d.rootGroup
        if (site.isEmpty() || root == null) return emptyList()
        val found = ArrayList<PasskeyItem>()
        walk(root, binId(d)) { e ->
            val p = e.getPasskey()
            if (p != null && p.relyingParty.trim().lowercase() == site && (credentialIds.isEmpty() || p.credentialId in credentialIds)) {
                found.add(PasskeyItem(idOf(e.nodeId), e.title.ifEmpty { p.relyingParty }, p.username.ifEmpty { e.username }, p.credentialId))
            }
        }
        return found.sortedBy { it.title.lowercase() }.take(MAX_MATCHES)
    }

    /** Makes a passkey (ES256), stores it as a new entry in the root folder (one save) and returns the registration JSON for the site. */
    @Synchronized
    fun createPasskey(request: PasskeyCreate): PasskeyCreated {
        val d = requireWritable()
        val rpId = request.rpId.trim().lowercase()
        if (rpId.isEmpty()) throw VaultException(VaultError.INVALID, "The site did not say which site the passkey is for")
        val handle = Passkeys.unb64(request.userId) ?: throw VaultException(VaultError.INVALID, "The account id in the request is not valid")
        if (request.excludeIds.isNotEmpty() && passkeysFor(rpId, request.excludeIds).isNotEmpty()) {
            throw VaultException(VaultError.INVALID, "This vault already has a passkey for this account")
        }
        val root = d.rootGroup ?: throw VaultException(VaultError.INTERNAL, "The vault has no root folder")
        val key = Passkeys.generate()
        val publicKey = key.keyPair.public as java.security.interfaces.ECPublicKey
        val flags = Passkeys.FLAG_UP or (if (request.userVerified) Passkeys.FLAG_UV else 0) or Passkeys.FLAG_BE or Passkeys.FLAG_BS or Passkeys.FLAG_AT
        val authData = Passkeys.authData(rpId, flags, Passkeys.attestedData(key.credentialId, publicKey))
        val json = Passkeys.registrationJson(key.credentialId, publicKey, authData, request.clientDataJson)
        val userName = request.userName.ifBlank { request.userDisplayName }
        val entry = storePasskey(
            d, root, request.rpName.ifBlank { rpId }, rpId, userName, Passkeys.pemOf(key.keyPair.private), Passkeys.b64(key.credentialId), Passkeys.b64(handle), "", emptyList(),
        )
        val id = idOf(entry.nodeId)
        changed(idOf(root.nodeId))
        return PasskeyCreated(id, json)
    }

    /**
     * Adds a passkey entry to [group] (no password; the KeePassXC / KeePassDX "KPEX_PASSKEY_*" fields and the "Passkey" tag, so it opens in those apps too). The
     * caller saves. The private key [pem], [credentialId] and [userHandle] are written as protected fields, site and user name as plain ones.
     */
    private fun storePasskey(
        d: DatabaseInfo, group: Group, title: String, rpId: String, userName: String, pem: String, credentialId: String, userHandle: String, notes: String,
        apps: List<String>,
    ): Entry {
        val fields = listOf(
            FieldItem(PasskeyEntryFields.FIELD_USERNAME, userName, false),
            FieldItem(PasskeyEntryFields.FIELD_PRIVATE_KEY, pem, true),
            FieldItem(PasskeyEntryFields.FIELD_CREDENTIAL_ID, credentialId, true),
            FieldItem(PasskeyEntryFields.FIELD_USER_HANDLE, userHandle, true),
            FieldItem(PasskeyEntryFields.FIELD_RELYING_PARTY, rpId, false),
            FieldItem(PasskeyEntryFields.FIELD_FLAG_BE, "1", false),
            FieldItem(PasskeyEntryFields.FIELD_FLAG_BS, "1", false),
        ) + apps.mapIndexed { n, pkg -> FieldItem(if (n == 0) APP_FIELD else APP_FIELD + n, pkg, false) }
        val draft = EntryDraft(null, idOf(group.nodeId), title, userName, null, "https://$rpId", notes, fields)
        val entry = d.createEntry() ?: throw VaultException(VaultError.INTERNAL, "The engine could not create an entry")
        fill(entry, draft, keepFrom = null, otp = null)
        val tags = entry.tags
        tags.put(PasskeyEntryFields.PASSKEY_TAG)
        entry.tags = tags
        entry.touch(modified = true, touchParents = true)
        group.touch(modified = true, touchParents = true)
        d.addEntryTo(entry, group)
        return entry
    }

    /** Signs a sign-in with the passkey of [entryId] and returns the authentication JSON (the private key stays in this process). */
    @Synchronized
    fun signPasskey(entryId: String, clientDataHash: ByteArray, clientDataJson: ByteArray?, userVerified: Boolean): String {
        val d = requireDb()
        val entry = entryById(d, entryId)
        val passkey = entry.getPasskey() ?: throw VaultException(VaultError.NOT_FOUND, "This entry has no passkey")
        val key = Passkeys.privateKeyOf(passkey.privateKeyPem) ?: throw VaultException(VaultError.INVALID, "The private key of this passkey cannot be read")
        val credentialId = Passkeys.unb64(passkey.credentialId) ?: throw VaultException(VaultError.INVALID, "The credential id of this passkey is not valid")
        val handle = Passkeys.unb64(passkey.userHandle)
        val flags = Passkeys.FLAG_UP or (if (userVerified) Passkeys.FLAG_UV else 0) or
            (if (passkey.backupEligibility != false) Passkeys.FLAG_BE else 0) or (if (passkey.backupState != false) Passkeys.FLAG_BS else 0)
        val authData = Passkeys.authData(passkey.relyingParty.trim().lowercase(), flags)
        val signature = try {
            Passkeys.sign(key, authData, clientDataHash)
        } catch (e: java.security.GeneralSecurityException) {
            throw VaultException(VaultError.INVALID, "This passkey cannot sign: ${e.javaClass.simpleName}", e)
        }
        return Passkeys.authenticationJson(credentialId, authData, signature, handle, clientDataJson)
    }

    /** A fingerprint to compare passwords with (SHA-256 of the UTF-8 text, as hex); "" for no password. The password itself is neither kept nor sent anywhere. */
    private fun fingerprintOf(password: CharArray): String {
        if (password.isEmpty()) return ""
        val buffer = Charsets.UTF_8.encode(java.nio.CharBuffer.wrap(password))
        val bytes = ByteArray(buffer.remaining())
        buffer.get(bytes)
        try {
            val sum = java.security.MessageDigest.getInstance("SHA-256").digest(bytes)
            val hex = CharArray(sum.size * 2)
            for (i in sum.indices) {
                val v = sum[i].toInt() and 0xff
                hex[i * 2] = "0123456789abcdef"[v ushr 4]
                hex[i * 2 + 1] = "0123456789abcdef"[v and 15]
            }
            return String(hex)
        } finally {
            bytes.fill(0)
        }
    }

    /** Copies of the same login, one login with several passwords, one password on several sites (D106). Works on a read-only vault too. */
    @Synchronized
    fun check(): CheckReport {
        val d = requireDb()
        val found = checkedLogins(d)
        val groups = VaultCheck.analyse(found.items)
        fun list(kind: Int, ids: List<List<String>>) = ids.map { g -> CheckGroup(kind, g.mapNotNull { found.summaries[it] }) }
        return CheckReport(found.items.size, list(CheckKind.EXACT, groups.exact) + list(CheckKind.SAME_LOGIN, groups.sameLogin) + list(CheckKind.REUSED, groups.reused))
    }

    /**
     * Moves the extra copies of exact duplicates (same login, same password) to the recycle bin in one save; the newest copy of each stays. Refused when the vault
     * has its recycle bin turned off, because the copies would then be deleted for good. Different passwords for one login are never touched.
     */
    @Synchronized
    fun cleanDuplicates(): CleanResult {
        val d = requireWritable()
        if (!d.isRecycleBinEnabled) throw VaultException(VaultError.INVALID, "The recycle bin of this vault is turned off, so the extra copies would be deleted for good. Nothing was changed.")
        val extra = VaultCheck.analyse(checkedLogins(d).items).extraCopies
        if (extra.isEmpty()) return CleanResult(0, true)
        for (id in extra) recycleOrDelete(d, entryById(d, id))
        return CleanResult(extra.size, changed(null).saved)
    }

    @Synchronized
    fun moveEntry(id: String, groupId: String): Change {
        val d = requireWritable()
        val entry = entryById(d, id)
        val target = group(d, groupId)
        entry.touch(modified = true, touchParents = true)
        d.moveEntryTo(entry, target)
        return changed(id)
    }

    @Synchronized
    fun createGroup(parentId: String, name: String): Change {
        val d = requireWritable()
        val parent = group(d, parentId)
        val clean = checkGroupName(d, name)
        val group = d.createGroup() ?: throw VaultException(VaultError.INTERNAL, "The engine could not create a folder")
        group.title = clean
        group.touch(modified = true, touchParents = true)
        parent.touch(modified = true, touchParents = true)
        d.addGroupTo(group, parent)
        return changed(idOf(group.nodeId))
    }

    @Synchronized
    fun renameGroup(id: String, name: String): Change {
        val d = requireWritable()
        val group = group(d, id)
        if (group.parent == null) throw VaultException(VaultError.INVALID, "The root folder cannot be renamed")
        group.title = checkGroupName(d, name)
        group.touch(modified = true, touchParents = true)
        d.updateGroup(group)
        return changed(id)
    }

    /** Like [deleteEntry]: the folder and everything in it go to the recycle bin, or are removed for good when it is already there. */
    @Synchronized
    fun deleteGroup(id: String): Change {
        val d = requireWritable()
        val group = group(d, id)
        if (group.parent == null) throw VaultException(VaultError.INVALID, "The root folder cannot be deleted")
        if (idOf(group.nodeId) == binId(d)) throw VaultException(VaultError.INVALID, "The recycle bin itself cannot be deleted")
        val oldParent = group.parent
        group.touch(modified = true, touchParents = true)
        if (d.isRecycleBinEnabled) d.ensureRecycleBinExists(RECYCLE_BIN_NAME)
        if (d.canRecycle(group)) {
            d.recycle(group, RECYCLE_BIN_NAME)
            group.setPreviousParentGroup(oldParent)
            group.touch(modified = true, touchParents = true)
        } else {
            d.deleteGroup(group)
        }
        return changed(id)
    }

    /** Removes everything in the recycle bin for good, with ONE save (not one Argon2 save per item). Nothing to do = no change and no save. */
    @Synchronized
    fun emptyRecycleBin(): Change {
        val d = requireWritable()
        val bin = d.recycleBin ?: return Change(null, !dirty)
        val entries = bin.getChildEntries().toList()
        val groups = bin.getChildGroups().toList()
        if (entries.isEmpty() && groups.isEmpty()) return Change(null, !dirty)
        entries.forEach { d.deleteEntry(it) }
        groups.forEach { d.deleteGroup(it) }
        return changed(null)
    }

    // ---------------------------------------------------------------- importing logins from a CSV file (E1.23)

    /**
     * E1.23 (D104): imports the logins of the CSV file [source] (see [CsvImport]) into the folder [folderName] under the root (an existing folder of that name is
     * used, else it is created when the first login needs it) and writes the vault ONCE at the end. A login is skipped when the vault already holds the same login
     * (same site and user name, [CsvImport.loginKey]) with the same password; with a different password it is stored as a new entry whose notes start with a
     * line saying so, so nothing is lost and nothing is replaced. The recycle bin does not count. An unusable file changes nothing (INVALID with a sentence).
     */
    @Synchronized
    fun importLogins(source: Uri, folderName: String): ImportResult {
        val d = requireWritable()
        val clean = checkGroupName(d, folderName)
        return importParsed(d, clean, CsvImport.parse(readImportText(source)))
    }

    /**
     * E1.29 (D111): the same import for what another app hands over through Android's credential transfer (CXF JSON, see [CxfImport]), read from [data] (the
     * pipe the app writes into; it is closed here) with the same limit, folder, same-login check and single save as [importLogins]. Android apps the logins
     * belong to are stored as the "AndroidApp" fields (D32), so the autofill still finds them.
     */
    @Synchronized
    fun importTransfer(data: java.io.InputStream, folderName: String): ImportResult {
        try {
            val d = requireWritable()
            val clean = checkGroupName(d, folderName)
            return importParsed(d, clean, CxfImport.parse(readLimited { data }))
        } finally {
            try {
                data.close()
            } catch (e: IOException) {
                // nothing left to do
            }
        }
    }

    private fun importParsed(d: DatabaseInfo, clean: String, parsed: CsvImport.Parsed): ImportResult {
        parsed.problem?.let { throw VaultException(VaultError.INVALID, it) }
        val root = d.rootGroup ?: throw VaultException(VaultError.INTERNAL, "The vault has no root folder")
        val bin = binId(d)
        // What the vault holds now, by login: the passwords it has for it (only kept in memory for this call).
        val known = HashMap<String, MutableSet<String>>()
        val knownPasskeys = HashSet<String>() // "site|credential id" of the passkeys the vault holds
        walk(root, bin) { e ->
            val passkey = e.getPasskey()
            if (passkey != null) knownPasskeys.add(passkey.relyingParty.trim().lowercase() + "|" + passkey.credentialId)
            // A passkey entry without a password holds no password to compare, so it never makes a login of the same site and user "different".
            if (passkey == null || e.password.isNotEmpty()) known.getOrPut(CsvImport.loginKey(e.title, e.url, e.username)) { HashSet() }.add(String(e.password))
        }
        var target: Group? = root.getChildGroups().firstOrNull { it.title.equals(clean, ignoreCase = true) && idOf(it.nodeId) != bin }
        /** The import folder, created when the first entry needs it. */
        fun importFolder(): Group = target ?: d.createGroup()?.also {
            it.title = clean
            it.touch(modified = true, touchParents = true)
            root.touch(modified = true, touchParents = true)
            d.addGroupTo(it, root)
            target = it
        } ?: throw VaultException(VaultError.INTERNAL, "The engine could not create a folder")
        var passkeysAdded = 0
        var passkeysSkipped = 0
        var added = 0
        var keptBoth = 0
        var skipped = 0
        var failed = 0
        var codesDropped = 0
        for (login in parsed.logins) {
            val key = CsvImport.loginKey(login.title, login.url, login.username)
            val stored = known[key]
            if (stored != null && (login.password.isEmpty() || login.password in stored)) {
                skipped++
                continue
            }
            try {
                val group = importFolder()
                val notes = if (stored == null) login.notes else IMPORT_NOTE + (if (login.notes.isEmpty()) "" else "\n\n" + login.notes)
                val appFields = login.apps.mapIndexed { n, pkg -> FieldItem(if (n == 0) APP_FIELD else APP_FIELD + n, pkg, false) }
                val draft = EntryDraft(null, idOf(group.nodeId), login.title, login.username, login.password, login.url, notes, appFields, otp = login.otp)
                val otp = try {
                    otpFieldFor(d, draft)
                } catch (e: VaultException) {
                    if (e.code != VaultError.INVALID) throw e
                    codesDropped++
                    null
                }
                val entry = d.createEntry() ?: throw VaultException(VaultError.INTERNAL, "The engine could not create an entry")
                fill(entry, draft, keepFrom = null, otp)
                entry.touch(modified = true, touchParents = true)
                group.touch(modified = true, touchParents = true)
                d.addEntryTo(entry, group)
                known.getOrPut(key) { HashSet() }.add(login.password)
                if (stored == null) added++ else keptBoth++
            } catch (e: VaultException) {
                if (e.code == VaultError.LOCKED || e.code == VaultError.READ_ONLY) throw e
                failed++
            } catch (e: Exception) {
                failed++
            }
        }
        for (passkey in parsed.passkeyItems) {
            val pkKey = passkey.rpId + "|" + passkey.credentialId
            if (pkKey in knownPasskeys) {
                passkeysSkipped++
                continue
            }
            try {
                storePasskey(d, importFolder(), passkey.title, passkey.rpId, passkey.username, passkey.privateKeyPem, passkey.credentialId, passkey.userHandle, passkey.notes, passkey.apps)
                knownPasskeys.add(pkKey)
                passkeysAdded++
            } catch (e: VaultException) {
                if (e.code == VaultError.LOCKED || e.code == VaultError.READ_ONLY) throw e
            } catch (e: Exception) {
                // counted as "not stored" (what is left of the passkeys found)
            }
        }
        val anything = added + keptBoth + passkeysAdded > 0
        val saved = if (anything) changed(target?.let { idOf(it.nodeId) }).saved else true
        return ImportResult(
            format = parsed.format, added = added, keptBoth = keptBoth, skipped = skipped, notLogins = parsed.notLogins, noPassword = parsed.noPassword,
            failed = failed, codesDropped = codesDropped, groupId = if (anything) target?.let { idOf(it.nodeId) } else null, saved = saved,
            passkeys = parsed.passkeys, passkeysAdded = passkeysAdded, passkeysSkipped = passkeysSkipped,
        )
    }

    /** The text of the picked CSV file or of the transfer, at most [MAX_IMPORT_BYTES] (TOO_BIG above that). */
    private fun readImportText(source: Uri): String = readLimited { streams.input(source) }

    private fun readLimited(open: () -> java.io.InputStream): String {
        try {
            open().use { input ->
                val out = java.io.ByteArrayOutputStream()
                val buffer = ByteArray(64 * 1024)
                var total = 0L
                while (true) {
                    val n = input.read(buffer)
                    if (n < 0) break
                    total += n
                    if (total > MAX_IMPORT_BYTES) throw VaultException(VaultError.TOO_BIG, "The file is bigger than the limit of ${MAX_IMPORT_BYTES / (1024 * 1024)} MB")
                    out.write(buffer, 0, n)
                }
                return String(out.toByteArray(), Charsets.UTF_8)
            }
        } catch (e: Throwable) {
            throw map(e)
        }
    }

    // ---------------------------------------------------------------- saving and the "file changed elsewhere" question (D50)

    /** Tries again to write pending changes, for instance after a write error. A pending conflict stays a conflict. */
    @Synchronized
    fun retrySave(): Change {
        requireDb()
        return if (dirty) Change(null, persist()) else Change(null, true)
    }

    /**
     * The owner's answer to the D50 question. MERGE and KEEP_FILE need the master password again because the other copy has to be read
     * (the session does not keep it). OVERWRITE needs nothing.
     */
    @Synchronized
    fun resolve(choice: Int, password: CharArray?, keyFile: ByteArray?): Change {
        val d = requireDb()
        val st = store ?: throw VaultException(VaultError.LOCKED, "The vault is locked")
        if (!conflict) return Change(null, !dirty)
        when (choice) {
            Resolve.OVERWRITE -> writeToStore(null, forceBackup = true) // the other version is kept as a backup first
            Resolve.MERGE -> {
                requireCredential(password, keyFile)
                val credential = MasterCredential(password?.copyOf(), keyFile?.copyOf())
                try {
                    if (!d.isMergeDataAllowed()) throw VaultException(VaultError.UNSUPPORTED, "This file format cannot be merged")
                    st.openInput().use { input -> d.mergeData(input, credential, NO_HARDWARE_KEY, limits, null) }
                } catch (e: Throwable) {
                    throw map(e)
                } finally {
                    credential.clear()
                }
                writeToStore(null, forceBackup = true)
            }
            Resolve.KEEP_FILE -> open(st, password, keyFile, d.isReadOnly)
            else -> throw VaultException(VaultError.INVALID, "Unknown choice $choice")
        }
        return Change(null, true)
    }

    // ---------------------------------------------------------------- internals

    private fun changed(id: String?): Change {
        dirty = true
        return Change(id, persist())
    }

    /** True = written. False = a conflict is waiting (D50). Throws VaultException on a write error; the change then stays pending. */
    private fun persist(): Boolean {
        val st = store ?: throw VaultException(VaultError.LOCKED, "The vault is locked")
        val now = st.stamp()
        if (conflict || (openedStamp != null && now != null && now != openedStamp)) {
            conflict = true
            return false
        }
        writeToStore(null)
        return true
    }

    /** [credential] only on the very first save of a new vault; afterwards the engine reuses the key it derived when unlocking. */
    private fun writeToStore(credential: MasterCredential?, forceBackup: Boolean = false) {
        val d = requireDb()
        val st = store ?: throw VaultException(VaultError.LOCKED, "The vault is locked")
        val tmp = File(workDir, "save-${System.nanoTime()}.tmp")
        try {
            VaultBackups.backup(st, force = forceBackup || !backedUpThisSession)
            backedUpThisSession = true
            // The engine serializes into `tmp` first and only then copies into the real stream: a failure while encoding never touches the file.
            d.saveData(tmp, { st.openOutput() }, credential, NO_HARDWARE_KEY, limits)
        } catch (e: Throwable) {
            throw map(e)
        } finally {
            tmp.delete()
        }
        openedStamp = st.stamp()
        dirty = false
        conflict = false
    }

    /**
     * KeePassDX checks the key-derivation memory only when SAVING, never when opening, so a vault asking for gigabytes of Argon2 memory
     * would be attempted and could take the phone down. Here the header (no key work yet) is read first and the engine's own check
     * ([limits]) is applied to it: such a vault is refused with TOO_HEAVY instead.
     */
    private fun checkKdfLimits(store: VaultStore) {
        try {
            store.openInput().use { input ->
                val probe = DatabaseKDBX()
                DatabaseHeaderKDBX(probe).loadFromFile(input)
                probe.kdfEngine?.checkLimits(limits)
            }
        } catch (e: KDFMemoryDatabaseException) {
            throw e
        } catch (_: Exception) {
            // not a KDBX file, or unreadable: the real open below reports exactly what is wrong
        }
    }

    private fun requireDb(): DatabaseInfo = db ?: throw VaultException(VaultError.LOCKED, "The vault is locked")

    private fun requireWritable(): DatabaseInfo {
        val d = requireDb()
        if (d.isReadOnly) throw VaultException(VaultError.READ_ONLY, "The vault was opened read-only")
        return d
    }

    private fun requireCredential(password: CharArray?, keyFile: ByteArray?) {
        if ((password == null || password.isEmpty()) && (keyFile == null || keyFile.isEmpty())) {
            throw VaultException(VaultError.INVALID, "A password or a key file is needed")
        }
    }

    private fun wipe(database: DatabaseInfo) {
        try {
            database.clearAndClose(workDir)
        } catch (_: Exception) {
            // best effort: the files are in the app's private cache and are removed again on the next lock
        }
    }

    private fun group(d: DatabaseInfo, id: String?): Group {
        if (id == null) return d.rootGroup ?: throw VaultException(VaultError.INTERNAL, "The vault has no root folder")
        return d.getGroupById(parseGroupId(id)) ?: throw VaultException(VaultError.NOT_FOUND, "Folder not found")
    }

    private fun entryById(d: DatabaseInfo, id: String): Entry {
        val uuid = try {
            UUID.fromString(id)
        } catch (_: IllegalArgumentException) {
            throw VaultException(VaultError.NOT_FOUND, "Entry not found")
        }
        return d.getEntryById(NodeIdUUID(uuid)) ?: throw VaultException(VaultError.NOT_FOUND, "Entry not found")
    }

    private fun isAppField(name: String): Boolean =
        name.startsWith(APP_FIELD) && name.length >= APP_FIELD.length && name.substring(APP_FIELD.length).all { it.isDigit() }

    private fun isUnder(e: Entry, group: Group): Boolean {
        var p: Group? = e.parent
        while (p != null) {
            if (p.nodeId == group.nodeId) return true
            p = p.parent
        }
        return false
    }

    private fun binId(d: DatabaseInfo): String? = d.recycleBin?.let { idOf(it.nodeId) }

    private fun walk(group: Group, skipId: String?, visit: (Entry) -> Unit) {
        group.getChildEntries().forEach(visit)
        for (child in group.getChildGroups()) {
            if (skipId != null && idOf(child.nodeId) == skipId) continue
            walk(child, skipId, visit)
        }
    }

    private fun ref(g: Group) = GroupRef(idOf(g.nodeId), g.title, g.getChildEntries().size, g.getChildGroups().size)

    private fun pathOf(g: Group): List<GroupRef> {
        val path = ArrayList<GroupRef>()
        var current: Group? = g
        while (current != null) {
            path.add(0, ref(current))
            current = current.parent
        }
        return path
    }

    private fun summary(e: Entry): EntrySummary {
        val title = e.title.ifBlank { e.username.ifBlank { e.url } }
        return EntrySummary(
            id = idOf(e.nodeId),
            groupId = e.parent?.let { idOf(it.nodeId) } ?: "",
            title = title,
            username = e.username,
            url = e.url,
            hasPassword = e.password.isNotEmpty(),
            modified = e.lastModificationTime.toMilliseconds(),
            hasOtp = hasUsableOtp(e),
        )
    }

    /** True when the entry has the standard "otp" field and it gives a code (the key is parsed only for the few entries that have the field). */
    private fun hasUsableOtp(e: Entry): Boolean {
        if (e.getExtraFields().none { it.name == OTP_FIELD }) return false
        val kind = otpKindOf(e)
        return kind == OtpKind.TOTP || kind == OtpKind.STEAM
    }

    private fun checkFields(fields: List<FieldItem>) {
        val seen = HashSet<String>()
        for (f in fields) {
            val name = f.name.trim()
            if (name.isEmpty()) throw VaultException(VaultError.INVALID, "A custom field needs a name")
            if (name.lowercase() in STANDARD_FIELDS) throw VaultException(VaultError.INVALID, "\"$name\" is a standard field")
            if (name.lowercase() == OTP_FIELD) throw VaultException(VaultError.INVALID, "\"$name\" holds the one-time code: use the one-time code key instead")
            if (!seen.add(name.lowercase())) throw VaultException(VaultError.INVALID, "Two fields are named \"$name\"")
        }
    }

    private fun checkGroupName(d: DatabaseInfo, name: String): String {
        val clean = name.trim()
        if (clean.isEmpty()) throw VaultException(VaultError.INVALID, "A folder needs a name")
        if (d.groupNamesNotAllowed.contains(clean)) throw VaultException(VaultError.INVALID, "\"$clean\" is not allowed as a folder name")
        return clean
    }

    /**
     * The protected field "otp" the saved entry will hold (E1.18, D98): the stored one when the draft says nothing, none when it is blank, otherwise the typed key
     * checked and written as the standard otpauth link. INVALID when the typed key is unusable.
     */
    private fun otpFieldFor(d: DatabaseInfo, draft: EntryDraft): Field? {
        val typed = draft.otp
        if (typed == null) {
            val stored = draft.id?.let { entryById(d, it) }?.getExtraFields()?.firstOrNull { it.name == OTP_FIELD } ?: return null
            return Field(OTP_FIELD, ProtectedString(true, stored.protectedValue.toString()))
        }
        if (typed.isBlank()) return null
        val element = Otp.parseInput(typed)
        try {
            return Field(OTP_FIELD, ProtectedString(true, Otp.storedValue(element)))
        } finally {
            element.clear()
        }
    }

    /** The [OtpKind] of the one-time code the entry holds (any of the formats the engine reads), 0 = none. */
    private fun otpKindOf(entry: Entry): Int {
        val element = entry.getOtpElement()
        try {
            return Otp.kindOf(element)
        } finally {
            element?.clear()
        }
    }

    /** Writes the draft into [entry]. [keepFrom]: the stored entry, to keep a protected field's value or the password when the draft sends none. [otp]: see [otpFieldFor]. */
    private fun fill(entry: Entry, draft: EntryDraft, keepFrom: Entry?, otp: Field?) {
        val stored = keepFrom?.getExtraFields().orEmpty()
        val fields = draft.fields.map { f ->
            val name = f.name.trim()
            val value = f.value ?: stored.firstOrNull { it.name == name }?.protectedValue?.toString() ?: ""
            Field(name, ProtectedString(f.protect, value))
        }
        // Same order as KeePassDX's saveEntryInfo: drop the custom fields first, then set the standard ones.
        entry.removeAllFields()
        entry.addExtraFields(fields)
        if (otp != null) entry.putExtraField(otp)
        entry.title = draft.title
        entry.username = draft.username
        entry.password = draft.password?.toCharArray() ?: keepFrom?.password ?: CharArray(0)
        entry.url = draft.url
        entry.notes = draft.notes
    }

    private fun map(e: Throwable): VaultException = when (e) {
        is VaultException -> e
        is InvalidCredentialsDatabaseException, is HeaderHmacMismatchException ->
            VaultException(VaultError.WRONG_CREDENTIALS, "Wrong password or key file (or the file is damaged)", e)
        is EmptyKeyDatabaseException -> VaultException(VaultError.INVALID, "A password or a key file is needed", e)
        is FileNotFoundDatabaseException -> VaultException(VaultError.FILE_NOT_FOUND, "The vault file was not found", e)
        is SignatureDatabaseException, is CorruptedDatabaseException, is XMLMalformedDatabaseException, is DuplicateUuidDatabaseException ->
            VaultException(VaultError.NOT_A_VAULT, "This is not a valid KeePass file, or it is damaged", e)
        is VersionDatabaseException, is InvalidAlgorithmDatabaseException, is HardwareKeyDatabaseException ->
            VaultException(VaultError.UNSUPPORTED, "This vault uses a format or key type that is not supported", e)
        is KDFMemoryDatabaseException, is KDFIterationDatabaseException, is KDFParallelismDatabaseException, is NoMemoryDatabaseException ->
            VaultException(VaultError.TOO_HEAVY, "This vault's key settings need more memory than this phone has free right now", e)
        is OutOfMemoryError -> VaultException(VaultError.TOO_HEAVY, "Not enough memory to open this vault", e)
        is DatabaseOutputException -> VaultException(VaultError.IO, "The vault could not be written: ${e.innerMessage ?: ""}".trim(), e)
        is DatabaseException -> VaultException(VaultError.INTERNAL, e.innerMessage ?: e.javaClass.simpleName, e)
        is FileNotFoundException -> VaultException(VaultError.FILE_NOT_FOUND, "The vault file was not found", e)
        is IOException -> VaultException(VaultError.IO, "The vault file could not be read or written: ${e.message ?: ""}".trim(), e)
        else -> VaultException(VaultError.INTERNAL, e.javaClass.simpleName + (e.message?.let { ": $it" } ?: ""), e)
    }

    companion object {
        const val ROOT_NAME = "Root"
        const val RECYCLE_BIN_NAME = "Recycle Bin"

        /** The custom field KeePassDX uses for an Android app link (AppOriginEntryField.APPLICATION_ID_FIELD_NAME); more apps: "AndroidApp1", "AndroidApp2" ... */
        const val APP_FIELD = "AndroidApp"
        private const val APP_URL_PREFIX = "androidapp://"
        /** The most entries one login field is offered (Autofill, E1.19). */
        const val MAX_MATCHES = 10

        /** The biggest file that may be attached to an entry (D97). */
        const val MAX_ATTACHMENT_BYTES = 10L * 1024 * 1024

        /** The biggest CSV file the import reads (E1.23): about 100,000 logins. */
        const val MAX_IMPORT_BYTES = 20L * 1024 * 1024

        /** The first line of the notes of an imported login whose site and user name were already stored with another password (E1.23, D104). */
        const val IMPORT_NOTE = "From import: this site and user name were already stored with a different password."

        /** The engine's own standard field names: a custom field may not use them. */
        private val STANDARD_FIELDS = setOf("title", "username", "password", "url", "notes")
        /** The custom field that holds the one-time code as an otpauth link, as KeePassDX and KeePassXC store it (E1.18). */
        private const val OTP_FIELD = "otp"

        /** Accepts every key-derivation setting. Tests and callers that did their own check use it. */
        val PERMISSIVE = Limits(isMemorySufficient = { _, _ -> true }, parallelism = 1L)

        /** What the benchmark may use on a phone when the caller gives nothing better: 64 MiB, 2 lanes. */
        val DEFAULT_KDF_LIMITS = KdfLimits(memory = 64UL * 1024UL * 1024UL, parallelism = 2L)

        private val NO_HARDWARE_KEY: (HardwareKey, ByteArray?) -> ByteArray = { _, _ -> ByteArray(0) }

        fun idOf(id: NodeId<*>): String = when (id) {
            is NodeIdInt -> "i${id.id}"
            is NodeIdUUID -> id.id.toString()
            else -> id.toVisualString() ?: ""
        }

        fun parseGroupId(id: String): NodeId<*> = try {
            if (id.startsWith("i")) NodeIdInt(id.substring(1).toInt()) else NodeIdUUID(UUID.fromString(id))
        } catch (_: IllegalArgumentException) {
            throw VaultException(VaultError.NOT_FOUND, "Folder not found")
        }
    }
}
