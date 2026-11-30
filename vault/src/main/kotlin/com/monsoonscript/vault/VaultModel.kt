package com.monsoonscript.vault

import android.os.Parcelable
import kotlinx.parcelize.Parcelize

/*
 * E1.13 (D26): the data that crosses the boundary between our app and the KeePassDX engine. Nothing here refers to an engine class,
 * so the app, the keyboard and the vault process share these types and an engine upgrade never reaches them (VaultSession is the only
 * adapter). Ids are strings: a KDBX UUID ("8f3a..."), or "i<number>" for a folder of an old KeePass 1 (KDB) file.
 * Secrets (password, protected fields) are NOT part of these lists: they are fetched one at a time (D43: shown only on tap).
 * Times are epoch milliseconds.
 */

/** Error codes of [VaultException]; the service carries them across the process boundary inside an IllegalStateException (see VaultWire). */
object VaultError {
    const val WRONG_CREDENTIALS = 1
    const val FILE_NOT_FOUND = 2
    /** Not a KeePass file, or damaged. */
    const val NOT_A_VAULT = 3
    /** Newer or unknown format, cipher or key type. */
    const val UNSUPPORTED = 4
    /** The key-derivation settings need more memory than the phone has free (the vault is not opened instead of crashing). */
    const val TOO_HEAVY = 5
    const val IO = 6
    const val LOCKED = 7
    const val NOT_FOUND = 8
    /** The vault file changed since it was opened and saving would overwrite it (D50): nothing was written. */
    const val CHANGED_ELSEWHERE = 9
    const val READ_ONLY = 10
    /** A bad argument (a folder name that is not allowed, a custom field named like a standard one, ...). */
    const val INVALID = 11
    /** An attached file is bigger than the limit (E1.17, D97). */
    const val TOO_BIG = 12
    const val INTERNAL = 99
}

/** How to settle a vault file that changed elsewhere (D50). */
object Resolve {
    /** Merge the file's current content into my changes, then save (needs the master password again). */
    const val MERGE = 1
    /** Keep my version: overwrite the file. */
    const val OVERWRITE = 2
    /** Keep the file's version: my unsaved changes are dropped (needs the master password again). */
    const val KEEP_FILE = 3
}

class VaultException(val code: Int, message: String, cause: Throwable? = null) : Exception(message, cause)

/**
 * Binder carries only a few exception types, and ServiceSpecificException is not public API. So a [VaultException] crosses the process
 * boundary as an IllegalStateException whose message starts with a marker; the client decodes it again.
 */
internal object VaultWire {
    private const val PREFIX = "vault-error:"

    fun encode(e: VaultException): IllegalStateException = IllegalStateException("$PREFIX${e.code}:${e.message ?: ""}")

    fun decode(e: IllegalStateException): VaultException? {
        val text = e.message?.takeIf { it.startsWith(PREFIX) } ?: return null
        val rest = text.substring(PREFIX.length)
        val colon = rest.indexOf(':')
        val code = (if (colon > 0) rest.substring(0, colon).toIntOrNull() else null) ?: return null
        return VaultException(code, rest.substring(colon + 1))
    }
}

@Parcelize
data class VaultStatus(
    val unlocked: Boolean,
    /** There are changes that could not be written yet (see [conflict], or a write error: call retrySave). */
    val dirty: Boolean,
    /** The file changed elsewhere and the owner has to choose (D50); pending changes stay in memory meanwhile. */
    val conflict: Boolean,
    val readOnly: Boolean,
) : Parcelable

@Parcelize
data class VaultInfo(
    val name: String,
    val entryCount: Int,
    val cipher: String,
    val formatVersion: String,
    val rootId: String,
    val recycleBinId: String?,
) : Parcelable

/** Result of every call that changes the vault. [saved] is false when the change is only in memory (a conflict is waiting, D50). */
@Parcelize
data class Change(val id: String?, val saved: Boolean) : Parcelable

