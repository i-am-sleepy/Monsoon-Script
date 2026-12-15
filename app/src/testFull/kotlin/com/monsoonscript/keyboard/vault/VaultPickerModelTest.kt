package com.monsoonscript.keyboard.vault

import com.monsoonscript.keyboard.vault.VaultPickerModel.ChipKind
import com.monsoonscript.keyboard.vault.VaultPickerModel.Field
import com.monsoonscript.keyboard.vault.VaultPickerModel.NewLogin
import com.monsoonscript.keyboard.vault.VaultPickerModel.Problem
import com.monsoonscript.keyboard.vault.VaultPickerModel.Row
import com.monsoonscript.keyboard.vault.VaultPickerModel.State
import com.monsoonscript.keyboard.vault.VaultPickerModel.Tab
import com.monsoonscript.vault.Change
import com.monsoonscript.vault.EntrySummary
import com.monsoonscript.vault.GroupListing
import com.monsoonscript.vault.GroupRef
import com.monsoonscript.vault.OtpCode
import com.monsoonscript.vault.OtpKind
import com.monsoonscript.vault.VaultError
import com.monsoonscript.vault.VaultException
import com.monsoonscript.vault.VaultInfo
import com.monsoonscript.vault.VaultStatus
import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertNull
import org.junit.Assert.assertTrue
import org.junit.Test

private fun group(id: String, name: String, entries: Int = 0, groups: Int = 0) = GroupRef(id, name, entries, groups)

class VaultPickerModelTest {
    /** A vault answered on the spot: root has the folder "Work" and the bin; entries a, b in root, c in Work. */
    private class Fake : VaultPickerModel.Backend {
        var unlocked = true
        var conflict = false
        var failWith: Throwable? = null
        val a = EntrySummary("a", "root", "Alpha", "alice", "", true, 0L)
        val b = EntrySummary("b", "root", "Beta", "", "", true, 0L)
        val c = EntrySummary("c", "work", "Charlie", "carol", "", false, 0L)
        val d = EntrySummary("d", "root", "Delta", "dave", "", true, 0L, hasOtp = true)
        val matchesFor = HashMap<String, List<EntrySummary>>()
        val passwords = HashMap<String, String>().apply { put("a", "pw-a"); put("b", "pw-b") }
        var searched = ArrayList<String>()
        var passwordCalls = 0

        /** What the vault answers for a one-time code (null = none); tests change it between asks. */
        var code: OtpCode? = OtpCode("123456", 20, 30, OtpKind.TOTP)
        var otpCalls = 0

        /** The add form (E1.25): what was stored, what the vault answers, and the entries it now holds. */
        val added = ArrayList<NewLogin>()
        val created = ArrayList<EntrySummary>()
        var addAnswer: Result<Change>? = null

        private fun <T> answer(done: (Result<T>) -> Unit, value: () -> T) {
            val f = failWith
            done(if (f != null) Result.failure(f) else Result.success(value()))
        }

        override fun status(done: (Result<VaultStatus>) -> Unit) = answer(done) { VaultStatus(unlocked, false, conflict, false) }
        override fun info(done: (Result<VaultInfo>) -> Unit) = answer(done) { VaultInfo("V", 3, "AES", "4", "root", "bin") }
        override fun forApp(packageName: String, done: (Result<List<EntrySummary>>) -> Unit) = answer(done) { matchesFor[packageName] ?: emptyList() }
        override fun summaries(ids: List<String>, done: (Result<List<EntrySummary>>) -> Unit) =
            answer(done) { ids.mapNotNull { id -> (listOf(a, b, c) + created).firstOrNull { it.id == id } } }

        override fun list(groupId: String?, done: (Result<GroupListing>) -> Unit) = answer(done) {
            val root = group("root", "Root", 2, 2)
            if (groupId == null || groupId == "root") {
                GroupListing(root, listOf(root), listOf(group("work", "Work", 1), group("bin", "Recycle Bin")), listOf(a, b))
            } else {
                val work = group("work", "Work", 1)
                GroupListing(work, listOf(root, work), emptyList(), listOf(c))
            }
        }

