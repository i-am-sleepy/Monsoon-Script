package com.monsoonscript.keyboard

/**
 * What this build contains (product flavor, E5 / D133): the LITE app. The full flavor has its own copy of this object with everything on
 * (app/src/full). The values are constants, so R8 drops the code behind a `false` from the APK. Both copies must declare the same names.
 */
internal object Variant {
    /** The password manager: vault screens, the picker in the keyboard, Autofill, passkeys. */
    const val PASSWORDS = false

    /** Offline voice typing with downloaded models (needs the native engine). Google voice typing is in every build. */
    const val LOCAL_VOICE = false

    /** Background pictures in themes, and with them every blur. */
    const val PICTURES = false

    /** The moving level display (waveform, breathing ring) while the microphone listens; off = a plain "Listening…". */
    const val LIVE_WAVEFORM = false
}
