pluginManagement {
    repositories {
        google()
        mavenCentral()
        gradlePluginPortal()
    }
}
dependencyResolutionManagement {
    repositoriesMode = RepositoriesMode.FAIL_ON_PROJECT_REPOS
    repositories {
        google()
        mavenCentral()
    }
}

rootProject.name = "leelbox-pilot"
include(":core:adb", ":core:packages", ":core:tools", ":core:remote", ":core:data", ":core:designsystem", ":app", ":tv-helper", ":tv-probe")
