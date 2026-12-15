package com.monsoonscript.keyboard.vault

import com.monsoonscript.vault.Change
import com.monsoonscript.vault.EntrySummary
import com.monsoonscript.vault.GroupListing
import com.monsoonscript.vault.GroupRef
import com.monsoonscript.vault.OtpCode
import com.monsoonscript.vault.VaultError
import com.monsoonscript.vault.VaultException
import com.monsoonscript.vault.VaultInfo
import com.monsoonscript.vault.VaultStatus

/**
 * What the keyboard's password picker shows and does (E1.14, D27 / D29 / D32 / D40 / D87), without any Android view: [VaultPanelView] only draws this and forwards
 * touches, and the unit tests drive it with a fake [Backend]. Nothing secret is ever held here: lists carry titles and user names only (D43); a password is fetched
 * when its chip is tapped, handed to [Host.typePassword] and wiped right after.
 *
 * Views of the list: "This app" (entries that store the app in front, only when there are some), "Recent" (what was typed last), and "All" (the folders).
 * A search query replaces whichever view is up. Tapping an entry opens it in place (chips Username / Password / Code, D87, D98); tapping a chip types it.
 * The "+" button opens the small add form (E1.25, D31): title, user name, password (typed or generated), Save, or "More fields" in the app.
 *
 * Every [Backend] call answers on the main thread; a [generation] number drops answers that arrive after the view moved on.
 */
internal class VaultPickerModel(private val backend: Backend, private val host: Host) {

    interface Backend {
        fun status(done: (Result<VaultStatus>) -> Unit)
        fun info(done: (Result<VaultInfo>) -> Unit)
        fun forApp(packageName: String, done: (Result<List<EntrySummary>>) -> Unit)
        fun summaries(ids: List<String>, done: (Result<List<EntrySummary>>) -> Unit)
        fun list(groupId: String?, done: (Result<GroupListing>) -> Unit)
        fun search(query: String, done: (Result<List<EntrySummary>>) -> Unit)
        fun password(id: String, done: (Result<CharArray>) -> Unit)

        /** The current one-time code of the entry, null when it has none (E1.18). Only the short-lived code comes back, never the key. */
        fun otpCode(id: String, done: (Result<OtpCode?>) -> Unit)

        /** Stores a new login (E1.25). The password is handed over once; the answer says whether it reached the file (D50: not saved = a conflict is waiting). */
        fun addLogin(login: NewLogin, done: (Result<Change>) -> Unit)
    }

    interface Host {
        /** A vault file has been chosen in the app (otherwise the panel offers to open the app). */
        val vaultConfigured: Boolean

        /** The field in front is a password field (D40: a password typed anywhere else is asked about first). */
        fun fieldIsPassword(): Boolean

        /** Plain text into the app (a user name). */
        fun typeText(text: String)

        /** A password into the app. The model wipes [chars] after this returns, so copy nothing out of it. */
        fun typePassword(chars: CharArray)

        /** Ids typed last, newest first (kept by the keyboard, not by the vault: using an entry never rewrites the vault file). */
        fun recentIds(): List<String>

        fun noteUsed(id: String)

        /** Words for a failure, in plain language. */
        fun describe(e: Throwable): String

        /** Something visible changed: redraw. */
        fun changed()

        /** Back to the keys (after a password was typed, D87). */
        fun closePicker()

        /** Runs [block] on the main thread after [delayMs] (the Code chip waits for the next code, D98). The model ignores it when it is no longer wanted. */
        fun after(delayMs: Long, block: () -> Unit)

        /** The title the add form starts with: the name of the app in front, blank when unknown or a browser (E1.25). */
        fun suggestedTitle(): String

        /** The app in front when a new login may be tied to it (its id is stored in the entry, D32); null for a browser or the keyboard's own app. */
        fun appToTie(): String?

        /** A random password for the add form, with the owner's generator settings. */
        fun generatePassword(): String

        /** "More fields": the app's full add screen opens with these values filled in. The keyboard's form is wiped by the model right after. */
        fun openAddScreen(login: NewLogin)
    }

