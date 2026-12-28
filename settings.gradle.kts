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
        // libxposed API / service artifacts
        maven("https://api.xposed.info/")
    }
}

rootProject.name = "FlymeEars"
include(":app")
include(":core")
include(":protocol-oppo")
include(":runtime")
include(":ipc")
include(":host-meizu")
