plugins {
    id("com.android.application")
    id("org.jetbrains.kotlin.android")
}

// E5 (D133): two apps from one source. "full" is the keyboard with everything; "lite" is a separate, much smaller app that installs next to it
// (own application id, own name) and has no password manager, no offline voice engine, no emoji font, no background pictures / blur, no moving
// voice waveform, and smaller word lists. What differs lives in app/src/full and app/src/lite; app/src/main is shared. See ARCHITECTURE.md "Two apps".

// CI sets KEYSTORE_PATH (+ KEYSTORE_PASSWORD, KEY_ALIAS, KEY_PASSWORD) from GitHub Secrets.
// Without them the release build falls back to the debug key (installs, but cannot update over a differently signed build).
val releaseKeystore: String? = System.getenv("KEYSTORE_PATH")?.takeIf { it.isNotBlank() }

// The native voice engine (G5, D66: transcribe.cpp + a small JNI layer, arm64 only) is built only when its submodule is checked out,
// like the vault engine (D64): a plain checkout still builds the keyboard without it, and the app then offers no local voice model.
val withVoiceNative = File(rootDir, "third_party/transcribe.cpp/CMakeLists.txt").exists()

android {
    namespace = "com.monsoonscript.keyboard"
    compileSdk = 36 // the KeePassDX modules (:vault) are compiled against 36 and AGP refuses a lower compileSdk in the app

    defaultConfig {
        applicationId = "com.monsoonscript.keyboard"
        minSdk = 26
        targetSdk = 34
        // Must increase on every build so a new APK can update the installed one.
        versionCode = System.getenv("GITHUB_RUN_NUMBER")?.toIntOrNull() ?: 1
        versionName = "0.1.1"
        if (withVoiceNative) {
            ndk { abiFilters += "arm64-v8a" }
        }
    }

    if (withVoiceNative) {
        ndkVersion = "25.2.9519653" // the NDK the engine workflow already installs (E1)
        externalNativeBuild {
            cmake {
                path = file("src/main/cpp/CMakeLists.txt")
                version = "3.22.1"
            }
        }
    }

    flavorDimensions += "tier"
    productFlavors {
        create("full") {
            dimension = "tier"
        }
        create("lite") {
            dimension = "tier"
            applicationIdSuffix = ".lite"
            versionNameSuffix = "-lite"
            // The native voice engine is not part of the lite app: its CMake project builds an empty stand-in (seconds, not minutes), which is dropped below.
            externalNativeBuild { cmake { arguments += "-DMONSOON_LITE=ON" } }
        }
    }

    signingConfigs {
        if (releaseKeystore != null) {
            create("release") {
                storeFile = file(releaseKeystore)
                storeType = "pkcs12"
                storePassword = System.getenv("KEYSTORE_PASSWORD")
                keyAlias = System.getenv("KEY_ALIAS")
                keyPassword = System.getenv("KEY_PASSWORD")
            }
        }
    }

    buildTypes {
        release {
            isMinifyEnabled = true
            isShrinkResources = true
            proguardFiles(getDefaultProguardFile("proguard-android-optimize.txt"), "proguard-rules.pro")
            signingConfig = signingConfigs.getByName(if (releaseKeystore != null) "release" else "debug")
        }
    }

    compileOptions {
        sourceCompatibility = JavaVersion.VERSION_17
        targetCompatibility = JavaVersion.VERSION_17
    }
    kotlinOptions {
        jvmTarget = "17"
    }

    // The prediction packs are memory-mapped straight from the APK, so they must not be compressed (ime/PackLoader.kt).
    // Same for the emoji font (E2): Typeface.createFromAsset maps an uncompressed asset instead of copying 10 MB into memory.
    androidResources {
        noCompress += "mslm"
        noCompress += "ttf"
    }

    // No signing-block metadata blob for Google; smaller APK.
    dependenciesInfo {
        includeInApk = false
        includeInBundle = false
    }

    lint {
        checkReleaseBuilds = false
    }
}

// The lite app carries no native voice library (the empty stand-in its CMake build makes is left out).
androidComponents {
    onVariants(selector().withFlavor("tier" to "lite")) { variant ->
        variant.packaging.jniLibs.excludes.add("**/libmonsoonvoice.so")
    }
}

dependencies {
    // Everything below up to the tests is the password manager: only the full app has it (E5, D133).
    // E1.13: the password-manager adapter (runs in its own process, D44). Brings the KeePassDX engine along; its R8 rules ride in consumer-rules.pro.
    "fullImplementation"(project(":vault"))

    // E1.21 (D102, owner allowed): builds the content and style of Android 11+ inline Autofill suggestions (the chips in the keyboard strip).
    "fullImplementation"("androidx.autofill:autofill:1.3.0")

    // E1.29 (D111, owner allowed in D106): receives the logins another app hands over through Android's credential transfer (Credential Exchange Format).
    // Used only by the Import screen, behind one small class (CredentialTransfer). The second part is the Play-services version for phones below Android 14.
    "fullImplementation"("androidx.credentials.providerevents:providerevents:1.0.0-beta01")
    "fullImplementation"("androidx.credentials.providerevents:providerevents-play-services:1.0.0-beta01")

    // E1.30.4 (D113, owner allowed in D106): the vault as an Android passkey provider (Credential Manager, Android 14+). Named here on purpose: the compile
    // classpath must not depend on what the providerevents library happens to bring along.
    "fullImplementation"("androidx.credentials:credentials:1.5.0")

    // Pure-JVM unit tests for the language engines (run in CI, see .github/workflows/build.yml).
    testImplementation("junit:junit:4.13.2")
    // The tests of the password manager's screens (app/src/testFull) run against the full app only.
}
