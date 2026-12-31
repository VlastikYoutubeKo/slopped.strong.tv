plugins {
    id("com.android.application")
}

// Verze = verze tabule (assets/app/VERSION) + revision.txt pro změny jen v téhle aplikaci. Stejně počítá Updater.codeOf.
val osVersion = file("src/main/assets/app/VERSION").readText().trim()
val revision = file("revision.txt").readText().trim().toInt()
val (major, minor, patch) = osVersion.split(".").map { it.toInt() }

android {
    namespace = "cz.plain.odjezdytv"
    compileSdk {
        version = release(37)
    }

    defaultConfig {
        applicationId = "cz.plain.odjezdytv"
        minSdk = 30 // WindowInsets.Type.ime()
        targetSdk = 34 // box běží na Androidu 14
        versionCode = (major * 10_000 + minor * 100 + patch) * 100 + revision
        versionName = if (revision == 0) osVersion else "$osVersion-$revision"
    }

    signingConfigs {
        // Klíč vydaných verzí (GitHub Secrets, záloha u autora). Bez něj se podepisuje ladicím klíčem;
        // takové APK vydanou aplikaci neaktualizuje.
        System.getenv("ODJEZDY_KEYSTORE")?.takeIf { it.isNotEmpty() }?.let { path ->
            create("vydani") {
                storeFile = file(path)
                storePassword = System.getenv("ODJEZDY_KEYSTORE_PASSWORD")
                keyAlias = "odjezdytv"
                keyPassword = System.getenv("ODJEZDY_KEYSTORE_PASSWORD")
            }
        }
    }

    buildTypes {
        release {
            optimization {
                enable = true
            }
            signingConfig = signingConfigs.findByName("vydani") ?: signingConfigs.getByName("debug")
        }
    }
    compileOptions {
        sourceCompatibility = JavaVersion.VERSION_11
        targetCompatibility = JavaVersion.VERSION_11
    }
}

// Bez závislostí: WebView spouští board.js z Odjezdy OS (assets/app, viz scripts/sync-odjezdy-os.ps1).
