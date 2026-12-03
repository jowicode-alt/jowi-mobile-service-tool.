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
        // Kadb 2.1.5 pulls spake2-java from JitPack.
        maven { url = uri("https://jitpack.io") }
    }
}
rootProject.name = "JowiMobileServiceTool"
include(":app")