@Parcelize
data class GroupRef(val id: String, val name: String, val entries: Int, val groups: Int) : Parcelable

@Parcelize
data class EntrySummary(
    val id: String,
    val groupId: String,
    val title: String,
    val username: String,
    val url: String,
    val hasPassword: Boolean,
    val modified: Long,
    /** The entry holds a usable one-time code (time-based or Steam; E1.18): the picker offers its Code chip. */
    val hasOtp: Boolean = false,
) : Parcelable

/** One folder: its sub-folders and entries, and the path from the root (the last item of [path] is the folder itself). */
@Parcelize
data class GroupListing(
    val group: GroupRef,
    val path: List<GroupRef>,
    val groups: List<GroupRef>,
    val entries: List<EntrySummary>,
) : Parcelable

/** A custom field. [value] is null for a protected field (fetch it with fieldValue) and, in a draft, means "keep the stored value". */
@Parcelize
data class FieldItem(val name: String, val value: String?, val protect: Boolean) : Parcelable

@Parcelize
data class EntryDetail(
    val summary: EntrySummary,
    val notes: String,
    val fields: List<FieldItem>,
    val created: Long,
    /** Null when the entry never expires. */
    val expires: Long?,
    val historyCount: Int,
    /** The files attached to the entry (E1.17), by name. */
    val attachments: List<AttachmentItem> = emptyList(),
    /** The kind of one-time code the entry holds ([OtpKind]), 0 = none (E1.18). The key itself is not in [fields]. */
    val otp: Int = 0,
) : Parcelable

/**
 * What the edit form sends back. [id] null = a new entry in [groupId]. [password] null = keep the stored password.
 * [fields] is the complete list of custom fields after the edit: a stored field missing from it is removed.
 */
@Parcelize
data class EntryDraft(
    val id: String?,
    val groupId: String,
    val title: String,
    val username: String,
    val password: String?,
    val url: String,
    val notes: String,
    val fields: List<FieldItem>,
    /** Names of attached files to remove (E1.17); none = attachments stay as they are. */
    val removeAttachments: List<String> = emptyList(),
    /** Files to attach (E1.17): read in the vault process from the picked Uri. A name that already exists is replaced. */
    val newAttachments: List<NewAttachment> = emptyList(),
    /**
     * The one-time code key (E1.18, D98): null = keep what is stored, blank = remove it, otherwise a typed or pasted secret key or otpauth:// link that the
     * vault process checks (INVALID when unusable) and stores as the protected field "otp".
     */
    val otp: String? = null,
) : Parcelable

/** One earlier version of the vault file that the app kept before replacing it (E1.16, D36, D94). [id] is the backup's file name; [time] is when it was kept. */
@Parcelize
data class BackupInfo(
    val id: String,
    val time: Long,
    val size: Long,
) : Parcelable

/** A file attached to an entry (E1.17). [size] is the size as stored in the vault. */
@Parcelize
data class AttachmentItem(
    val name: String,
    val size: Long,
) : Parcelable

/** A file the owner picked to attach: [name] is what it is called inside the entry, [uri] is read by the vault process. */
@Parcelize
data class NewAttachment(
    val name: String,
    val uri: android.net.Uri,
) : Parcelable

/** One place an entry can be moved to (E1.24): [depth] 0 is the root (shown as the main folder), sub-folders are one deeper each. The recycle bin is never listed. */
@Parcelize
data class FolderItem(val id: String, val name: String, val depth: Int) : Parcelable

/** One older version of an entry (E1.24). [index] is the version's place in the entry's history, to be sent back to read or restore it. */
@Parcelize
data class HistoryItem(val index: Int, val modified: Long, val title: String, val username: String) : Parcelable

