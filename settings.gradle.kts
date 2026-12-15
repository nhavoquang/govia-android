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
        // Huawei Wear Engine SDK (flavor huawei only): other groups never query this repo.
        maven("https://developer.huawei.com/repo/") { content { includeGroupByRegex("com\\.huawei(\\..*)?") } }
    }
}
rootProject.name = "govia-android"
include(":app", ":core:model", ":core:nav", ":core:routing", ":core:search", ":core:watchproto", ":watch:api", ":watch:fake", ":watch:wear")
