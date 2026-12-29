import org.jetbrains.kotlin.gradle.dsl.JvmTarget

plugins {
    `java-test-fixtures`
    alias(libs.plugins.kotlin.jvm)
    alias(libs.plugins.kotlin.serialization)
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
    api(project(":core:adb"))
    api(project(":core:packages"))
    api(libs.serialization.json)
    api(libs.datetime)
    testFixturesApi(testFixtures(project(":core:adb")))
    testFixturesImplementation(libs.junit)
    testImplementation(libs.junit)
    testImplementation(libs.conscrypt.openjdk)
}

tasks.test {
    listOf("ADB_TEST_DEVICE", "TV_HELPER_APK", "HOME_PROBE_APK").forEach { name ->
        providers.environmentVariable(name).orNull?.let { environment(name, it) }
    }
}