/**
 * What importing a CSV file did (E1.23, D104). [added]: new logins. [keptBoth]: new entries whose login (same site and user name) was already stored with a
 * DIFFERENT password; they carry a note, nothing was replaced. [skipped]: the same login with the same password was already there. [notLogins]: notes, cards
 * and the like. [noPassword]: logins with no password in the file. [failed]: rows the engine could not store. [codesDropped]: logins stored without their
 * one-time code because the key in the file was not usable. [groupId]: the folder the entries went to (null when nothing was added). [saved]: false when the
 * vault file changed elsewhere and the import waits in memory (D50).
 */
@Parcelize
data class ImportResult(
    val format: String,
    val added: Int,
    val keptBoth: Int,
    val skipped: Int,
    val notLogins: Int,
    val noPassword: Int,
    val failed: Int,
    val codesDropped: Int,
    val groupId: String?,
    val saved: Boolean,
    /** Passkeys the transfer held (E1.29). */
    val passkeys: Int = 0,
    /** Of those, stored as new entries (E1.30.3). */
    val passkeysAdded: Int = 0,
    /** Of those, already in the vault (same site and credential id), so left alone. What is left of [passkeys] could not be read or stored. */
    val passkeysSkipped: Int = 0,
) : Parcelable

/** What a group on the vault check screen (E1.28) is. */
object CheckKind {
    /** The same login with the same password; the first item is the newest, the copy that stays when the extra copies are cleaned up. */
    const val EXACT = 0

    /** The same login saved with different passwords (one item per password). Never cleaned up by itself. */
    const val SAME_LOGIN = 1

    /** One password used for different logins (one item per login). */
    const val REUSED = 2
}

/** One group of logins that belong together on the vault check screen. */
@Parcelize
data class CheckGroup(val kind: Int, val items: List<EntrySummary>) : Parcelable

/** The vault check (E1.28): how many logins were looked at and the groups found. No password is in it. */
@Parcelize
data class CheckReport(val logins: Int, val groups: List<CheckGroup>) : Parcelable

/** Answer of the clean-up (E1.28): [moved] extra copies went to the recycle bin; [saved] false = a conflict is waiting (D50). */
@Parcelize
data class CleanResult(val moved: Int, val saved: Boolean) : Parcelable

/** The kinds of one-time code an entry can hold (E1.18, D98). */
object OtpKind {
    /** Time-based (RFC 6238): the usual 6 digits that change every 30 seconds. */
    const val TOTP = 1
    /** Steam Guard style: 5 letters/digits, time-based. */
    const val STEAM = 2
    /** Counter-based (RFC 4226), e.g. stored by another app: NOT supported, so there is no code for it, only this kind so the screens can say so. */
    const val HOTP = 3
}

/**
 * The current one-time code of an entry (E1.18). [code] has no spaces. [secondsLeft] is how long it stays valid (1..[period]), [period] the length of one
 * step in seconds, [kind] is [OtpKind.TOTP] or [OtpKind.STEAM]. The secret itself never leaves the vault process: only this short-lived code does.
 */
@Parcelize
data class OtpCode(
    val code: String,
    val secondsLeft: Int,
    val period: Int,
    val kind: Int,
) : Parcelable

/** One passkey the vault holds for a site (E1.30, D112): enough to show it in Android's list. The private key never leaves the vault process. */
@Parcelize
data class PasskeyItem(val entryId: String, val title: String, val username: String, val credentialId: String) : Parcelable

/**
 * A request to make a new passkey (E1.30): the vault process creates the key, stores the entry and answers with the registration JSON. [clientDataJson] is
 * only given for an ordinary app (a browser sends its own). The "none" attestation does not sign the client data, so its hash is not needed here. [excludeIds]: credential ids the site already knows (base64url).
 */
@Parcelize
class PasskeyCreate(
    val rpId: String,
    val rpName: String,
    val userId: String,
    val userName: String,
    val userDisplayName: String,
    val clientDataJson: ByteArray?,
    val userVerified: Boolean,
    val excludeIds: List<String>,
) : Parcelable

/** The new passkey's entry and the `registrationResponseJson` for the site (E1.30). */
@Parcelize
data class PasskeyCreated(val entryId: String, val responseJson: String) : Parcelable