    /** A login typed in the add form. [groupId] is the folder it goes into. [appPackage] ties it to the app in front (null = not tied). */
    class NewLogin(val title: String, val username: String, val password: String, val groupId: String, val appPackage: String?)

    enum class Field { TITLE, USERNAME, PASSWORD }

    /** Why Save did nothing (shown in the form until the next edit). */
    enum class Problem { NEEDS_TITLE, NEEDS_PASSWORD }

    enum class State { NO_VAULT, LOCKED, LOADING, READY, CONFLICT, ERROR }
    enum class Tab { APP, RECENT, FOLDERS }
    enum class ChipKind { USERNAME, PASSWORD, CODE }

    sealed class Row {
        class Folder(val ref: GroupRef) : Row()

        /** "Up" one folder; [name] is the folder you would come back to (null = the top). */
        class Up(val name: String?) : Row()
        class Item(val entry: EntrySummary) : Row()
    }

    var state = State.LOADING
        private set
    var message = ""
        private set
    var tab = Tab.RECENT
        private set

    /** Entries stored for the app in front exist: the "This app" chip is shown. */
    val hasApp: Boolean get() = matches.isNotEmpty()
    var rows: List<Row> = emptyList()
        private set

    /** The folder shown by [Tab.FOLDERS]: its name, or null at the top. */
    var folderName: String? = null
        private set
    var query = ""
        private set

    /** The entry opened in place, or null. */
    var expandedId: String? = null
        private set

    /** The password chip was tapped in a field that is not a password field: the panel asks "Type it here anyway?" (D40). */
    var asking = false
        private set

    /** The Code chip was tapped while the code was about to change: it is typed as soon as the next one is there (D98). The chip says so. */
    var waitingForCode = false
        private set

    val searching: Boolean get() = query.isNotBlank()

    // ---- the add form (E1.25). The typed password lives only here until Save / Cancel / More fields; the keyboard's own typing buffer holds the text of the focused box.

    /** The add form is up instead of the list. */
    var adding = false
        private set

    /** The box the keys are typing into, or null while the form is only shown. */
    var focus: Field? = null
        private set
    var formTitle = ""
        private set
    var formUser = ""
        private set
    var formPassword = ""
        private set

    /** The password is shown in the clear (after Generate, or when the eye was tapped); otherwise dots. */
    var reveal = false
        private set
    var problem: Problem? = null
        private set

    /** Save was tapped and the vault has not answered yet. */
    var saving = false
        private set

    /** Words for why Save failed (the form keeps what was typed); null otherwise. */
    var formError: String? = null
        private set

    private var generation = 0
    private var codeToken = 0
    private var packageName = ""
    private var binId: String? = null
    private var matches: List<EntrySummary> = emptyList()
    private var recents: List<EntrySummary> = emptyList()
    private var rootId = ""
    private var pendingExpand: String? = null
    private var folderId: String? = null
    private var folderPath: List<GroupRef> = emptyList()

    /** The panel was opened over [pkg] (the app in front; blank when unknown). Checks the vault and loads the first view. */
    fun open(pkg: String) {
        packageName = pkg
        val g = ++generation
        wipeForm()
        clearView()
        if (!host.vaultConfigured) {
            state = State.NO_VAULT
            host.changed()
            return
        }
        state = State.LOADING
        host.changed()
        backend.status { r ->
            if (g != generation) return@status
            r.onFailure { fail(it) }.onSuccess { s ->
                when {
                    !s.unlocked -> setState(State.LOCKED)
                    s.conflict -> setState(State.CONFLICT)
                    else -> load(g)
                }
            }
        }
    }

    /** The panel was closed: nothing stays in memory and answers still on their way are dropped. */
    fun close() {
        generation++
        cancelCode()
        wipeForm()
        pendingExpand = null
        clearView()
        matches = emptyList()
        recents = emptyList()
        state = State.LOADING
    }

    /** Whatever the Code chip was waiting for is dropped: another view or entry is up, or the panel closed. */
    private fun cancelCode() {
        codeToken++
        waitingForCode = false
    }