        override fun search(query: String, done: (Result<List<EntrySummary>>) -> Unit) {
            searched.add(query)
            answer(done) { listOf(a, b, c, d).filter { it.title.contains(query, ignoreCase = true) } }
        }

        override fun password(id: String, done: (Result<CharArray>) -> Unit) {
            passwordCalls++
            answer(done) { passwords.getValue(id).toCharArray() }
        }

        override fun otpCode(id: String, done: (Result<OtpCode?>) -> Unit) {
            otpCalls++
            answer(done) { code }
        }

        override fun addLogin(login: NewLogin, done: (Result<Change>) -> Unit) {
            added.add(login)
            val r = addAnswer ?: Result.success(Change("new", true)).also {
                created.add(EntrySummary("new", login.groupId, login.title, login.username, "", true, 0L))
            }
            done(r)
        }
    }

    private class FakeHost : VaultPickerModel.Host {
        override var vaultConfigured = true
        var passwordField = true
        var recent: List<String> = emptyList()
        val typed = ArrayList<String>()
        val typedPasswords = ArrayList<String>()
        var closed = 0
        var changes = 0
        var lastPasswordArray: CharArray? = null

        override fun fieldIsPassword() = passwordField
        override fun typeText(text: String) {
            typed.add(text)
        }

        override fun typePassword(chars: CharArray) {
            lastPasswordArray = chars
            typedPasswords.add(String(chars))
        }

        override fun recentIds() = recent
        override fun noteUsed(id: String) {
            recent = VaultPickerModel.pushRecent(recent, id)
        }

        override fun describe(e: Throwable) = "problem: ${e.message}"
        override fun changed() {
            changes++
        }

        override fun closePicker() {
            closed++
        }

        /** What the model asked to run later, with its delay; a test runs them by hand. */
        val later = ArrayList<Pair<Long, () -> Unit>>()
        override fun after(delayMs: Long, block: () -> Unit) {
            later.add(delayMs to block)
        }

        var title = "Some App"
        var tie: String? = "com.some.app"
        var generated = "G3n-erated-pw!"
        val screens = ArrayList<NewLogin>()
        override fun suggestedTitle() = title
        override fun appToTie() = tie
        override fun generatePassword() = generated
        override fun openAddScreen(login: NewLogin) {
            screens.add(login)
        }
    }

    private val backend = Fake()
    private val host = FakeHost()
    private val model = VaultPickerModel(backend, host)

    private fun titles() = model.rows.map { r ->
        when (r) {
            is Row.Item -> r.entry.title
            is Row.Folder -> "[${r.ref.name}]"
            is Row.Up -> "up:${r.name}"
        }
    }

    @Test
    fun noVaultChosenIsSaidBeforeAnyCall() {
        host.vaultConfigured = false
        model.open("com.app")
        assertEquals(State.NO_VAULT, model.state)
    }

    @Test
    fun lockedVaultAndConflictAreStates() {
        backend.unlocked = false
        model.open("com.app")
        assertEquals(State.LOCKED, model.state)
        backend.unlocked = true
        backend.conflict = true
        model.open("com.app")
        assertEquals(State.CONFLICT, model.state)
    }

    @Test
    fun entriesForThisAppComeFirstThenRecentThenTheFolders() {
        backend.matchesFor["com.bank"] = listOf(backend.a)
        host.recent = listOf("b")
        model.open("com.bank")
        assertEquals(State.READY, model.state)
        assertTrue(model.hasApp)
        assertEquals(Tab.APP, model.tab)
        assertEquals(listOf("Alpha"), titles())

        model.open("com.none")
        assertFalse(model.hasApp)
        assertEquals(Tab.RECENT, model.tab)
        assertEquals(listOf("Beta"), titles())

        host.recent = emptyList()
        model.open("")
        assertEquals(Tab.FOLDERS, model.tab)
        assertEquals(listOf("[Work]", "Alpha", "Beta"), titles()) // the recycle bin is not offered
    }

