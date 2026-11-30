package com.monsoonscript.vault

import androidx.test.platform.app.InstrumentationRegistry
import com.kunzisoft.keepass.database.crypto.kdf.Limits
import com.kunzisoft.keepass.otp.TokenCalculator
import com.kunzisoft.keepass.otp.TokenCalculator.HashAlgorithm
import org.junit.After
import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertNull
import org.junit.Assert.assertTrue
import org.junit.Assert.fail
import org.junit.Before
import org.junit.Test
import java.io.File

/**
 * E1.13.1, emulator only: the vault session the app will use (VaultSession), tested on real files with the real engine.
 * Covers: create/open/lock, wrong password, entries with protected fields and history, search, recycle bin, folders, read-only,
 * the memory limit, damaged files, backups, and the "file changed elsewhere" question (D50) with all three answers.
 */
class VaultSessionTest {
    private lateinit var dir: File
    private lateinit var file: File
    private val pw get() = "master-pw".toCharArray()
    private val banglaPassword = "pass-বাংলা-য়"

    @Before
    fun setUp() {
        val cache = InstrumentationRegistry.getInstrumentation().targetContext.cacheDir
        dir = File(cache, "vsess-${System.nanoTime()}").also { it.mkdirs() }
        file = File(dir, "v.kdbx")
    }

    @After
    fun tearDown() {
        dir.deleteRecursively()
    }

    private fun store() = FileVaultStore(file, File(dir, "backups"))
    /** Picked files are plain files in these tests (the service uses the content resolver). */
    private val fileStreams = object : UriStreams {
        override fun input(uri: android.net.Uri): java.io.InputStream = File(uri.path!!).inputStream()
        override fun output(uri: android.net.Uri): java.io.OutputStream = File(uri.path!!).outputStream()
    }

    private fun session(limits: Limits = VaultSession.PERMISSIVE) = VaultSession(File(dir, "work"), limits, streams = fileStreams)
    private fun newVault(): VaultSession = session().also { it.create(store(), "Test", pw, null, tune = false) }
    private fun openVault(): VaultSession = session().also { it.open(store(), pw, null) }

    private fun draft(
        title: String,
        group: String,
        id: String? = null,
        password: String? = "secret-$title",
        fields: List<FieldItem> = emptyList(),
        notes: String = "",
    ) = EntryDraft(id, group, title, "user-$title", password, "https://$title.example", notes, fields)

    private fun expectError(code: Int, block: () -> Unit) {
        try {
            block()
            fail("expected VaultException with code $code")
        } catch (e: VaultException) {
            assertEquals("${e.message}", code, e.code)
        }
    }

    private fun titles(s: VaultSession, group: String? = null) = s.list(group).entries.map { it.title }.toSet()

    @Test
    fun createLockAndReopenKeepsEverything() {
        val s = newVault()
        val root = s.info().rootId
        val work = s.createGroup(root, "Work").id!!
        val saved = s.saveEntry(
            draft(
                "Gmail", work, password = banglaPassword, notes = "line1\nline2",
                fields = listOf(FieldItem("Recovery", "1234-5678", true), FieldItem("Pin", "9", false)),
            )
        )
        assertTrue(saved.saved)
        s.lock()
        assertFalse(s.status().unlocked)
        expectError(VaultError.LOCKED) { s.list(null) }

        expectError(VaultError.WRONG_CREDENTIALS) { session().open(store(), "nope".toCharArray(), null) }

        val back = openVault()
        assertTrue(back.status().unlocked)
        assertEquals(setOf("Work", VaultSession.RECYCLE_BIN_NAME), back.list(null).groups.map { it.name }.toSet())
        val summary = back.list(work).entries.single()
        assertEquals("Gmail", summary.title)
        assertEquals("user-Gmail", summary.username)
        assertTrue(summary.hasPassword)
        assertEquals(banglaPassword, String(back.password(summary.id)))
        val detail = back.entry(summary.id)
        assertEquals("line1\nline2", detail.notes)
        val byName = detail.fields.associateBy { it.name }
        assertEquals("9", byName["Pin"]?.value)
        assertNull("a protected value must not be in the detail", byName["Recovery"]?.value)
        assertTrue(byName["Recovery"]?.protect == true)
        assertEquals("1234-5678", back.fieldValue(summary.id, "Recovery"))
        assertEquals(1, back.info().entryCount)
    }

    @Test
    fun editKeepsOldValuesInHistoryAndUnsentSecrets() {
        val s = newVault()
        val root = s.info().rootId
        val id = s.saveEntry(
            draft("Bank", root, fields = listOf(FieldItem("Recovery", "1234", true), FieldItem("Old", "x", false)))
        ).id!!
        assertEquals(0, s.entry(id).historyCount)

        // password null and the protected field's value null = "keep what is stored"
        s.saveEntry(
            draft("Bank 2", root, id = id, password = null, fields = listOf(FieldItem("Recovery", null, true)))
        )
        assertEquals("secret-Bank", String(s.password(id)))
        assertEquals("1234", s.fieldValue(id, "Recovery"))
        assertEquals(listOf("Recovery"), s.entry(id).fields.map { it.name }) // "Old" was removed by the edit
        assertEquals("Bank 2", s.entry(id).summary.title)
        assertEquals(1, s.entry(id).historyCount)

        s.saveEntry(draft("Bank 2", root, id = id, password = "new-secret"))
        assertEquals(2, s.entry(id).historyCount)

        s.lock()
        val back = openVault()
        assertEquals("new-secret", String(back.password(id)))
        assertEquals(2, back.entry(id).historyCount)
        assertTrue(back.entry(id).fields.isEmpty())
    }

    @Test
    fun searchFindsEveryWordCaseInsensitivelyAndSkipsTheRecycleBin() {
        val s = newVault()
        val root = s.info().rootId
        val a = s.saveEntry(draft("Facebook", root, notes = "personal")).id!!
        s.saveEntry(draft("GitHub", root))
        assertEquals(listOf("Facebook"), s.search("FACE").map { it.title })
        assertEquals(listOf("GitHub"), s.search("github user-gith").map { it.title })
        assertEquals(listOf("Facebook"), s.search("personal").map { it.title })
        assertTrue(s.search("zzz").isEmpty())
        assertTrue(s.search("   ").isEmpty())
        s.deleteEntry(a)
        assertTrue(s.search("facebook").isEmpty())
    }

    @Test
    fun deleteMovesToRecycleBinThenRemovesForGood() {
        val s = newVault()
        val info = s.info()
        val bin = info.recycleBinId!!
        val id = s.saveEntry(draft("Temp", info.rootId)).id!!
        s.deleteEntry(id)
        assertEquals(setOf("Temp"), titles(s, bin))
        assertTrue(titles(s, info.rootId).isEmpty())
        s.deleteEntry(id)
        assertTrue(titles(s, bin).isEmpty())
        expectError(VaultError.NOT_FOUND) { s.entry(id) }

        s.lock()
        val back = openVault()
        assertTrue(titles(back, bin).isEmpty())
    }

    @Test
    fun emptyingTheRecycleBinRemovesEverythingInItWithOneSave() {
        val s = newVault()
        val info = s.info()
        val bin = info.recycleBinId!!
        val folder = s.createGroup(info.rootId, "Old").id!!
        val inFolder = s.saveEntry(draft("In folder", folder)).id!!
        val loose = s.saveEntry(draft("Loose", info.rootId)).id!!
        val keep = s.saveEntry(draft("Keep", info.rootId)).id!!
        s.deleteEntry(loose)
        s.deleteGroup(folder)
        assertEquals(setOf("Loose"), titles(s, bin))
        assertEquals(1, s.list(bin).groups.size)

        val change = s.emptyRecycleBin()
        assertTrue(change.saved)
        assertTrue(titles(s, bin).isEmpty())
        assertTrue(s.list(bin).groups.isEmpty())
        expectError(VaultError.NOT_FOUND) { s.entry(loose) }
        expectError(VaultError.NOT_FOUND) { s.entry(inFolder) }
        assertEquals("Keep", s.entry(keep).summary.title)
        assertTrue(s.emptyRecycleBin().saved) // an empty bin is not an error

        s.lock()
        val back = openVault()
        assertTrue(titles(back, bin).isEmpty())
        assertEquals(setOf("Keep"), titles(back, info.rootId))
    }