    private fun clearView() {
        rows = emptyList()
        message = ""
        query = ""
        expandedId = null
        asking = false
        folderId = null
        folderPath = emptyList()
        folderName = null
        binId = null
        matches = emptyList()
        recents = emptyList()
    }

    private fun setState(s: State) {
        state = s
        host.changed()
    }

    private fun fail(e: Throwable) {
        if ((e as? VaultException)?.code == VaultError.LOCKED) {
            setState(State.LOCKED)
            return
        }
        message = host.describe(e)
        setState(State.ERROR)
    }

    /** Info, then the entries for this app, then the recent ones; then the first view is chosen. */
    private fun load(g: Int) {
        backend.info { ri ->
            if (g != generation) return@info
            ri.onFailure { fail(it) }.onSuccess { info ->
                binId = info.recycleBinId
                rootId = info.rootId
                val afterApp = { found: List<EntrySummary> ->
                    matches = found
                    backend.summaries(host.recentIds()) { rr ->
                        if (g == generation) {
                            rr.onFailure { fail(it) }.onSuccess {
                                recents = it
                                state = State.READY
                                selectTab(if (matches.isNotEmpty()) Tab.APP else if (recents.isNotEmpty()) Tab.RECENT else Tab.FOLDERS)
                                expandSaved()
                            }
                        }
                    }
                }
                if (packageName.isBlank()) {
                    afterApp(emptyList())
                } else {
                    backend.forApp(packageName) { rf ->
                        if (g == generation) rf.onFailure { fail(it) }.onSuccess(afterApp)
                    }
                }
            }
        }
    }

    /** One of the chips. Leaves a search. */
    fun selectTab(t: Tab) {
        if (state != State.READY) return
        cancelCode()
        query = ""
        expandedId = null
        asking = false
        tab = t
        when (t) {
            Tab.APP -> rows = matches.map { Row.Item(it) }
            Tab.RECENT -> rows = recents.map { Row.Item(it) }
            Tab.FOLDERS -> {
                openFolder(folderId)
                return
            }
        }
        host.changed()
    }

    /** [id] null = the top folder. */
    fun openFolder(id: String?) {
        if (state != State.READY) return
        val g = ++generation
        cancelCode()
        expandedId = null
        asking = false
        backend.list(id) { r ->
            if (g != generation) return@list
            r.onFailure { fail(it) }.onSuccess { listing ->
                folderId = if (listing.path.size <= 1) null else listing.group.id
                folderPath = listing.path
                folderName = if (listing.path.size <= 1) null else listing.group.name
                if (searching) return@onSuccess
                val out = ArrayList<Row>()
                if (listing.path.size > 1) out.add(Row.Up(listing.path.getOrNull(listing.path.size - 2)?.takeIf { listing.path.size > 2 }?.name))
                listing.groups.filter { it.id != binId }.forEach { out.add(Row.Folder(it)) }
                listing.entries.forEach { out.add(Row.Item(it)) }
                rows = out
                host.changed()
            }
        }
    }

    private fun up() {
        val parent = if (folderPath.size >= 2) folderPath[folderPath.size - 2].id else null
        openFolder(if (folderPath.size <= 2) null else parent)
    }

    /** The text of the search bar changed. Blank = back to the view that was up. */
    fun setQuery(q: String) {
        if (state != State.READY) return
        val clean = q.trim()
        if (clean == query) return
        cancelCode()
        expandedId = null
        asking = false
        if (clean.isEmpty()) {
            query = ""
            selectTab(tab)
            return
        }
        query = clean
        val g = ++generation
        backend.search(clean) { r ->
            if (g != generation) return@search
            r.onFailure { fail(it) }.onSuccess { found ->
                rows = found.map { Row.Item(it) }
                host.changed()
            }
        }
    }

    /** A row was tapped: a folder opens, "up" goes up, an entry opens in place (or closes when it already was). */
    fun tapRow(index: Int) {
        val row = rows.getOrNull(index) ?: return
        when (row) {
            is Row.Folder -> openFolder(row.ref.id)
            is Row.Up -> up()
            is Row.Item -> {
                cancelCode()
                expandedId = if (expandedId == row.entry.id) null else row.entry.id
                asking = false
                host.changed()
            }
        }
    }