    @Test
    fun foldersOpenAndGoUp() {
        model.open("")
        model.selectTab(Tab.FOLDERS)
        model.tapRow(0) // Work
        assertEquals("Work", model.folderName)
        assertEquals(listOf("up:null", "Charlie"), titles())
        model.tapRow(0)
        assertNull(model.folderName)
        assertEquals(listOf("[Work]", "Alpha", "Beta"), titles())
    }

    @Test
    fun searchReplacesTheViewAndBlankBringsItBack() {
        host.recent = listOf("a")
        model.open("")
        assertEquals(Tab.RECENT, model.tab)
        model.setQuery("  ch ")
        assertTrue(model.searching)
        assertEquals(listOf("Charlie"), titles())
        assertEquals(listOf("ch"), backend.searched)
        model.setQuery("")
        assertFalse(model.searching)
        assertEquals(listOf("Alpha"), titles())
    }

    @Test
    fun tappingAnEntryOpensItInPlaceAndTappingAgainClosesIt() {
        host.recent = listOf("a", "b")
        model.open("")
        model.tapRow(0)
        assertEquals("a", model.expandedId)
        assertEquals(listOf(ChipKind.USERNAME, ChipKind.PASSWORD), model.chipsFor(model.expandedEntry()!!))
        model.tapRow(1)
        assertEquals("b", model.expandedId)
        assertEquals(listOf(ChipKind.PASSWORD), model.chipsFor(model.expandedEntry()!!)) // blank user name: no chip
        model.tapRow(1)
        assertNull(model.expandedId)
    }

    @Test
    fun anEntryWithoutAPasswordHasNoPasswordChip() {
        assertEquals(listOf(ChipKind.USERNAME), model.chipsFor(backend.c))
    }

    @Test
    fun usernameIsTypedAndThePickerStaysOpen() {
        host.recent = listOf("a")
        model.open("")
        model.tapRow(0)
        model.tapChip(ChipKind.USERNAME)
        assertEquals(listOf("alice"), host.typed)
        assertEquals(0, host.closed)
        assertEquals("a", model.expandedId)
    }

    @Test
    fun passwordInAPasswordFieldIsTypedWipedAndThePickerCloses() {
        host.recent = listOf("a")
        model.open("")
        model.tapRow(0)
        model.tapChip(ChipKind.PASSWORD)
        assertEquals(listOf("pw-a"), host.typedPasswords)
        assertEquals(1, host.closed)
        assertTrue("the array handed over is wiped afterwards", host.lastPasswordArray!!.all { it == '\u0000' })
        assertEquals(listOf("a"), host.recent)
    }

    @Test
    fun passwordInAnotherFieldAsksFirst() {
        host.passwordField = false
        host.recent = listOf("a")
        model.open("")
        model.tapRow(0)
        model.tapChip(ChipKind.PASSWORD)
        assertTrue(model.asking)
        assertEquals(0, backend.passwordCalls)
        model.answerAsk(false)
        assertFalse(model.asking)
        assertTrue(host.typedPasswords.isEmpty())
        model.tapChip(ChipKind.PASSWORD)
        model.answerAsk(true)
        assertEquals(listOf("pw-a"), host.typedPasswords)
        assertEquals(1, host.closed)
    }

    @Test
    fun aVaultThatLocksMeanwhileShowsTheLockedState() {
        host.recent = listOf("a")
        model.open("")
        model.tapRow(0)
        backend.failWith = VaultException(VaultError.LOCKED, "locked")
        model.tapChip(ChipKind.PASSWORD)
        assertEquals(State.LOCKED, model.state)
        assertTrue(host.typedPasswords.isEmpty())
    }

    @Test
    fun otherFailuresShowAMessage() {
        backend.failWith = VaultException(VaultError.IO, "disk")
        model.open("")
        assertEquals(State.ERROR, model.state)
        assertEquals("problem: disk", model.message)
    }