    @Test
    fun foldersCanBeCreatedRenamedMovedIntoAndDeleted() {
        val s = newVault()
        val root = s.info().rootId
        val a = s.createGroup(root, "A").id!!
        val b = s.createGroup(a, "B").id!!
        s.renameGroup(b, "Banks")
        val e = s.saveEntry(draft("Visa", a)).id!!
        s.moveEntry(e, b)
        assertEquals(setOf("Visa"), titles(s, b))
        assertEquals(3, s.list(b).path.size) // root > A > Banks
        assertEquals("Banks", s.list(b).path.last().name)

        // an edit that names another folder moves the entry too
        s.saveEntry(draft("Visa", a, id = e, password = null))
        assertEquals(setOf("Visa"), titles(s, a))
        assertTrue(titles(s, b).isEmpty())

        expectError(VaultError.INVALID) { s.deleteGroup(root) }
        expectError(VaultError.INVALID) { s.createGroup(root, "   ") }
        expectError(VaultError.INVALID) { s.renameGroup(root, "x") }
        s.deleteGroup(a)
        assertEquals(setOf(VaultSession.RECYCLE_BIN_NAME), s.list(null).groups.map { it.name }.toSet())
        s.lock()
        assertEquals(setOf(VaultSession.RECYCLE_BIN_NAME), openVault().list(null).groups.map { it.name }.toSet())
    }

    @Test
    fun badInputIsRefusedBeforeAnythingIsWritten() {
        val s = newVault()
        val root = s.info().rootId
        expectError(VaultError.INVALID) { s.saveEntry(draft("x", root, fields = listOf(FieldItem("Password", "p", false)))) }
        expectError(VaultError.INVALID) { s.saveEntry(draft("x", root, fields = listOf(FieldItem("  ", "p", false)))) }
        expectError(VaultError.INVALID) {
            s.saveEntry(draft("x", root, fields = listOf(FieldItem("A", "1", false), FieldItem("a", "2", false))))
        }
        expectError(VaultError.NOT_FOUND) { s.list("00000000-0000-0000-0000-000000000000") }
        expectError(VaultError.NOT_FOUND) { s.entry("not-a-uuid") }
        expectError(VaultError.INVALID) { session().create(store(), "x", CharArray(0), null, tune = false) }
        assertTrue(s.list(null).entries.isEmpty())
    }

    @Test
    fun readOnlyRefusesChanges() {
        val writer = newVault()
        writer.saveEntry(draft("One", writer.info().rootId))
        val ro = session()
        ro.open(store(), pw, null, readOnly = true)
        assertTrue(ro.status().readOnly)
        expectError(VaultError.READ_ONLY) { ro.saveEntry(draft("Two", ro.info().rootId)) }
        assertEquals(setOf("One"), titles(ro))
    }

    @Test
    fun aVaultNeedingMoreMemoryThanAllowedIsRefusedNotOpened() {
        newVault()
        val strict = session(Limits(isMemorySufficient = { _, _ -> false }, parallelism = 1L))
        expectError(VaultError.TOO_HEAVY) { strict.open(store(), pw, null) }
        assertFalse(strict.status().unlocked)
    }

    @Test
    fun missingAndDamagedFilesGiveClearErrors() {
        expectError(VaultError.FILE_NOT_FOUND) { session().open(store(), pw, null) }
        file.writeBytes(ByteArray(300) { (it * 7).toByte() })
        expectError(VaultError.NOT_A_VAULT) { session().open(store(), pw, null) }
    }

    @Test
    fun backupsKeepTheLastFiveVersionsAndSkipQuickRepeats() {
        val f = File(dir, "plain.bin")
        val st = FileVaultStore(f, File(dir, "bk"))
        for (i in 1..8) {
            f.writeText("version $i")
            VaultBackups.backup(st, force = true, now = 1_000_000L * i)
        }
        val kept = VaultBackups.list(st.backupDir)
        assertEquals(VaultBackups.KEEP, kept.size)
        assertEquals("version 8", kept.last().readText())
        assertEquals("version 4", kept.first().readText())

        f.writeText("version 9")
        VaultBackups.backup(st, force = false, now = 8_000_000L + 1_000L) // 1 s after the newest: not worth a slot
        assertEquals("version 8", VaultBackups.list(st.backupDir).last().readText())
        VaultBackups.backup(st, force = false, now = 8_000_000L + VaultBackups.MIN_GAP_MS + 1)
        assertEquals("version 9", VaultBackups.list(st.backupDir).last().readText())
    }

    @Test
    fun theFirstSaveOfASessionKeepsTheVersionThatWasJustOpened() {
        val s = newVault()
        s.saveEntry(draft("One", s.info().rootId))
        s.lock()
        val before = file.readBytes()
        val again = openVault()
        again.saveEntry(draft("Two", again.info().rootId))
        val backups = VaultBackups.list(File(dir, "backups"))
        assertTrue(backups.isNotEmpty())
        assertTrue("the newest backup is the file as it was when opened", backups.last().readBytes().contentEquals(before))
    }

    // ------------------------------------------------------------------ E1.17: attachments

    private fun picked(name: String, content: ByteArray): NewAttachment {
        val f = File(dir, "picked-$name").also { it.writeBytes(content) }
        return NewAttachment(name, android.net.Uri.fromFile(f))
    }

    private fun bytes(n: Int, seed: Int = 1) = ByteArray(n) { ((it * 31 + seed) % 251).toByte() }

    private fun saved(s: VaultSession, id: String, name: String): ByteArray {
        val out = File(dir, "out-${System.nanoTime()}")
        s.saveAttachment(id, name, android.net.Uri.fromFile(out))
        return out.readBytes()
    }

    @Test
    fun anAttachedFileSurvivesSavingAndReopeningAndComesBackByteForByte() {
        val s = newVault()
        val data = bytes(50_000)
        val id = s.saveEntry(draft("Docs", s.info().rootId).copy(newAttachments = listOf(picked("codes.pdf", data), picked("note.txt", "hello".toByteArray())))).id!!
        val listed = s.entry(id).attachments
        assertEquals(listOf("codes.pdf", "note.txt"), listed.map { it.name })
        assertTrue(listed.all { it.size > 0 })
        assertTrue(saved(s, id, "codes.pdf").contentEquals(data))
        s.lock()
        val again = openVault()
        assertEquals(listOf("codes.pdf", "note.txt"), again.entry(id).attachments.map { it.name })
        assertTrue(saved(again, id, "codes.pdf").contentEquals(data))
        assertEquals("hello", String(saved(again, id, "note.txt")))
    }

    @Test
    fun editingAnEntryWithoutTouchingAttachmentsKeepsThem() {
        val s = newVault()
        val id = s.saveEntry(draft("Docs", s.info().rootId).copy(newAttachments = listOf(picked("a.bin", bytes(2_000))))).id!!
        s.saveEntry(draft("Docs renamed", s.info().rootId, id = id))
        assertEquals(listOf("a.bin"), s.entry(id).attachments.map { it.name })
        assertTrue(saved(s, id, "a.bin").contentEquals(bytes(2_000)))
    }

    @Test
    fun removingAnAttachmentTakesItAwayAndLeavesTheOthers() {
        val s = newVault()
        val id = s.saveEntry(draft("Docs", s.info().rootId).copy(newAttachments = listOf(picked("a.bin", bytes(1_000)), picked("b.bin", bytes(1_500, 7))))).id!!
        s.saveEntry(draft("Docs", s.info().rootId, id = id).copy(removeAttachments = listOf("a.bin")))
        assertEquals(listOf("b.bin"), s.entry(id).attachments.map { it.name })
        expectError(VaultError.NOT_FOUND) { saved(s, id, "a.bin") }
        s.lock()
        val again = openVault()
        assertEquals(listOf("b.bin"), again.entry(id).attachments.map { it.name })
        assertTrue(saved(again, id, "b.bin").contentEquals(bytes(1_500, 7)))
    }

