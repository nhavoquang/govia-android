pluginManagement {
    repositories {
        google()
        mavenCentral()
        gradlePluginPortal()
    }
}
dependencyResolutionManagement {
    repositoriesMode.set(RepositoriesMode.FAIL_ON_PROJECT_REPOS)
    repositories {
        google()
        mavenCentral()
        // Huawei repo is added in M5 (watch:huawei) only.
    }
}
rootProject.name = "govia-android"
include(":app", ":core:model", ":core:search", ":watch:api", ":watch:fake")