    @Test
    fun closingDropsWhatIsShownAndLateAnswersAreIgnored() {
        host.recent = listOf("a")
        model.open("")
        model.close()
        assertTrue(model.rows.isEmpty())
        assertNull(model.expandedId)
    }

    // ------------------------------------------------------------------------------------------------------------------ the Code chip (E1.18, D98)

    private fun openDelta() {
        model.open("")
        model.setQuery("delta")
        model.tapRow(0)
        assertEquals("d", model.expandedId)
    }

    @Test
    fun onlyAnEntryWithACodeOffersTheCodeChip() {
        assertEquals(listOf(ChipKind.USERNAME, ChipKind.PASSWORD, ChipKind.CODE), model.chipsFor(backend.d))
        assertEquals(listOf(ChipKind.USERNAME, ChipKind.PASSWORD), model.chipsFor(backend.a))
        assertEquals(listOf(ChipKind.PASSWORD), model.chipsFor(backend.b))
    }

    @Test
    fun theCurrentCodeIsTypedAtOnceAndThePickerCloses() {
        openDelta()
        model.tapChip(ChipKind.CODE)
        assertEquals(listOf("123456"), host.typed)
        assertEquals(1, host.closed)
        assertEquals(listOf("d"), host.recent.take(1))
        assertFalse(model.waitingForCode)
        assertTrue(host.later.isEmpty())
    }

    @Test
    fun aCodeAboutToChangeWaitsForTheNextOne() {
        backend.code = OtpCode("111111", 3, 30, OtpKind.TOTP)
        openDelta()
        model.tapChip(ChipKind.CODE)
        assertTrue(model.waitingForCode)
        assertTrue(host.typed.isEmpty())
        assertEquals(0, host.closed)
        assertEquals(3_000L + VaultPickerModel.NEXT_CODE_MARGIN_MS, host.later.single().first)
        // a second tap while waiting changes nothing
        model.tapChip(ChipKind.CODE)
        assertEquals(1, backend.otpCalls)
        // the next step has begun: the new code is asked for and typed whatever it says
        backend.code = OtpCode("222222", 2, 30, OtpKind.TOTP)
        host.later.single().second()
        assertEquals(listOf("222222"), host.typed)
        assertFalse(model.waitingForCode)
        assertEquals(1, host.closed)
    }

    @Test
    fun closingThePanelOrMovingOnDropsTheWait() {
        backend.code = OtpCode("111111", 2, 30, OtpKind.TOTP)
        openDelta()
        model.tapChip(ChipKind.CODE)
        assertTrue(model.waitingForCode)
        model.close()
        assertFalse(model.waitingForCode)
        host.later.single().second()
        assertTrue(host.typed.isEmpty())
        assertEquals(0, host.closed)

        // leaving for another view also drops it
        host.later.clear()
        openDelta()
        model.tapChip(ChipKind.CODE)
        assertTrue(model.waitingForCode)
        model.selectTab(Tab.RECENT)
        assertFalse(model.waitingForCode)
        host.later.single().second()
        assertTrue(host.typed.isEmpty())
    }

    @Test
    fun anEntryThatLostItsCodeTypesNothing() {
        backend.code = null
        openDelta()
        model.tapChip(ChipKind.CODE)
        assertTrue(host.typed.isEmpty())
        assertEquals(0, host.closed)
        assertEquals(State.READY, model.state)
    }

    @Test
    fun aVaultThatLocksWhileAskingForACodeShowsTheLockedState() {
        openDelta()
        backend.failWith = VaultException(VaultError.LOCKED, "locked")
        model.tapChip(ChipKind.CODE)
        assertEquals(State.LOCKED, model.state)
        assertTrue(host.typed.isEmpty())
    }

    @Test
    fun recentListKeepsTheNewestFirstWithoutDuplicates() {
        var l = emptyList<String>()
        for (id in listOf("1", "2", "3", "2")) l = VaultPickerModel.pushRecent(l, id, 3)
        assertEquals(listOf("2", "3", "1"), l)
        l = VaultPickerModel.pushRecent(l, "4", 3)
        assertEquals(listOf("4", "2", "3"), l)
    }