    @Test
    fun aNewFileWithTheNameOfAnExistingOneReplacesIt() {
        val s = newVault()
        val id = s.saveEntry(draft("Docs", s.info().rootId).copy(newAttachments = listOf(picked("a.bin", bytes(1_000))))).id!!
        s.saveEntry(draft("Docs", s.info().rootId, id = id).copy(newAttachments = listOf(picked("a.bin", bytes(3_000, 9)))))
        assertEquals(1, s.entry(id).attachments.size)
        assertTrue(saved(s, id, "a.bin").contentEquals(bytes(3_000, 9)))
    }

    @Test
    fun aFileOverTheLimitIsRefusedAndNothingChanges() {
        val s = newVault()
        val id = s.saveEntry(draft("Docs", s.info().rootId)).id!!
        val before = file.readBytes()
        val big = picked("big.bin", ByteArray((VaultSession.MAX_ATTACHMENT_BYTES + 1).toInt()))
        expectError(VaultError.TOO_BIG) { s.saveEntry(draft("Docs changed", s.info().rootId, id = id).copy(newAttachments = listOf(big))) }
        assertEquals(setOf("Docs"), titles(s))
        assertTrue(s.entry(id).attachments.isEmpty())
        assertTrue(file.readBytes().contentEquals(before))
        // exactly the limit is fine
        val exact = picked("exact.bin", ByteArray(VaultSession.MAX_ATTACHMENT_BYTES.toInt()) { 7 })
        s.saveEntry(draft("Docs", s.info().rootId, id = id).copy(newAttachments = listOf(exact)))
        assertEquals(listOf("exact.bin"), s.entry(id).attachments.map { it.name })
    }

    @Test
    fun badAttachmentsAreRefusedBeforeAnythingIsTouched() {
        val s = newVault()
        val root = s.info().rootId
        val before = file.readBytes()
        expectError(VaultError.INVALID) { s.saveEntry(draft("X", root).copy(newAttachments = listOf(picked(" ", bytes(10))))) }
        expectError(VaultError.INVALID) { s.saveEntry(draft("X", root).copy(newAttachments = listOf(picked("e.bin", ByteArray(0))))) }
        expectError(VaultError.INVALID) { s.saveEntry(draft("X", root).copy(newAttachments = listOf(picked("d.bin", bytes(10)), picked("d.bin", bytes(11))))) }
        expectError(VaultError.FILE_NOT_FOUND) { s.saveEntry(draft("X", root).copy(newAttachments = listOf(NewAttachment("gone.bin", android.net.Uri.fromFile(File(dir, "does-not-exist")))))) }
        assertTrue("no entry was created", titles(s).isEmpty())
        assertTrue(file.readBytes().contentEquals(before))
    }

    @Test
    fun savingAnAttachmentNeedsAnExistingOneAndAnOpenVault() {
        val s = newVault()
        val id = s.saveEntry(draft("Docs", s.info().rootId).copy(newAttachments = listOf(picked("a.bin", bytes(100))))).id!!
        expectError(VaultError.NOT_FOUND) { saved(s, id, "nope.bin") }
        s.lock()
        expectError(VaultError.LOCKED) { saved(s, id, "a.bin") }
    }

    // ------------------------------------------------------------------ E1.16: the backups screen's engine side

    /** A vault whose file holds "One" and whose backups hold the version before "Two" was added; returns the session that did the second save. */
    private fun vaultWithABackup(): VaultSession {
        val first = newVault()
        first.saveEntry(draft("One", first.info().rootId))
        first.lock()
        val again = openVault()
        again.saveEntry(draft("Two", again.info().rootId)) // the first save of a session keeps the version just opened
        return again
    }

    @Test
    fun backupsAreListedNewestFirstWithTheirSize() {
        val s = vaultWithABackup()
        val list = s.backups()
        assertTrue(list.isNotEmpty())
        assertEquals(list.sortedByDescending { it.time }, list)
        assertEquals(VaultBackups.list(File(dir, "backups")).last().length(), list.first().size)
    }

    @Test
    fun restoringABackupBringsTheOlderVersionBackLocksAndKeepsTheCurrentOneAsABackup() {
        val s = vaultWithABackup()
        assertEquals(setOf("One", "Two"), titles(s))
        val current = file.readBytes()
        s.restoreBackup(s.backups().first().id)
        assertFalse("the restored file has its own master password: the vault locks", s.status().unlocked)
        assertEquals(setOf("One"), titles(openVault()))
        assertTrue("the version that was replaced must be a backup, so a restore can be undone",
            VaultBackups.list(File(dir, "backups")).any { it.readBytes().contentEquals(current) })
    }

    @Test
    fun aBackupIdThatIsNotABackupOfThisVaultIsRefused() {
        val s = vaultWithABackup()
        val before = file.readBytes()
        expectError(VaultError.NOT_FOUND) { s.restoreBackup("../v.kdbx") }
        expectError(VaultError.NOT_FOUND) { s.restoreBackup("nope.bak") }
        assertTrue(s.status().unlocked)
        assertTrue(file.readBytes().contentEquals(before))
    }

    @Test
    fun restoringAPickedKeepassFileReplacesTheVault() {
        val other = File(dir, "other.kdbx")
        val otherStore = FileVaultStore(other, File(dir, "other-backups"))
        session().also {
            it.create(otherStore, "Other", pw, null, tune = false)
            it.saveEntry(draft("FromTheOtherFile", it.info().rootId))
            it.lock()
        }
        val s = newVault()
        s.saveEntry(draft("Mine", s.info().rootId))
        val mine = file.readBytes()
        s.restoreFromFile(otherStore)
        assertFalse(s.status().unlocked)
        assertEquals(setOf("FromTheOtherFile"), titles(openVault()))
        assertTrue("my version is kept as a backup", VaultBackups.list(File(dir, "backups")).any { it.readBytes().contentEquals(mine) })
    }

    @Test
    fun aFileThatIsNotAVaultIsRefusedBeforeAnythingIsTouched() {
        val s = newVault()
        s.saveEntry(draft("Mine", s.info().rootId))
        val before = file.readBytes()
        val junk = File(dir, "junk.kdbx").also { it.writeText("this is not a vault at all, just some text") }
        expectError(VaultError.NOT_A_VAULT) { s.restoreFromFile(FileVaultStore(junk, File(dir, "junk-backups"))) }
        val empty = File(dir, "empty.kdbx").also { it.writeBytes(ByteArray(0)) }
        expectError(VaultError.NOT_A_VAULT) { s.restoreFromFile(FileVaultStore(empty, File(dir, "empty-backups"))) }
        assertTrue("the vault stays open", s.status().unlocked)
        assertTrue("and the file is untouched", file.readBytes().contentEquals(before))
    }

    @Test
    fun restoringNeedsAnOpenWritableVault() {
        val s = vaultWithABackup()
        val id = s.backups().first().id
        s.lock()
        expectError(VaultError.LOCKED) { s.restoreBackup(id) }
        expectError(VaultError.LOCKED) { s.backups() }
        val ro = session()
        ro.open(store(), pw, null, readOnly = true)
        expectError(VaultError.READ_ONLY) { ro.restoreBackup(id) }
        assertTrue(ro.status().unlocked)
    }

    // ------------------------------------------------------------------ D50: the file changed elsewhere

