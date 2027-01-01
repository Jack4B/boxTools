import org.jetbrains.kotlin.gradle.dsl.JvmTarget

plugins {
    `java-test-fixtures`
    alias(libs.plugins.kotlin.jvm)
}

kotlin {
    compilerOptions {
        jvmTarget = JvmTarget.JVM_17
        // Ukrywa API nowsze niż JDK 17, którego nie ma na telefonie.
        freeCompilerArgs.add("-Xjdk-release=17")
    }
}
java {
    sourceCompatibility = JavaVersion.VERSION_17
    targetCompatibility = JavaVersion.VERSION_17
}

dependencies {
    api(project(":core:tools"))
    implementation(libs.serialization.json)
    testFixturesApi(testFixtures(project(":core:tools")))
    testImplementation(libs.junit)
}

tasks.test {
    // Adresy pilota Wi-Fi na emulatorze: porty parowania i sterowania przekierowane przez adb forward.
    listOf("ADB_TEST_DEVICE", "WIFI_REMOTE_PORT", "WIFI_PAIRING_PORT").forEach { name ->
        providers.environmentVariable(name).orNull?.let { environment(name, it) }
    }
}