    // ---- the add form (E1.25)

    private fun typeInto(f: Field, text: String) {
        model.focusField(f)
        model.setFieldText(text)
    }

    @Test
    fun theAddFormStartsWithTheAppNameAndNothingElse() {
        model.open("com.some.app")
        model.startAdd()
        assertTrue(model.adding)
        assertEquals("Some App", model.formTitle)
        assertEquals("", model.formUser)
        assertEquals("", model.formPassword)
        assertNull(model.focus)
    }

    @Test
    fun theAddFormOnlyOpensOnAReadyListWithoutASearch() {
        backend.unlocked = false
        model.open("com.app")
        model.startAdd()
        assertFalse(model.adding)
        backend.unlocked = true
        model.open("com.app")
        model.setQuery("alp")
        model.startAdd()
        assertFalse(model.adding)
    }

    @Test
    fun typedTextGoesIntoTheBoxThatHasTheKeys() {
        model.open("com.some.app")
        model.startAdd()
        assertEquals("Some App", model.focusField(Field.TITLE))
        model.setFieldText("My bank")
        assertEquals("", model.focusField(Field.USERNAME))
        model.setFieldText("alice@example.com")
        model.focusField(Field.PASSWORD)
        model.setFieldText("s3cret")
        assertEquals("My bank", model.formTitle)
        assertEquals("alice@example.com", model.formUser)
        assertEquals("s3cret", model.formPassword)
        assertNull(model.nextField())
        model.blur()
        model.setFieldText("ignored: no box has the keys")
        assertEquals("s3cret", model.formPassword)
    }

    @Test
    fun nextGoesTitleThenUsernameThenPassword() {
        model.open("")
        model.startAdd()
        model.focusField(Field.TITLE)
        assertEquals(Field.USERNAME, model.nextField())
        model.focusField(Field.USERNAME)
        assertEquals(Field.PASSWORD, model.nextField())
    }

    @Test
    fun saveNeedsATitleAndAPassword() {
        model.open("")
        model.startAdd()
        model.focusField(Field.TITLE)
        model.setFieldText("  ")
        model.save()
        assertEquals(Problem.NEEDS_TITLE, model.problem)
        typeInto(Field.TITLE, "Bank")
        assertNull(model.problem) // the next edit clears the message
        model.save()
        assertEquals(Problem.NEEDS_PASSWORD, model.problem)
        assertTrue(backend.added.isEmpty())
        assertTrue(model.adding)
    }

    @Test
    fun generateFillsThePasswordAndShowsIt() {
        model.open("")
        model.startAdd()
        assertFalse(model.reveal)
        model.generate()
        assertEquals("G3n-erated-pw!", model.formPassword)
        assertTrue(model.reveal)
        model.toggleReveal()
        assertFalse(model.reveal)
    }

    @Test
    fun saveStoresTheLoginInTheOpenFolderTiedToTheApp() {
        model.open("com.some.app")
        model.selectTab(Tab.FOLDERS)
        model.openFolder("work")
        model.startAdd()
        typeInto(Field.TITLE, " Bank ")
        typeInto(Field.USERNAME, " alice ")
        typeInto(Field.PASSWORD, "pw1")
        model.save()
        val l = backend.added.single()
        assertEquals("Bank", l.title)
        assertEquals("alice", l.username)
        assertEquals("pw1", l.password)
        assertEquals("work", l.groupId)
        assertEquals("com.some.app", l.appPackage)
        assertFalse(model.adding)
        assertEquals("", model.formPassword) // nothing typed stays in the model
    }

    @Test
    fun saveAtTheTopStoresInTheMainFolderAndWithoutATieInABrowser() {
        host.tie = null
        model.open("com.android.chrome")
        model.startAdd()
        typeInto(Field.TITLE, "Site")
        typeInto(Field.PASSWORD, "pw")
        model.save()
        val l = backend.added.single()
        assertEquals("root", l.groupId)
        assertNull(l.appPackage)
    }