    /** Vault with entry "One", opened twice: [a] saves "Two" (the file changes), then [b]'s change "Three" finds a conflict. */
    private fun conflictScenario(): Pair<VaultSession, VaultSession> {
        val a = newVault()
        a.saveEntry(draft("One", a.info().rootId))
        val b = openVault()
        a.saveEntry(draft("Two", a.info().rootId))
        val change = b.saveEntry(draft("Three", b.info().rootId))
        assertFalse("nothing may be written over a file that changed", change.saved)
        assertTrue(b.status().conflict)
        assertTrue(b.status().dirty)
        assertEquals("the pending change stays in memory (D50)", setOf("One", "Three"), titles(b))
        assertEquals("the file still holds the other version", setOf("One", "Two"), titles(openVault()))
        return a to b
    }

    @Test
    fun conflictMergeKeepsBothSides() {
        val (_, b) = conflictScenario()
        assertTrue(b.resolve(Resolve.MERGE, pw, null).saved)
        assertFalse(b.status().conflict)
        assertEquals(setOf("One", "Two", "Three"), titles(b))
        assertEquals(setOf("One", "Two", "Three"), titles(openVault()))
    }

    @Test
    fun conflictOverwriteKeepsMineAndBacksUpTheOtherVersion() {
        val (_, b) = conflictScenario()
        val otherVersion = file.readBytes()
        assertTrue(b.resolve(Resolve.OVERWRITE, null, null).saved)
        assertEquals(setOf("One", "Three"), titles(openVault()))
        val backups = VaultBackups.list(File(dir, "backups"))
        assertTrue("the overwritten version must be a backup", backups.any { it.readBytes().contentEquals(otherVersion) })
    }

    @Test
    fun conflictKeepFileDropsMyChange() {
        val (_, b) = conflictScenario()
        b.resolve(Resolve.KEEP_FILE, pw, null)
        assertFalse(b.status().conflict)
        assertFalse(b.status().dirty)
        assertEquals(setOf("One", "Two"), titles(b))
    }

    // ---------------------------------------------------------------- Autofill matching (E1.19, D100)

    private fun site(s: VaultSession, title: String, url: String, username: String = "user", fields: List<FieldItem> = emptyList()) =
        s.saveEntry(draft(title, s.info().rootId, fields = fields).copy(url = url, username = username)).id!!

    @Test
    fun matchesFindsEntriesBySiteExactFirstAndSkipsLookAlikesAndTheBin() {
        val s = newVault()
        site(s, "Main", "https://example.com/login")
        site(s, "Www", "https://www.example.com")
        site(s, "Accounts", "https://accounts.example.com")
        site(s, "Other", "https://example.org")
        site(s, "Lookalike", "https://evilexample.com")
        site(s, "No address", "")
        val gone = site(s, "Deleted", "https://example.com")
        s.deleteEntry(gone)
        // on accounts.example.com: the exact entry first, then the parent-domain ones (sorted by title)
        assertEquals(listOf("Accounts", "Main", "Www"), s.matches("accounts.example.com", "com.android.chrome").map { it.title })
        assertEquals(listOf("Main", "Www"), s.matches("www.example.com", "").map { it.title })
        assertTrue(s.matches("nothing.test", "com.android.chrome").isEmpty())
    }

    @Test
    fun matchesUsesTheAppPackageOnlyWhenThereIsNoWebAddress() {
        val s = newVault()
        site(s, "Field", "https://bank.example", fields = listOf(FieldItem("AndroidApp", "com.example.bank", false)))
        site(s, "Link", "androidapp://com.example.bank")
        site(s, "Pro", "androidapp://com.example.bank.pro")
        site(s, "Site", "https://example.com")
        assertEquals(listOf("Field", "Link"), s.matches("", "com.example.bank").map { it.title })
        // a browser names the site: the browser's own package says nothing
        assertEquals(listOf("Site"), s.matches("example.com", "com.example.bank").map { it.title })
        assertTrue(s.matches("", "").isEmpty())
        assertTrue(s.matches("  ", "  ").isEmpty())
    }

    @Test
    fun matchesGivesAtMostTenEntriesAndNeedsAnOpenVault() {
        val s = newVault()
        for (i in 1..12) site(s, "Site %02d".format(i), "https://example.com/$i")
        assertEquals(VaultSession.MAX_MATCHES, s.matches("example.com", "").size)
        s.lock()
        expectError(VaultError.LOCKED) { s.matches("example.com", "") }
    }

    @Test
    fun forAppFindsEntriesByTheirAppLinkAndSkipsTheRecycleBin() {
        val s = newVault()
        val root = s.info().rootId
        val bank = s.saveEntry(draft("Bank", root, fields = listOf(FieldItem("AndroidApp", "com.example.bank", false)))).id!!
        s.saveEntry(draft("Two apps", root, fields = listOf(FieldItem("AndroidApp", "com.other", false), FieldItem("AndroidApp1", "com.example.bank", false))))
        s.saveEntry(draft("Signature only", root, fields = listOf(FieldItem("AndroidApp Signature", "com.example.bank", false))))
        s.saveEntry(draft("Other", root, fields = listOf(FieldItem("AndroidApp", "com.example.bank.pro", false))))
        s.saveEntry(draft("No link", root))
        assertEquals(listOf("Bank", "Two apps"), s.forApp("com.example.bank").map { it.title })
        assertTrue(s.forApp("").isEmpty())
        assertTrue(s.forApp("com.nothing").isEmpty())
        s.deleteEntry(bank)
        assertEquals(listOf("Two apps"), s.forApp("com.example.bank").map { it.title })
    }

    @Test
    fun summariesKeepTheOrderAndDropMissingOrDeletedEntries() {
        val s = newVault()
        val root = s.info().rootId
        val a = s.saveEntry(draft("A", root)).id!!
        val b = s.saveEntry(draft("B", root)).id!!
        val c = s.saveEntry(draft("C", root)).id!!
        assertEquals(listOf("C", "A", "B"), s.summaries(listOf(c, a, b)).map { it.title })
        s.deleteEntry(a)
        assertEquals(listOf("C", "B"), s.summaries(listOf(c, a, "not-an-id", b, "00000000-0000-0000-0000-000000000000")).map { it.title })
        assertTrue(s.summaries(emptyList()).isEmpty())
    }

    @Test
    fun conflictMergeNeedsTheRightPassword() {
        val (_, b) = conflictScenario()
        expectError(VaultError.WRONG_CREDENTIALS) { b.resolve(Resolve.MERGE, "wrong".toCharArray(), null) }
        assertTrue("still waiting for an answer, nothing lost", b.status().conflict)
        assertEquals(setOf("One", "Three"), titles(b))
    }

    // ---------------------------------------------------------------- one-time codes (E1.18)

    /** The secret of the RFC 4226 / 6238 test vectors ("12345678901234567890") and the same in base32. */
    private val rfcSecret = "12345678901234567890".toByteArray()
    private val rfcBase32 = "GEZDGNBVGY3TQOJQGEZDGNBVGY3TQOJQ"

    private fun totpAt(seconds: Long, period: Int = 30, digits: Int = 6): String =
        String(TokenCalculator.formatTokenString(TokenCalculator.getTotpRfc6238Token(rfcSecret, period, seconds, digits, HashAlgorithm.SHA1), digits))

    private fun now() = System.currentTimeMillis() / 1000

    /** The code from [ask] must be the right one for the wall clock (checked before and after the call, so a step change in between is fine). */
    private fun assertCurrent(period: Int, digits: Int, ask: () -> OtpCode): OtpCode {
        val before = now()
        val got = ask()
        val after = now()
        val ok = setOf(totpAt(before, period, digits), totpAt(after, period, digits))
        assertTrue("${got.code} is not one of $ok", got.code in ok)
        assertEquals(period, got.period)
        assertTrue("seconds left ${got.secondsLeft}", got.secondsLeft in 1..period)
        return got
    }

    private fun entryWithCode(s: VaultSession, input: String, title: String = "Bank"): String =
        s.saveEntry(draft(title, s.info().rootId).copy(otp = input)).id!!

