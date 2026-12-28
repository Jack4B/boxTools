plugins {
    alias(libs.plugins.android.application)
}

// Nie jest to aplikacja dla użytkownika. APK służy tylko jako opakowanie na classes.dex,
// które app_process potrafi uruchomić bez instalowania.
android {
    namespace = "io.github.jack4b.leelboxpilot.helper"
    compileSdk {
        version = release(37) { minorApiLevel = 2 }
    }
    defaultConfig {
        minSdk = 26
        targetSdk = 37
        versionCode = 1
        versionName = "1"
    }
    buildTypes {
        release {
            isMinifyEnabled = true
            proguardFiles(getDefaultProguardFile("proguard-android-optimize.txt"), "proguard-rules.pro")
        }
    }
    compileOptions {
        sourceCompatibility = JavaVersion.VERSION_17
        targetCompatibility = JavaVersion.VERSION_17
    }
    lint {
        // Kod działa jako użytkownik „shell” i świadomie sięga do ukrytych usług systemu.
        disable += setOf("PrivateApi", "DiscouragedPrivateApi", "SoonBlockedPrivateApi", "MissingApplicationIcon", "BlockedPrivateApi")
    }
}