    fun expandedEntry(): EntrySummary? {
        val id = expandedId ?: return null
        for (r in rows) if (r is Row.Item && r.entry.id == id) return r.entry
        return null
    }

    /** The chips an opened entry offers: nothing for a blank user name, nothing for an entry without a password or without a one-time code. */
    fun chipsFor(e: EntrySummary): List<ChipKind> {
        val out = ArrayList<ChipKind>(3)
        if (e.username.isNotEmpty()) out.add(ChipKind.USERNAME)
        if (e.hasPassword) out.add(ChipKind.PASSWORD)
        if (e.hasOtp) out.add(ChipKind.CODE)
        return out
    }

    fun tapChip(kind: ChipKind) {
        val e = expandedEntry() ?: return
        when (kind) {
            ChipKind.USERNAME -> {
                host.typeText(e.username)
                host.noteUsed(e.id)
                host.changed()
            }
            ChipKind.PASSWORD -> {
                if (!host.fieldIsPassword()) {
                    asking = true
                    host.changed()
                } else {
                    typePassword(e)
                }
            }
            ChipKind.CODE -> if (!waitingForCode) typeCode(e, retried = false)
        }
    }

    /** The answer to "Type it here anyway?". */
    fun answerAsk(yes: Boolean) {
        if (!asking) return
        asking = false
        val e = expandedEntry()
        if (yes && e != null) typePassword(e) else host.changed()
    }

    private fun typePassword(e: EntrySummary) {
        val g = generation
        backend.password(e.id) { r ->
            if (g != generation) {
                r.getOrNull()?.fill('\u0000') // the panel closed meanwhile: nothing is typed
                return@password
            }
            r.onFailure { fail(it) }.onSuccess { chars ->
                try {
                    host.typePassword(chars)
                } finally {
                    chars.fill('\u0000')
                }
                host.noteUsed(e.id)
                host.closePicker()
            }
        }
    }

    /**
     * The Code chip (D98): the current code is typed at once, unless fewer than [OtpFormat.MIN_SECONDS_TO_TYPE] seconds are left: then the chip says it is
     * waiting, and the next code is typed as soon as it is valid (it is asked for once more; whatever it says then is typed, so there is no endless waiting).
     * The picker closes afterwards like after a password (D87). A different view or entry, or closing the panel, drops the wait.
     */
    private fun typeCode(e: EntrySummary, retried: Boolean) {
        val g = generation
        val token = ++codeToken
        backend.otpCode(e.id) { r ->
            if (g != generation || token != codeToken) return@otpCode
            r.onFailure {
                waitingForCode = false
                fail(it)
            }.onSuccess { code ->
                if (code == null) { // the entry lost its code meanwhile
                    waitingForCode = false
                    host.changed()
                } else if (!retried && OtpFormat.shouldWait(code.secondsLeft, code.period)) {
                    waitingForCode = true
                    host.changed()
                    host.after(code.secondsLeft * 1000L + NEXT_CODE_MARGIN_MS) {
                        if (g == generation && token == codeToken) typeCode(e, retried = true)
                    }
                } else {
                    waitingForCode = false
                    host.typeText(code.code)
                    host.noteUsed(e.id)
                    host.closePicker()
                }
            }
        }
    }

    // ---------------------------------------------------------------- the add form (E1.25, D31)

    /** The "+" button. Only while the list is up. */
    fun startAdd() {
        if (state != State.READY || adding || searching) return
        cancelCode()
        asking = false
        expandedId = null
        adding = true
        focus = null
        formTitle = host.suggestedTitle()
        formUser = ""
        formPassword = ""
        reveal = false
        problem = null
        formError = null
        saving = false
        host.changed()
    }

    /** Back to the list; whatever was typed is dropped. */
    fun cancelAdd() {
        if (!adding || saving) return
        wipeForm()
        host.changed()
    }

    /** A box was tapped: the keys type into it. Returns the text the keyboard's typing buffer starts with. */
    fun focusField(f: Field): String {
        if (!adding || saving) return ""
        focus = f
        problem = null
        formError = null
        host.changed()
        return textOf(f)
    }

