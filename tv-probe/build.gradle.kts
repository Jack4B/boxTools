plugins {
    alias(libs.plugins.android.application)
}

// Aplikacja tylko do testów na emulatorze TV: zapisuje do logu wpisany tekst i zdarzenia klawiszy, myszy i dotyku.
android {
    namespace = "com.example.probe"
    compileSdk {
        version = release(37) { minorApiLevel = 2 }
    }
    defaultConfig {
        minSdk = 26
        targetSdk = 31
        versionCode = 1
        versionName = "1"
    }
    buildTypes {
        // Osobna aplikacja, bo ekran główny zainstalowany na stałe zmieniałby działanie klawisza Home w innych testach.
        create("home") {
            initWith(getByName("debug"))
            applicationIdSuffix = ".home"
        }
    }
    compileOptions {
        sourceCompatibility = JavaVersion.VERSION_17
        targetCompatibility = JavaVersion.VERSION_17
    }
    lint { abortOnError = false }
}
