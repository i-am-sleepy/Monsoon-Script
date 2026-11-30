# KeePassDX code copied or adapted into our own files (D46)

The engine modules (`:database`, `:crypto`) are used UNCHANGED through the git submodule `third_party/keepassdx` (D47) and are never listed here.
Every piece of KeePassDX code that we COPY or ADAPT (for example from its `:app` module) gets one line here: our file, the upstream file, the upstream release tag it
was taken from, why we copied it instead of writing our own, and how to re-sync it. Each such file keeps its GPL header and lives in its own package.
The owner is told when a non-trivial piece is taken (D46).

| Our file | Upstream file | Release tag | Why | How to re-sync |
|---|---|---|---|---|
| `app/src/main/assets/passkey/privileged_apps_google.json` | `app/src/free/assets/passkeys_privileged_apps_google.json` | 4.5.8 | Google's list of browsers whose passkey requests may carry a web origin (a data file, not code; keeps the same format Android's `CallingAppInfo.getOrigin` reads) | Copy the upstream file again (the weekly watcher flags a new KeePassDX release) |
| `app/src/main/assets/passkey/privileged_apps_community.json` | `app/src/free/assets/passkeys_privileged_apps_community.json` | 4.5.8 | KeePassDX's community list of further trusted browsers; ONE change: a trailing comma before `]` removed so the file is valid JSON (Android's JSON reader would read it as an extra null) | Copy again, then remove any trailing comma |
