import com.android.build.api.artifact.SingleArtifact
import com.android.build.api.variant.ApplicationAndroidComponentsExtension
import org.w3c.dom.Element
import javax.xml.parsers.DocumentBuilderFactory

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
        // Test na emulatorze podstawia własny serwer: -Ppilot.updates=http://adres
        val updates = providers.gradleProperty("pilot.updates").orNull
        buildConfigField("String", "UPDATE_FEED", "\"${updates?.plus("/latest.json") ?: "https://api.github.com/repos/Jack4B/boxTools/releases/latest"}\"")
        buildConfigField("String", "UPDATE_DOWNLOADS", "\"${updates ?: "https://github.com/Jack4B/boxTools/releases/download"}/\"")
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
        lintConfig = file("lint.xml")
        abortOnError = true
        // Wersje bibliotek aktualizujemy świadomie, a nie przez czerwony build.
        disable += setOf("GradleDependency", "NewerVersionAvailable", "AndroidGradlePluginVersion")
    }
    testOptions {
        unitTests.isIncludeAndroidResources = true
        unitTests.all {
            it.maxHeapSize = "2g"
            it.maxParallelForks = 2
        }
    }
    packaging {
        resources.excludes += setOf("/META-INF/{AL2.0,LGPL2.1}", "/META-INF/versions/9/OSGI-INF/**", "DebugProbesKt.bin")
    }
}

/** Dokłada do zasobów aplikacji programy na TV: pomocnika i strażnika. */
abstract class BundleTvApps : DefaultTask() {
    @get:InputFile
    @get:PathSensitive(PathSensitivity.NONE)
    abstract val helper: RegularFileProperty

    @get:InputFile
    @get:PathSensitive(PathSensitivity.NONE)
    abstract val guard: RegularFileProperty

    @get:OutputDirectory
    abstract val output: DirectoryProperty

    @TaskAction
    fun copy() {
        val target = output.get().asFile.apply { deleteRecursively(); mkdirs() }
        helper.get().asFile.copyTo(target.resolve("tv-helper.apk"))
        guard.get().asFile.copyTo(target.resolve("tv-guard.apk"))
    }
}

val bundleTvApps = tasks.register<BundleTvApps>("bundleTvApps") {
    dependsOn(":tv-helper:assembleRelease", ":tv-guard:assembleRelease")
    helper = rootProject.layout.projectDirectory.file("tv-helper/build/outputs/apk/release/tv-helper-release-unsigned.apk")
    guard = rootProject.layout.projectDirectory.file("tv-guard/build/outputs/apk/release/tv-guard-release.apk")
}

/**
 * Obietnica prywatności sprawdzana na gotowym wydaniu: scalony manifest i wszystkie biblioteki.
 * Listy są dozwolone, nie zakazane, więc każda nowa zgoda albo biblioteka wymaga świadomej zmiany tutaj.
 */
abstract class CheckPrivacy : DefaultTask() {
    @get:InputFile
    @get:PathSensitive(PathSensitivity.NONE)
    abstract val manifest: RegularFileProperty

    @get:Input
    abstract val libraries: SetProperty<String>

    @get:OutputFile
    abstract val report: RegularFileProperty

    @TaskAction
    fun check() {
        val android = "http://schemas.android.com/apk/res/android"
        val root = DocumentBuilderFactory.newInstance().apply { isNamespaceAware = true }.newDocumentBuilder().parse(manifest.get().asFile).documentElement
        fun elements(vararg tags: String) = tags.flatMap { tag -> root.getElementsByTagName(tag).let { list -> (0 until list.length).map { list.item(it) as Element } } }
        fun Element.name() = getAttributeNS(android, "name")
        val problems = buildList {
            elements("uses-permission", "uses-permission-sdk-23").map { it.name() }
                .filterNot { it in PERMISSIONS || it.endsWith(".DYNAMIC_RECEIVER_NOT_EXPORTED_PERMISSION") }.forEach { add("Uprawnienie: $it") }
            elements("activity", "activity-alias", "service", "receiver", "provider")
                .filter { it.getAttributeNS(android, "exported") == "true" && it.name() !in EXPORTED && it.getAttributeNS(android, "permission") !in SYSTEM_ONLY }
                .forEach { add("Dostępny z zewnątrz: ${it.name()}") }
            val application = elements("application").single()
            if (application.getAttributeNS(android, "allowBackup") != "false") add("allowBackup musi być wyłączone")
            if (application.getAttributeNS(android, "debuggable") == "true") add("Wydanie nie może być debugowalne")
            libraries.get().filterNot { id -> GROUPS.any { id.startsWith("$it:") || id.startsWith("$it.") } }.forEach { add("Biblioteka: $it") }
        }
        report.get().asFile.writeText((libraries.get().sorted() + problems).joinToString("\n"))
        if (problems.isNotEmpty()) throw GradleException("Naruszenie zasad prywatności:\n" + problems.joinToString("\n") { "- $it" })
    }