    /** An edit that sends the entry as the screens do: everything as stored, [otp] as given (null = keep). */
    private fun edit(s: VaultSession, id: String, otp: String?, title: String? = null): Change {
        val e = s.entry(id)
        return s.saveEntry(EntryDraft(id, e.summary.groupId, title ?: e.summary.title, e.summary.username, null, e.summary.url, e.notes, e.fields, otp = otp))
    }

    @Test
    fun theEngineGivesTheStandardTestCodes() {
        // RFC 6238 appendix B (SHA-1, 8 digits) and RFC 4226 appendix D: the same numbers every authenticator app must give.
        val rfc6238 = mapOf(59L to 94287082, 1111111109L to 7081804, 1111111111L to 14050471, 1234567890L to 89005924, 2000000000L to 69279037, 20000000000L to 65353130)
        for ((time, expected) in rfc6238) {
            assertEquals("time $time", expected, TokenCalculator.getTotpRfc6238Token(rfcSecret, 30, time, 8, HashAlgorithm.SHA1))
        }
        val rfc4226 = listOf("755224", "287082", "359152", "969429", "338314", "254676", "287922", "162583", "399871", "520489")
        rfc4226.forEachIndexed { counter, expected ->
            assertEquals("counter $counter", expected, String(TokenCalculator.getHotpToken(rfcSecret, counter.toLong(), 6, HashAlgorithm.SHA1)))
        }
    }

    @Test
    fun anEntryWithoutACodeHasNone() {
        val s = newVault()
        val id = s.saveEntry(draft("Plain", s.info().rootId)).id!!
        assertNull(s.otpCode(id))
    }

    @Test
    fun aBareSecretKeyGivesTheNormalSixDigitCodeAndSurvivesLockAndReopen() {
        val s = newVault()
        // spaces, dashes and lower case are fine in a typed key
        val id = entryWithCode(s, "gezd gnbv-gy3t qojq gezd gnbv gy3t qojq")
        val code = assertCurrent(30, 6) { s.otpCode(id)!! }
        assertEquals(OtpKind.TOTP, code.kind)
        assertEquals(6, code.code.length)
        assertTrue(code.code.all { it.isDigit() })
        // the secret is not in the field list sent to the screens; it is stored as the usual protected "otp" link and can be revealed on request
        val detail = s.entry(id)
        assertEquals(OtpKind.TOTP, detail.otp)
        assertTrue(detail.fields.none { it.name == "otp" })
        val link = s.fieldValue(id, "otp")!!
        assertTrue(link, link.startsWith("otpauth://totp/") && link.contains("secret=$rfcBase32"))
        s.lock()
        val b = openVault()
        assertCurrent(30, 6) { b.otpCode(id)!! }
    }

    @Test
    fun aLinkWithItsOwnDigitsAndPeriodIsHonoured() {
        val s = newVault()
        val id = entryWithCode(s, "otpauth://totp/Bank:me@example.com?secret=$rfcBase32&issuer=Bank&digits=8&period=60")
        val code = assertCurrent(60, 8) { s.otpCode(id)!! }
        assertEquals(8, code.code.length)
    }

    @Test
    fun aSteamCodeUsesItsOwnLettersAndFiveCharacters() {
        val s = newVault()
        val id = entryWithCode(s, "otpauth://totp/Steam:me?secret=$rfcBase32&encoder=steam")
        val code = s.otpCode(id)!!
        assertEquals(OtpKind.STEAM, code.kind)
        assertEquals(5, code.code.length)
        assertTrue(code.code, code.code.all { it in "23456789BCDFGHJKMNPQRTVWXY" })
        assertEquals(30, code.period)
    }

    @Test
    fun aCounterBasedCodeFromAnotherAppIsKnownButGivesNoCode() {
        val s = newVault()
        // the KeePass 2 "HmacOtp" fields, as another app may have stored them
        val fields = listOf(FieldItem("HmacOtp-Secret-Base32", rfcBase32, true), FieldItem("HmacOtp-Counter", "1", false))
        val id = s.saveEntry(draft("Old", s.info().rootId, fields = fields)).id!!
        assertEquals(OtpKind.HOTP, s.entry(id).otp)
        assertNull(s.otpCode(id))
        expectError(VaultError.INVALID) { s.otpCheck("otpauth://hotp/Site:me?secret=$rfcBase32&counter=1") }
    }

    @Test
    fun theDraftKeepsReplacesAndRemovesTheCode() {
        val s = newVault()
        val id = entryWithCode(s, rfcBase32)
        assertEquals(OtpKind.TOTP, s.entry(id).otp)
        // an ordinary edit (key left alone) keeps the stored key, also in the history copy's successor
        edit(s, id, otp = null, title = "Renamed")
        assertEquals("Renamed", s.entry(id).summary.title)
        assertCurrent(30, 6) { s.otpCode(id)!! }
        // a blank key removes it
        edit(s, id, otp = "  ")
        assertEquals(0, s.entry(id).otp)
        assertNull(s.otpCode(id))
        assertNull(s.fieldValue(id, "otp"))
        // a new key sets it again, here a Steam link
        edit(s, id, otp = "otpauth://totp/Steam:me?secret=$rfcBase32&encoder=steam")
        assertEquals(OtpKind.STEAM, s.entry(id).otp)
        assertEquals(5, s.otpCode(id)!!.code.length)
        // all of it survives a lock and a reopen
        s.lock()
        assertEquals(OtpKind.STEAM, openVault().entry(id).otp)
    }

    @Test
    fun anUnusableKeyInADraftChangesNothing() {
        val s = newVault()
        val id = entryWithCode(s, rfcBase32)
        val before = s.entry(id).historyCount
        expectError(VaultError.INVALID) { edit(s, id, otp = "not a key!", title = "Should not stick") }
        expectError(VaultError.INVALID) { s.saveEntry(draft("New", s.info().rootId).copy(otp = "otpauth://hotp/x?secret=$rfcBase32&counter=1")) }
        assertEquals("Bank", s.entry(id).summary.title)
        assertEquals(before, s.entry(id).historyCount)
        assertEquals(setOf("Bank"), titles(s))
        assertCurrent(30, 6) { s.otpCode(id)!! }
    }

    @Test
    fun theListsSayWhichEntriesHaveACode() {
        val s = newVault()
        val withCode = entryWithCode(s, rfcBase32, "With code")
        val without = s.saveEntry(draft("Without", s.info().rootId)).id!!
        // a counter-based code stored the old way is not offered (no code can be given for it)
        val hotp = s.saveEntry(draft("Hotp", s.info().rootId, fields = listOf(FieldItem("HmacOtp-Secret-Base32", rfcBase32, true), FieldItem("HmacOtp-Counter", "1", false)))).id!!
        val byId = s.list(null).entries.associateBy { it.id }
        assertTrue(byId.getValue(withCode).hasOtp)
        assertFalse(byId.getValue(without).hasOtp)
        assertFalse(byId.getValue(hotp).hasOtp)
        assertTrue(s.search("With code").single().hasOtp)
        assertFalse(s.search("Without").single().hasOtp)
    }

    @Test
    fun aCustomFieldCannotBeCalledOtp() {
        val s = newVault()
        for (name in listOf("otp", "OTP", " Otp ")) {
            expectError(VaultError.INVALID) { s.saveEntry(draft("X", s.info().rootId, fields = listOf(FieldItem(name, "whatever", false)))) }
        }
    }

    @Test
    fun otpCheckReturnsTheCodeWithoutStoringAnything() {
        val s = newVault()
        val code = assertCurrent(30, 6) { s.otpCheck(rfcBase32) }
        assertEquals(OtpKind.TOTP, code.kind)
        assertTrue(s.list(null).entries.isEmpty())
    }

    @Test
    fun otpCheckRefusesWhatIsNotAKey() {
        val s = newVault()
        for (bad in listOf("", "   ", "hello world!", "12", "ABCDEFG1", "otpauth://totp/x", "otpauth://totp/x?secret=", "otpauth://totp/x?secret=!!!!", "otpauth://nothing/x?secret=$rfcBase32", "https://example.com")) {
            expectError(VaultError.INVALID) { s.otpCheck(bad) }
        }
    }

