import org.jetbrains.kotlin.gradle.dsl.JvmTarget

plugins {
    alias(libs.plugins.kotlin.jvm)
    `java-test-fixtures`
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
    api(libs.coroutines.core)
    testFixturesApi(libs.conscrypt.openjdk)
    testImplementation(libs.junit)
}

tasks.test {
    // Testy z prawdziwym adb i emulatorem włączają się, gdy podano te zmienne.
    listOf("ADB_BINARY", "ADB_TEST_DEVICE").forEach { name ->
        providers.environmentVariable(name).orNull?.let { environment(name, it) }
    }
}