    private companion object {
        val PERMISSIONS = listOf(
            "INTERNET", "ACCESS_LOCAL_NETWORK", "ACCESS_NETWORK_STATE", "CHANGE_WIFI_MULTICAST_STATE", "POST_NOTIFICATIONS",
            "FOREGROUND_SERVICE", "FOREGROUND_SERVICE_CONNECTED_DEVICE", "VIBRATE", "WAKE_LOCK",
            // Pilot Bluetooth. Bez zgody na wyszukiwanie urządzeń.
            "BLUETOOTH_CONNECT",
            // Sterowanie głosowe przez Wi-Fi: dźwięk trafia wyłącznie do sparowanego TV po TLS (port 6466).
            "RECORD_AUDIO",
            // Aktualizacje z GitHuba i Shizuku. Obie funkcje są domyślnie wyłączone.
            "REQUEST_INSTALL_PACKAGES", "UPDATE_PACKAGES_WITHOUT_USER_ACTION", "RECEIVE_BOOT_COMPLETED",
        ).map { "android.permission.$it" }.toSet() + "moe.shizuku.manager.permission.API_V23"
        val EXPORTED = setOf("io.github.jack4b.leelboxpilot.MainActivity", "io.github.jack4b.leelboxpilot.system.ShareActivity")
        /** Te zgody ma tylko system, więc żadna aplikacja nie otworzy takiego komponentu. */
        val SYSTEM_ONLY = setOf("BIND_QUICK_SETTINGS_TILE", "BIND_JOB_SERVICE", "BIND_REMOTEVIEWS", "DUMP", "INTERACT_ACROSS_USERS_FULL").map { "android.permission.$it" }.toSet()
        val GROUPS = listOf("androidx", "org.jetbrains", "org.jetbrains.kotlin", "org.jetbrains.kotlinx", "com.google.guava", "org.jspecify", "com.google.errorprone", "com.squareup.okio", "dev.rikka")
    }
}

extensions.configure<ApplicationAndroidComponentsExtension> {
    onVariants { variant ->
        variant.sources.assets?.addGeneratedSourceDirectory(bundleTvApps, BundleTvApps::output)
        if (variant.buildType == "release") tasks.register<CheckPrivacy>("checkPrivacy") {
            group = "verification"
            description = "Sprawdza uprawnienia, komponenty i biblioteki wydania."
            manifest = variant.artifacts.get(SingleArtifact.MERGED_MANIFEST)
            libraries = variant.runtimeConfiguration.incoming.resolutionResult.rootComponent.map { root ->
                val seen = LinkedHashSet<ResolvedComponentResult>()
                val queue = ArrayDeque(listOf(root))
                while (queue.isNotEmpty()) {
                    val next = queue.removeFirst()
                    if (seen.add(next)) next.dependencies.filterIsInstance<ResolvedDependencyResult>().forEach { queue += it.selected }
                }
                seen.map { it.id }.filterIsInstance<ModuleComponentIdentifier>().map { it.displayName }.toSet()
            }
            report = layout.buildDirectory.file("reports/privacy.txt")
        }
    }
}

tasks.named("check") { dependsOn("checkPrivacy") }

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
    implementation(libs.work.runtime)
    implementation(libs.shizuku.api)
    implementation(libs.shizuku.provider)
    debugImplementation(libs.compose.test.manifest)
    testImplementation(platform(libs.compose.bom))
    testImplementation(libs.junit)
    testImplementation(libs.robolectric)
    testImplementation(libs.compose.test.junit4)
    testImplementation(libs.roborazzi)
    testImplementation(libs.roborazzi.compose)
    testImplementation(libs.coroutines.test)
    testImplementation(libs.turbine)
    testImplementation(testFixtures(project(":core:tools")))
    testImplementation(testFixtures(project(":core:remote")))
    testImplementation(testFixtures(project(":core:packages")))
}