    @Test
    fun otpCallsNeedAnOpenVaultAndAKnownEntry() {
        val s = newVault()
        val id = entryWithCode(s, rfcBase32)
        expectError(VaultError.NOT_FOUND) { s.otpCode("00000000-0000-0000-0000-000000000000") }
        s.lock()
        expectError(VaultError.LOCKED) { s.otpCode(id) }
        expectError(VaultError.LOCKED) { s.otpCheck(rfcBase32) }
    }

    // ---------------------------------------------------------------- importing logins from a CSV file (E1.23, D104)

    private fun csv(text: String): android.net.Uri = android.net.Uri.fromFile(File(dir, "import-${System.nanoTime()}.csv").also { it.writeText(text) })

    private val googleCsv = "name,url,username,password,note\n" +
        "GitHub,https://github.com/login,me@example.com,pw-1,\n" +
        "Shop,https://shop.example/,me,pw-2,my note\n"

    private fun folderId(s: VaultSession, name: String) = s.list(null).groups.single { it.name == name }.id

    @Test
    fun anImportAddsTheLoginsToANewFolderAndSurvivesReopening() {
        val s = newVault()
        val r = s.importLogins(csv(googleCsv), "Imported 1")
        assertEquals(2, r.added)
        assertEquals(0, r.skipped)
        assertTrue(r.saved)
        assertEquals("Google / Chrome", r.format)
        assertEquals(r.groupId, folderId(s, "Imported 1"))
        s.lock()
        val again = openVault()
        val entries = again.list(folderId(again, "Imported 1")).entries
        assertEquals(setOf("GitHub", "Shop"), entries.map { it.title }.toSet())
        val shop = entries.single { it.title == "Shop" }
        assertEquals("pw-2", String(again.password(shop.id)))
        assertEquals("my note", again.entry(shop.id).notes)
        assertEquals("https://shop.example/", shop.url)
    }

    @Test
    fun theSameFileImportedAgainOnlySkipsAndMakesNoFolder() {
        val s = newVault()
        s.importLogins(csv(googleCsv), "A")
        val r = s.importLogins(csv(googleCsv), "B")
        assertEquals(0, r.added + r.keptBoth)
        assertEquals(2, r.skipped)
        assertNull(r.groupId)
        assertTrue(s.list(null).groups.none { it.name == "B" })
    }

    @Test
    fun aDifferentPasswordForTheSameLoginIsKeptAsASecondEntryWithANote() {
        val s = newVault()
        s.importLogins(csv(googleCsv), "Account 1")
        val r = s.importLogins(csv("name,url,username,password\nGitHub,https://www.github.com/,ME@example.com,older-pw\nNew,https://new.example,u,p\n"), "Account 2")
        assertEquals(1, r.added)
        assertEquals(1, r.keptBoth)
        val second = s.list(folderId(s, "Account 2")).entries.single { it.title == "GitHub" }
        assertEquals("older-pw", String(s.password(second.id)))
        assertTrue(s.entry(second.id).notes.startsWith(VaultSession.IMPORT_NOTE))
        val first = s.list(folderId(s, "Account 1")).entries.single { it.title == "GitHub" }
        assertEquals("pw-1", String(s.password(first.id)))
        assertEquals("", s.entry(first.id).notes)
    }

    @Test
    fun importingIntoAnExistingFolderAddsToItAndTheRecycleBinDoesNotCount() {
        val s = newVault()
        s.importLogins(csv(googleCsv), "Mixed")
        val gone = s.list(folderId(s, "Mixed")).entries.single { it.title == "GitHub" }
        s.deleteEntry(gone.id)
        val r = s.importLogins(csv(googleCsv + "Extra,https://extra.example,u,p,\n"), "mixed")
        assertEquals(2, r.added) // GitHub again (the old one is in the bin) and Extra
        assertEquals(1, r.skipped) // Shop
        assertEquals(1, s.list(null).groups.count { it.name.equals("Mixed", ignoreCase = true) })
        assertEquals(setOf("Shop", "GitHub", "Extra"), titles(s, folderId(s, "Mixed")))
    }

    @Test
    fun aCodeInTheFileIsKeptAndAnUnusableOneIsDroppedNotTheLogin() {
        val s = newVault()
        val r = s.importLogins(csv("name,url,username,password,totp\nGood,https://g.example,u,p,$rfcBase32\nBad,https://b.example,u,p,not a key!\n"), "Codes")
        assertEquals(2, r.added)
        assertEquals(1, r.codesDropped)
        val byTitle = s.list(folderId(s, "Codes")).entries.associateBy { it.title }
        assertTrue(byTitle.getValue("Good").hasOtp)
        assertFalse(byTitle.getValue("Bad").hasOtp)
    }

    @Test
    fun anUnusableFileOrFolderNameChangesNothingAndNeedsAnOpenWritableVault() {
        val s = newVault()
        expectError(VaultError.INVALID) { s.importLogins(csv("a,b\n1,2\n"), "X") }
        expectError(VaultError.INVALID) { s.importLogins(csv(googleCsv), "  ") }
        expectError(VaultError.FILE_NOT_FOUND) { s.importLogins(android.net.Uri.fromFile(File(dir, "missing.csv")), "X") }
        assertTrue(s.list(null).groups.none { it.name == "X" })
        assertEquals(0, s.info().entryCount)
        s.lock()
        expectError(VaultError.LOCKED) { s.importLogins(csv(googleCsv), "X") }
        val ro = session()
        ro.open(store(), pw, null, readOnly = true)
        expectError(VaultError.READ_ONLY) { ro.importLogins(csv(googleCsv), "X") }
    }

    // ---------------------------------------------------------------- the direct transfer (E1.29, D111)

    private fun transfer(json: String) = java.io.ByteArrayInputStream(json.toByteArray(Charsets.UTF_8))

    private val cxf = """{"version":{"major":1,"minor":0},"exporterDisplayName":"Example Manager","accounts":[{"items":[
        {"title":"GitHub","scope":{"urls":["https://github.com/login"]},"credentials":[{"type":"basic-auth","username":{"value":"me@example.com"},"password":{"value":"pw-1"}},{"type":"totp","secret":"$rfcBase32"}]},
        {"title":"Shop app","scope":{"androidApps":[{"bundleId":"com.example.shop"},{"bundleId":"com.example.shop2"}]},"credentials":[{"type":"basic-auth","username":{"value":"me"},"password":{"value":"pw-2"}},{"type":"note","content":{"value":"my note"}}]},
        {"title":"Passkey only","credentials":[{"type":"passkey","rpId":"x.example"}]}]}]}"""

    @Test
    fun aTransferAddsLoginsWithTheirCodesAndAppsAndCountsPasskeys() {
        val s = newVault()
        val r = s.importTransfer(transfer(cxf), "Transferred")
        assertEquals("Example Manager", r.format)
        assertEquals(2, r.added)
        assertEquals(1, r.passkeys)
        assertEquals(0, r.passkeysAdded) // this one has no key, so it cannot be stored
        assertEquals(0, r.codesDropped)
        assertTrue(r.saved)
        s.lock()
        val again = openVault()
        val entries = again.list(folderId(again, "Transferred")).entries
        assertEquals(setOf("GitHub", "Shop app"), entries.map { it.title }.toSet())
        val gh = entries.single { it.title == "GitHub" }
        assertEquals("pw-1", String(again.password(gh.id)))
        assertTrue(gh.hasOtp)
        val shop = entries.single { it.title == "Shop app" }
        assertEquals("my note", again.entry(shop.id).notes)
        assertEquals(listOf("Shop app"), again.matches("", "com.example.shop").map { it.title }) // the autofill finds the entry by its app (D32)
        assertEquals(listOf("Shop app"), again.matches("", "com.example.shop2").map { it.title })
    }

