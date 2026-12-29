plugins {
    alias(libs.plugins.android.application)
}

// Strażnik instalowany na TV. Telefon ma go w zasobach i wgrywa przez ADB.
android {
    namespace = "io.github.jack4b.leelboxpilot.guard"
    compileSdk {
        version = release(37) { minorApiLevel = 2 }
    }
    defaultConfig {
        minSdk = 28
        targetSdk = 37
        versionCode = 1
        versionName = "1"
    }
    signingConfigs {
        val store = providers.environmentVariable("SIGNING_KEYSTORE").orNull
        if (store != null) create("release") {
            storeFile = file(store)
            storePassword = providers.environmentVariable("SIGNING_STORE_PASSWORD").get()
            keyAlias = providers.environmentVariable("SIGNING_KEY_ALIAS").get()
            keyPassword = providers.environmentVariable("SIGNING_KEY_PASSWORD").get()
        }
    }
    buildTypes {
        release {
            isMinifyEnabled = true
            isShrinkResources = true
            proguardFiles(getDefaultProguardFile("proguard-android-optimize.txt"))
            // Bez klucza wydania zostaje klucz testowy, bo Android nie instaluje niepodpisanych aplikacji.
            signingConfig = signingConfigs.findByName("release") ?: signingConfigs.getByName("debug")
        }
    }
    compileOptions {
        sourceCompatibility = JavaVersion.VERSION_17
        targetCompatibility = JavaVersion.VERSION_17
    }
    testOptions { unitTests.isIncludeAndroidResources = true }
    packaging {
        resources.excludes += setOf("/META-INF/{AL2.0,LGPL2.1}", "/META-INF/versions/9/OSGI-INF/**", "DebugProbesKt.bin")
    }
    lint {
        warningsAsErrors = true
        lintConfig = file("lint.xml")
        disable += setOf(
            "GradleDependency", "NewerVersionAvailable", "AndroidGradlePluginVersion",
            // Strażnik nie trafia do sklepu i musi widzieć pakiety, których pilnuje.
            "QueryAllPackagesPermission",
        )
    }
}

dependencies {
    implementation(project(":core:adb"))
    testImplementation(libs.junit)
    testImplementation(libs.robolectric)
    testImplementation(testFixtures(project(":core:tools")))
}