    @Test
    fun afterSavingTheNewLoginIsTheFirstOneInRecentAndOpened() {
        host.recent = listOf("a")
        model.open("com.none")
        model.startAdd()
        typeInto(Field.TITLE, "Fresh")
        typeInto(Field.PASSWORD, "pw")
        model.save()
        assertEquals(State.READY, model.state)
        assertEquals(Tab.RECENT, model.tab)
        assertEquals(listOf("Fresh", "Alpha"), titles())
        assertEquals("new", model.expandedId)
        assertEquals(listOf("new", "a"), host.recent)
    }

    @Test
    fun aChangeOnlyInMemoryIsAConflictToReview() {
        backend.addAnswer = Result.success(Change("new", false))
        model.open("")
        model.startAdd()
        typeInto(Field.TITLE, "T")
        typeInto(Field.PASSWORD, "pw")
        model.save()
        assertEquals(State.CONFLICT, model.state)
        assertFalse(model.adding)
        assertEquals("", model.formPassword)
    }

    @Test
    fun aFailedSaveKeepsWhatWasTypedAndSaysWhy() {
        backend.addAnswer = Result.failure(VaultException(VaultError.IO, "disk full"))
        model.open("")
        model.startAdd()
        typeInto(Field.TITLE, "T")
        typeInto(Field.PASSWORD, "pw")
        model.save()
        assertTrue(model.adding)
        assertEquals(State.READY, model.state)
        assertEquals("pw", model.formPassword)
        assertTrue(model.formError!!.startsWith("problem:"))
        assertFalse(model.saving)
        model.focusField(Field.TITLE)
        assertNull(model.formError) // the next edit clears it
    }

    @Test
    fun aLockedVaultDuringSaveGoesToTheUnlockCardAndDropsTheLogin() {
        backend.addAnswer = Result.failure(VaultException(VaultError.LOCKED, "locked"))
        model.open("")
        model.startAdd()
        typeInto(Field.TITLE, "T")
        typeInto(Field.PASSWORD, "pw")
        model.save()
        assertEquals(State.LOCKED, model.state)
        model.open("")
        assertFalse(model.adding)
        assertEquals("", model.formPassword)
    }

    @Test
    fun moreFieldsHandsTheValuesToTheAppScreenAndClosesThePicker() {
        model.open("com.some.app")
        model.startAdd()
        typeInto(Field.USERNAME, "alice")
        typeInto(Field.PASSWORD, "pw")
        model.moreFields()
        val l = host.screens.single()
        assertEquals("Some App", l.title)
        assertEquals("alice", l.username)
        assertEquals("pw", l.password)
        assertEquals("com.some.app", l.appPackage)
        assertEquals(1, host.closed)
        assertFalse(model.adding)
        assertEquals("", model.formPassword)
    }

    @Test
    fun cancelAndClosingTheFormDropEverythingTyped() {
        model.open("")
        model.startAdd()
        typeInto(Field.PASSWORD, "pw")
        model.cancelAdd()
        assertFalse(model.adding)
        assertEquals("", model.formPassword)
        model.startAdd()
        typeInto(Field.PASSWORD, "pw2")
        model.close()
        assertFalse(model.adding)
        assertEquals("", model.formPassword)
    }

    @Test
    fun browsersAreNotTiedAndOnlyOtherAppsAre() {
        assertTrue(Browsers.isBrowser("com.android.chrome"))
        assertFalse(Browsers.isBrowser("com.bank.app"))
        assertEquals("com.bank.app", Browsers.tiePackage("com.bank.app", "com.monsoonscript.keyboard"))
        assertNull(Browsers.tiePackage("com.android.chrome", "com.monsoonscript.keyboard"))
        assertNull(Browsers.tiePackage("com.monsoonscript.keyboard", "com.monsoonscript.keyboard"))
        assertNull(Browsers.tiePackage("", "com.monsoonscript.keyboard"))
    }
}