    @Test
    fun aTransferFollowsTheSameRulesAsTheCsvImport() {
        val s = newVault()
        s.importTransfer(transfer(cxf), "One")
        val again = s.importTransfer(transfer(cxf), "Two") // the same logins again: nothing new, no empty folder
        assertEquals(0, again.added)
        assertEquals(2, again.skipped)
        assertTrue(s.list(null).groups.none { it.name == "Two" })
        val other = s.importTransfer(transfer(cxf.replace("pw-1", "newer-pw")), "Three") // same login, another password: both kept
        assertEquals(1, other.keptBoth)
        assertEquals(1, other.skipped)
    }

    @Test
    fun anUnusableTransferChangesNothingAndNeedsAnOpenWritableVault() {
        val s = newVault()
        expectError(VaultError.INVALID) { s.importTransfer(transfer("not json"), "X") }
        expectError(VaultError.INVALID) { s.importTransfer(transfer("{\"accounts\":[]}"), "X") }
        expectError(VaultError.INVALID) { s.importTransfer(transfer(cxf), "  ") }
        assertTrue(s.list(null).groups.none { it.name == "X" })
        assertEquals(0, s.info().entryCount)
        s.lock()
        expectError(VaultError.LOCKED) { s.importTransfer(transfer(cxf), "X") }
        val ro = session()
        ro.open(store(), pw, null, readOnly = true)
        expectError(VaultError.READ_ONLY) { ro.importTransfer(transfer(cxf), "X") }
    }

    // ---------------------------------------------------------------- passkeys (E1.30, D112)

    private fun passkeyRequest(user: String = "jane", userId: String = Passkeys.b64(byteArrayOf(1, 2, 3, 4)), exclude: List<String> = emptyList(), client: ByteArray? = "{}".toByteArray()) =
        PasskeyCreate("example.com", "Example", userId, user, "Jane D", client, true, exclude)

    @Test
    fun aNewPasskeyIsStoredFoundAndSignsWithoutTheKeyLeavingTheVault() {
        val s = newVault()
        val made = s.createPasskey(passkeyRequest())
        val reg = MiniJson.parse(made.responseJson) as Map<*, *>
        val credentialId = reg["id"] as String
        s.lock()
        val again = openVault()
        val found = again.passkeysFor("EXAMPLE.com", emptyList())
        assertEquals(1, found.size)
        assertEquals(made.entryId, found[0].entryId)
        assertEquals("jane", found[0].username)
        assertEquals(credentialId, found[0].credentialId)
        assertEquals("Example", found[0].title)
        assertTrue(again.passkeysFor("other.example", emptyList()).isEmpty())
        // the entry shows its fields, but the private key and ids are never handed out
        val detail = again.entry(made.entryId)
        assertEquals("https://example.com", detail.summary.url)
        val key = detail.fields.single { it.name == "KPEX_PASSKEY_PRIVATE_KEY_PEM" }
        assertTrue(key.protect && key.value == null)
        // a sign-in verifies with the public key from the registration
        val hash = Passkeys.sha256("client data".toByteArray())
        val auth = MiniJson.parse(again.signPasskey(made.entryId, hash, null, true)) as Map<*, *>
        val resp = auth["response"] as Map<*, *>
        assertEquals(credentialId, auth["id"])
        assertTrue(!resp.containsKey("clientDataJSON"))
        assertEquals(Passkeys.b64(byteArrayOf(1, 2, 3, 4)), resp["userHandle"])
        val authData = Passkeys.unb64(resp["authenticatorData"] as String)!!
        assertEquals(37, authData.size)
        assertEquals(0x1d, authData[32].toInt() and 0xff) // UP + UV + BE + BS
        val publicKey = java.security.KeyFactory.getInstance("EC").generatePublic(java.security.spec.X509EncodedKeySpec(Passkeys.unb64((reg["response"] as Map<*, *>)["publicKey"] as String)!!))
        val verifier = java.security.Signature.getInstance("SHA256withECDSA")
        verifier.initVerify(publicKey)
        verifier.update(authData)
        verifier.update(hash)
        assertTrue(verifier.verify(Passkeys.unb64(resp["signature"] as String)!!))
    }

    @Test
    fun passkeysAreFoundByCredentialIdAndASecondAccountIsKept() {
        val s = newVault()
        val one = s.createPasskey(passkeyRequest("jane", Passkeys.b64(byteArrayOf(1))))
        val two = s.createPasskey(passkeyRequest("john", Passkeys.b64(byteArrayOf(2))))
        val idOne = (MiniJson.parse(one.responseJson) as Map<*, *>)["id"] as String
        val both = s.passkeysFor("example.com", emptyList())
        assertEquals(setOf("jane", "john"), both.map { it.username }.toSet())
        assertEquals(listOf(one.entryId), s.passkeysFor("example.com", listOf(idOne)).map { it.entryId })
        assertTrue(s.passkeysFor("example.com", listOf("unknown")).isEmpty())
        // the site already knows jane's passkey: a second one for her is refused and nothing is added
        expectError(VaultError.INVALID) { s.createPasskey(passkeyRequest("jane", Passkeys.b64(byteArrayOf(1)), exclude = listOf(idOne))) }
        assertEquals(2, s.passkeysFor("example.com", emptyList()).size)
        assertTrue(two.entryId != one.entryId)
    }

    @Test
    fun anOrdinaryAppGetsItsClientDataBackAndBadRequestsAreRefused() {
        val s = newVault()
        val client = "{\"type\":\"webauthn.create\",\"origin\":\"android:apk-key-hash:x\"}".toByteArray()
        val made = s.createPasskey(passkeyRequest(client = client))
        assertEquals(Passkeys.b64(client), ((MiniJson.parse(made.responseJson) as Map<*, *>)["response"] as Map<*, *>)["clientDataJSON"])
        expectError(VaultError.INVALID) { s.createPasskey(PasskeyCreate("", "x", Passkeys.b64(byteArrayOf(1)), "u", "u", null, true, emptyList())) }
        expectError(VaultError.INVALID) { s.createPasskey(PasskeyCreate("a.example", "x", "not base64 !!", "u", "u", null, true, emptyList())) }
        expectError(VaultError.NOT_FOUND) { s.signPasskey(java.util.UUID.randomUUID().toString(), ByteArray(32), null, false) }
        val login = login(s, "plain", "https://plain.example", "u", "pw")
        expectError(VaultError.NOT_FOUND) { s.signPasskey(login, ByteArray(32), null, false) } // an entry without a passkey
        s.lock()
        expectError(VaultError.LOCKED) { s.passkeysFor("example.com", emptyList()) }
        val ro = session()
        ro.open(store(), pw, null, readOnly = true)
        expectError(VaultError.READ_ONLY) { ro.createPasskey(passkeyRequest()) }
    }

