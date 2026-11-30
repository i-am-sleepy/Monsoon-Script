package com.monsoonscript.vault;

import android.net.Uri;
import android.os.ParcelFileDescriptor;
import com.monsoonscript.vault.BackupInfo;
import com.monsoonscript.vault.Change;
import com.monsoonscript.vault.CheckReport;
import com.monsoonscript.vault.CleanResult;
import com.monsoonscript.vault.EntryDetail;
import com.monsoonscript.vault.EntryDraft;
import com.monsoonscript.vault.EntrySummary;
import com.monsoonscript.vault.FolderItem;
import com.monsoonscript.vault.GroupListing;
import com.monsoonscript.vault.HistoryItem;
import com.monsoonscript.vault.ImportResult;
import com.monsoonscript.vault.OtpCode;
import com.monsoonscript.vault.PasskeyCreate;
import com.monsoonscript.vault.PasskeyCreated;
import com.monsoonscript.vault.PasskeyItem;
import com.monsoonscript.vault.VaultInfo;
import com.monsoonscript.vault.VaultStatus;

/**
 * E1.13 (D44): what the app and the keyboard may ask of the vault process. A thin mirror of VaultSession (see its documentation
 * for the meaning of each call). Failures arrive as an IllegalStateException carrying a VaultError code (VaultWire); VaultClient turns
 * them back into VaultException. Calls block until the vault's single engine thread has done the work, so never call from the main thread.
 */
interface IVault {
    /** Process id of the vault process (the tests prove it differs from the caller's). */
    int processId();
    VaultStatus status();
    VaultInfo info();

    /** [file] is a document Uri the owner picked (D35) or a file Uri. [tune]: run the key-derivation benchmark (tests pass false). */
    void create(in Uri file, String name, in char[] password, in byte[] keyFile, boolean tune);
    void open(in Uri file, in char[] password, in byte[] keyFile, boolean readOnly);
    void lock();
    /** Inactivity time after which the open vault locks by itself, in milliseconds; 0 = never (D38: 5 minutes until it becomes a setting). */
    void setAutoLock(long inactivityMs);

    GroupListing list(String groupId);
    List<EntrySummary> search(String query);
    /** Entries that store this Android package as an app link (E1.14, D32). */
    List<EntrySummary> forApp(String packageName);
    /** The entries to offer for a login field in another app or website (Autofill): by web address when given, else by the app's package name. */
    List<EntrySummary> matches(String webDomain, String packageName);
    /** Summaries for these ids, same order; missing ones are left out (the picker's recent list). */
    List<EntrySummary> summaries(in List<String> ids);
    EntryDetail entry(String id);
    char[] password(String id);
    String fieldValue(String id, String name);
    /** The current one-time code of the entry, or null when it has none (E1.18); the secret stays in the vault process. */
    OtpCode otpCode(String id);
    /** Checks a typed or pasted one-time code key (otpauth:// link or secret) and returns the code it gives now; INVALID when it is not usable. Stores nothing. */
    OtpCode otpCheck(String text);
    /** Writes the decrypted attached file [name] of the entry to the picked place [dest] (E1.17); the bytes never travel through Binder. */
    void saveAttachment(String id, String name, in Uri dest);

    Change saveEntry(in EntryDraft draft);
    Change deleteEntry(String id);
    Change moveEntry(String id, String groupId);
    /** Takes an entry out of the recycle bin and puts it back into the folder it was deleted from, or the root when that folder is gone (E1.24). */
    Change restoreEntry(String id);
    /** Every folder, the root first, indented by depth, without the recycle bin: the places for "Move to folder" (E1.24). */
    List<FolderItem> folders();
    /** The older versions of an entry, newest first (E1.24). */
    List<HistoryItem> history(String id);
    /** One older version, read only; the password is not in it, see historyPassword. */
    EntryDetail historyEntry(String id, int index);
    char[] historyPassword(String id, int index);
    /** Makes an older version the entry's current one; what it was before goes into the history first, so nothing is lost. Attached files stay as they are. */
    Change restoreVersion(String id, int index);
    Change createGroup(String parentId, String name);
    Change renameGroup(String id, String name);
    Change deleteGroup(String id);
    Change emptyRecycleBin();

    /**
     * Imports the logins of a CSV file the owner picked (Google Password Manager, Chrome, Bitwarden, ...) into the folder [folderName] (created when it is
     * missing) and saves once (E1.23, D104). The file is read in the vault process, so no password crosses Binder. INVALID with a sentence for the owner when
     * the file cannot be used; nothing is changed then.
     */
    ImportResult importLogins(in Uri file, String folderName);

    /**
     * The same import for what another app hands over through Android's credential transfer (E1.29, D111): the transfer text (CXF JSON) is read from [data], the
     * read end of a pipe the app writes into, so it never has to fit in one Binder message and is never written to a file.
     */
    ImportResult importTransfer(in ParcelFileDescriptor data, String folderName);

    /** The vault check (E1.28): copies of the same login, one login saved with different passwords, one password on several sites. */
    CheckReport check();

    /** Moves the extra copies of exact duplicates (same login, same password; the newest stays) to the recycle bin. Refused when the vault has no recycle bin. */
    CleanResult cleanDuplicates();

    /**
     * Passkeys (E1.30, D113). The vault finds them, makes them and signs with them; the private key never leaves this process.
     * [passkeysFor]: the passkeys for a site (relying party id), narrowed to [credentialIds] (base64url) when that list is not empty.
     */
    List<PasskeyItem> passkeysFor(String rpId, in List<String> credentialIds);

    /** Makes a new passkey, stores it (one save) and returns its entry and the registration JSON. INVALID when the site already has one of [PasskeyCreate.excludeIds]. */
    PasskeyCreated createPasskey(in PasskeyCreate request);

    /** Signs a sign-in with the passkey of [entryId] and returns the authentication JSON. [clientDataJson] is null for a browser. */
    String signPasskey(String entryId, in byte[] clientDataHash, in byte[] clientDataJson, boolean userVerified);

    /** The kept earlier versions of the open vault, newest first (E1.16). */
    List<BackupInfo> backups();
    /** Replaces the vault file with that kept version (the current one is kept first) and LOCKS the vault: the restored file has its own master password. */
    void restoreBackup(String id);
    /** The same with a KeePass file the owner picked (checked before anything is touched). */
    void restoreFromFile(in Uri file);

    Change retrySave();
    Change resolve(int choice, in char[] password, in byte[] keyFile);
}