    /** The keys are done (the keyboard goes back to being a panel). The boxes keep their text. */
    fun blur() {
        if (focus == null) return
        focus = null
        host.changed()
    }

    fun textOf(f: Field): String = when (f) {
        Field.TITLE -> formTitle
        Field.USERNAME -> formUser
        Field.PASSWORD -> formPassword
    }

    /** What the keyboard typed so far into the focused box. Ignored when no box has the keys. */
    fun setFieldText(text: String) {
        if (!adding || saving) return
        when (focus ?: return) {
            Field.TITLE -> formTitle = text
            Field.USERNAME -> formUser = text
            Field.PASSWORD -> formPassword = text
        }
        problem = null
        formError = null
        host.changed()
    }

    /** The next box (Title > User name > Password); null after the password. */
    fun nextField(): Field? = when (focus) {
        Field.TITLE -> Field.USERNAME
        Field.USERNAME -> Field.PASSWORD
        else -> null
    }

    fun generate() {
        if (!adding || saving) return
        formPassword = host.generatePassword()
        reveal = true
        problem = null
        formError = null
        host.changed()
    }

    fun toggleReveal() {
        if (!adding) return
        reveal = !reveal
        host.changed()
    }

    /** A title and a password are needed; the user name may stay empty. */
    private fun checkForm(): Problem? = when {
        formTitle.isBlank() -> Problem.NEEDS_TITLE
        formPassword.isEmpty() -> Problem.NEEDS_PASSWORD
        else -> null
    }

    private fun login(): NewLogin = NewLogin(formTitle.trim(), formUser.trim(), formPassword, folderId ?: rootId, host.appToTie())

    fun save() {
        if (!adding || saving) return
        val bad = checkForm()
        formError = null
        if (bad != null) {
            problem = bad
            host.changed()
            return
        }
        val g = generation
        val entry = login()
        focus = null
        saving = true
        host.changed()
        backend.addLogin(entry) { r ->
            if (g != generation || !adding) return@addLogin
            saving = false
            r.onFailure {
                if ((it as? VaultException)?.code == VaultError.LOCKED) {
                    fail(it) // locked meanwhile: the unlock card first; the typed login is dropped when the picker opens again
                } else {
                    formError = host.describe(it) // the form stays with what was typed, so nothing is lost
                    host.changed()
                }
            }.onSuccess { c ->
                wipeForm()
                val id = c.id
                if (!c.saved || id == null) { // only in memory: a conflict is waiting (D50)
                    setState(State.CONFLICT)
                } else {
                    host.noteUsed(id)
                    pendingExpand = id
                    open(packageName) // reload: the new login is on top of Recent (or in "This app") and opened
                }
            }
        }
    }

    /** "More fields": the app's add screen takes over with what was typed; the keyboard's form is wiped and the picker closes. */
    fun moreFields() {
        if (!adding || saving) return
        val entry = login()
        wipeForm()
        host.openAddScreen(entry)
        host.closePicker()
    }

    private fun expandSaved() {
        val id = pendingExpand ?: return
        pendingExpand = null
        if (rows.any { it is Row.Item && it.entry.id == id }) {
            expandedId = id
            host.changed()
        }
    }

    /** Nothing typed stays: the strings are dropped (a String cannot be overwritten, so they only live as long as this form did). */
    private fun wipeForm() {
        adding = false
        focus = null
        formTitle = ""
        formUser = ""
        formPassword = ""
        reveal = false
        problem = null
        formError = null
        saving = false
    }

    companion object {
        /** Extra time after the step ends before the next code is asked for, so the vault's clock is surely in the new step. */
        const val NEXT_CODE_MARGIN_MS = 400L
        const val RECENT_MAX = 8

        /** [id] first, any earlier copy of it dropped, at most [max] kept. Pure so the keyboard's storage can be tested. */
        fun pushRecent(list: List<String>, id: String, max: Int = RECENT_MAX): List<String> {
            val out = ArrayList<String>(max)
            out.add(id)
            for (x in list) if (x != id && out.size < max) out.add(x)
            return out
        }
    }
}