    @Test
    fun aTransferStoresPasskeysThatSignAndAreNotStoredTwice() {
        val s = newVault()
        val made = Passkeys.generate()
        val credentialId = Passkeys.b64(made.credentialId)
        val json = """{"version":{"major":1,"minor":0},"exporterDisplayName":"Example Manager","accounts":[{"items":[
            {"title":"Passkeys demo","subtitle":"pat","scope":{"urls":["https://pk.example"]},"credentials":[
              {"type":"passkey","credentialId":"$credentialId","rpId":"pk.example","username":"pat","userDisplayName":"Pat D","userHandle":"${Passkeys.b64(byteArrayOf(5, 6))}","key":"${Passkeys.b64(made.keyPair.private.encoded)}"},
              {"type":"basic-auth","username":{"value":"pat"},"password":{"value":"pk-pw"}}]}]}]}"""
        val r = s.importTransfer(transfer(json), "Transferred")
        assertEquals(1, r.added)
        assertEquals(1, r.passkeys)
        assertEquals(1, r.passkeysAdded)
        assertEquals(0, r.passkeysSkipped)
        assertTrue(r.saved)
        s.lock()
        val again = openVault()
        val found = again.passkeysFor("pk.example", emptyList()).single()
        assertEquals(credentialId, found.credentialId)
        assertEquals("pat", found.username)
        assertEquals("Passkeys demo", found.title)
        // the imported key signs, and what comes out verifies with the public key of the key that was handed over
        val hash = Passkeys.sha256("sign me".toByteArray())
        val auth = MiniJson.parse(again.signPasskey(found.entryId, hash, null, false)) as Map<*, *>
        val resp = auth["response"] as Map<*, *>
        assertEquals(Passkeys.b64(byteArrayOf(5, 6)), resp["userHandle"])
        val verifier = java.security.Signature.getInstance("SHA256withECDSA")
        verifier.initVerify(made.keyPair.public)
        verifier.update(Passkeys.unb64(resp["authenticatorData"] as String)!!)
        verifier.update(hash)
        assertTrue(verifier.verify(Passkeys.unb64(resp["signature"] as String)!!))
        // the login beside it is an ordinary login; the passkey entry did not make it a "different password"
        assertEquals(2, again.list(folderId(again, "Transferred")).entries.size)
        val second = again.importTransfer(transfer(json), "Other")
        assertEquals(0, second.added)
        assertEquals(0, second.keptBoth)
        assertEquals(0, second.passkeysAdded)
        assertEquals(1, second.passkeysSkipped)
        assertTrue(again.list(null).groups.none { it.name == "Other" })
        assertEquals(1, again.passkeysFor("pk.example", emptyList()).size)
    }

    // ---------------------------------------------------------------- restore to the original folder, folder list, older versions (E1.24)

    @Test
    fun restoreGoesBackToTheFolderTheEntryWasDeletedFrom() {
        val s = newVault()
        val work = s.createGroup(s.info().rootId, "Work").id!!
        val id = s.saveEntry(draft("A", work)).id!!
        s.deleteEntry(id)
        assertEquals(s.info().recycleBinId, s.entry(id).summary.groupId)
        s.restoreEntry(id)
        assertEquals(work, s.entry(id).summary.groupId)
        s.lock()
        assertEquals(work, openVault().entry(id).summary.groupId)
    }

    @Test
    fun restoreFallsBackToTheRootWhenTheFolderIsGone() {
        val s = newVault()
        val root = s.info().rootId
        val work = s.createGroup(root, "Work").id!!
        val id = s.saveEntry(draft("A", work)).id!!
        s.deleteEntry(id)
        s.deleteGroup(work)
        s.restoreEntry(id)
        assertEquals(root, s.entry(id).summary.groupId)
    }

    @Test
    fun foldersListTheRootFirstAndLeaveOutTheRecycleBin() {
        val s = newVault()
        val root = s.info().rootId
        val b = s.createGroup(root, "B").id!!
        s.createGroup(root, "A")
        s.createGroup(b, "B1")
        s.deleteEntry(s.saveEntry(draft("x", root)).id!!) // makes the recycle bin
        val f = s.folders()
        assertEquals(root, f[0].id)
        assertEquals(0, f[0].depth)
        assertEquals(listOf("A", "B", "B1"), f.drop(1).map { it.name })
        assertEquals(listOf(1, 1, 2), f.drop(1).map { it.depth })
    }

    @Test
    fun anOlderVersionCanBeReadAndRestoredWithoutLosingTheCurrentOne() {
        val s = newVault()
        val root = s.info().rootId
        val id = s.saveEntry(draft("A", root, password = "first")).id!!
        s.saveEntry(draft("A2", root, id = id, password = "second", notes = "n2"))
        s.saveEntry(draft("A3", root, id = id, password = "third"))
        val versions = s.history(id)
        assertEquals(2, versions.size)
        val oldest = versions.single { it.title == "A" }
        assertEquals("first", String(s.historyPassword(id, oldest.index)))
        assertEquals("A", s.historyEntry(id, oldest.index).summary.title)
        assertEquals("n2", s.historyEntry(id, versions.single { it.title == "A2" }.index).notes)
        s.restoreVersion(id, oldest.index)
        assertEquals("A", s.entry(id).summary.title)
        assertEquals("first", String(s.password(id)))
        assertEquals(3, s.entry(id).historyCount) // what it was before (A3) is in the history now
        assertTrue(s.history(id).any { it.title == "A3" })
        expectError(VaultError.NOT_FOUND) { s.historyEntry(id, 99) }
        s.lock()
        assertEquals("A", openVault().entry(id).summary.title)
    }

    // ---- the vault check (E1.28)

    private fun login(s: VaultSession, title: String, url: String, user: String, password: String?) =
        s.saveEntry(draft(title, s.info().rootId, password = password).copy(url = url, username = user)).id!!

    @Test
    fun theCheckFindsCopiesSeveralPasswordsAndReuseWithoutSendingPasswords() {
        val s = newVault()
        val a1 = login(s, "GitHub", "https://github.com/login", "me", "pw-1")
        val a2 = login(s, "GitHub copy", "https://www.github.com/", "ME", "pw-1") // the same login: same site and user, case aside
        val b = login(s, "GitHub other", "https://github.com", "me", "pw-other") // the same login, another password
        val c = login(s, "Shop", "https://shop.example", "me", "pw-1") // pw-1 reused on another site
        login(s, "Note only", "", "", null)
        val r = s.check()
        assertEquals(4, r.logins) // the entry without a password is not a login
        val exact = r.groups.single { it.kind == CheckKind.EXACT }
        assertEquals(setOf(a1, a2), exact.items.map { it.id }.toSet())
        val same = r.groups.single { it.kind == CheckKind.SAME_LOGIN }
        assertEquals(2, same.items.size) // one per password
        assertTrue(same.items.map { it.id }.contains(b))
        val reused = r.groups.single { it.kind == CheckKind.REUSED }
        assertEquals(2, reused.items.size) // one per login: GitHub/me and Shop/me
        assertTrue(reused.items.map { it.id }.contains(c))
    }

    @Test
    fun aCleanVaultHasNothingToReportAndNothingToClean() {
        val s = newVault()
        login(s, "A", "https://a.example", "me", "pw-a")
        login(s, "B", "https://b.example", "me", "pw-b")
        assertTrue(s.check().groups.isEmpty())
        val r = s.cleanDuplicates()
        assertEquals(0, r.moved)
        assertTrue(r.saved)
    }

    @Test
    fun cleaningMovesOnlyTheExtraCopiesToTheRecycleBinAndKeepsOtherPasswords() {
        val s = newVault()
        val root = s.info().rootId
        login(s, "G1", "https://github.com", "me", "pw-1")
        login(s, "G2", "https://github.com", "me", "pw-1")
        login(s, "G3", "https://github.com", "me", "pw-1")
        login(s, "Other pw", "https://github.com", "me", "pw-2")
        login(s, "Shop", "https://shop.example", "me", "pw-3")
        val r = s.cleanDuplicates()
        assertEquals(2, r.moved)
        assertTrue(r.saved)
        val bin = s.info().recycleBinId!!
        assertEquals(2, s.list(bin).entries.size)
        assertEquals(3, s.list(root).entries.size) // one of the three copies, the other password, the shop
        assertTrue(s.check().groups.none { it.kind == CheckKind.EXACT })
        assertTrue(s.check().groups.any { it.kind == CheckKind.SAME_LOGIN }) // the other password is still reported, never cleaned
        s.lock()
        val again = openVault()
        assertEquals(2, again.list(again.info().recycleBinId!!).entries.size)
        assertEquals(3, again.list(root).entries.size)
    }

    @Test
    fun theBinIsNotPartOfTheCheck() {
        val s = newVault()
        val a = login(s, "A", "https://a.example", "me", "pw-1")
        val b = login(s, "A2", "https://a.example", "me", "pw-1")
        s.deleteEntry(b)
        assertTrue(s.check().groups.isEmpty()) // the copy in the recycle bin does not count
        assertEquals(1, s.check().logins)
        assertTrue(a != b)
    }
}
