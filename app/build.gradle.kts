import com.android.build.api.variant.ApplicationAndroidComponentsExtension

plugins {
    alias(libs.plugins.android.application)
    alias(libs.plugins.kotlin.compose)
    alias(libs.plugins.kotlin.serialization)
    alias(libs.plugins.roborazzi)
}

val pilotVersion = providers.gradleProperty("pilot.version").get()

android {
    namespace = "io.github.jack4b.leelboxpilot"
    compileSdk {
        version = release(37) { minorApiLevel = 2 }
    }
    defaultConfig {
        applicationId = "io.github.jack4b.leelboxpilot"
        minSdk = 31
        targetSdk = 37
        versionCode = pilotVersion.substringBefore('-').split('.').fold(0) { code, part -> code * 100 + part.toInt() }
        versionName = pilotVersion
    }
    buildFeatures { buildConfig = true }
    androidResources {
        localeFilters += listOf("pl", "en")
        generateLocaleConfig = true
    }
    signingConfigs {
        // Klucz istnieje tylko w GitHub Secrets albo lokalnie u właściciela. Repozytorium go nie zna.
        val store = providers.environmentVariable("SIGNING_KEYSTORE").orNull
        if (store != null) create("release") {
            storeFile = file(store)
            storePassword = providers.environmentVariable("SIGNING_STORE_PASSWORD").get()
            keyAlias = providers.environmentVariable("SIGNING_KEY_ALIAS").get()
            keyPassword = providers.environmentVariable("SIGNING_KEY_PASSWORD").get()
        }
    }
    buildTypes {
        debug {
            applicationIdSuffix = ".debug"
            versionNameSuffix = "-debug"
        }
        release {
            isMinifyEnabled = true
            isShrinkResources = true
            proguardFiles(getDefaultProguardFile("proguard-android-optimize.txt"), "proguard-rules.pro")
            signingConfig = signingConfigs.findByName("release")
        }
    }
    compileOptions {
        sourceCompatibility = JavaVersion.VERSION_17
        targetCompatibility = JavaVersion.VERSION_17
    }
    lint {
        warningsAsErrors = true
        abortOnError = true
        // Wersje bibliotek aktualizujemy świadomie, a nie przez czerwony build.
        disable += setOf("GradleDependency", "NewerVersionAvailable", "AndroidGradlePluginVersion")
    }
    testOptions {
        unitTests.isIncludeAndroidResources = true
        unitTests.all { it.maxHeapSize = "2g" }
    }
    packaging {
        resources.excludes += setOf("/META-INF/{AL2.0,LGPL2.1}", "/META-INF/versions/9/OSGI-INF/**", "DebugProbesKt.bin")
    }
}

/** Dokłada pomocnika TV do zasobów aplikacji. */
abstract class BundleHelper : DefaultTask() {
    @get:InputFile
    @get:PathSensitive(PathSensitivity.NONE)
    abstract val helper: RegularFileProperty

    @get:OutputDirectory
    abstract val output: DirectoryProperty

    @TaskAction
    fun copy() {
        val target = output.get().asFile.apply { deleteRecursively(); mkdirs() }
        helper.get().asFile.copyTo(target.resolve("tv-helper.apk"))
    }
}

val bundleHelper = tasks.register<BundleHelper>("bundleHelper") {
    dependsOn(":tv-helper:assembleRelease")
    helper = rootProject.layout.projectDirectory.file("tv-helper/build/outputs/apk/release/tv-helper-release-unsigned.apk")
}

extensions.configure<ApplicationAndroidComponentsExtension> {
    onVariants { it.sources.assets?.addGeneratedSourceDirectory(bundleHelper, BundleHelper::output) }
}

dependencies {
    implementation(project(":core:data"))
    implementation(project(":core:designsystem"))
    implementation(libs.activity.compose)
    implementation(libs.core.ktx)
    implementation(libs.compose.adaptive)
    implementation(libs.compose.adaptive.suite)
    implementation(libs.lifecycle.runtime.compose)
    implementation(libs.lifecycle.viewmodel.compose)
    implementation(libs.lifecycle.viewmodel.navigation3)
    implementation(libs.navigation3.runtime)
    implementation(libs.navigation3.ui)
    implementation(libs.datastore)
    implementation(libs.serialization.json)
    implementation(libs.glance.appwidget)
    implementation(libs.glance.material3)
    debugImplementation(libs.compose.test.manifest)
    testImplementation(platform(libs.compose.bom))
    testImplementation(libs.junit)
    testImplementation(libs.robolectric)
    testImplementation(libs.compose.test.junit4)
    testImplementation(libs.roborazzi)
    testImplementation(libs.roborazzi.compose)
    testImplementation(libs.coroutines.test)
    testImplementation(libs.turbine)
    testImplementation(libs.mockk)
    testImplementation(testFixtures(project(":core:adb")))
}
