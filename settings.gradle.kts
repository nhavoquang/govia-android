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
include(":app", ":core:model", ":core:nav", ":core:routing", ":core:search", ":core:watchproto", ":watch:api", ":watch:fake", ":watch:wear")
