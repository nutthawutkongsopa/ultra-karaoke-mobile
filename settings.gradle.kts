pluginManagement { repositories { google(); mavenCentral(); gradlePluginPortal() } }
dependencyResolutionManagement {
    repositories {
        google()
        mavenCentral()
        maven("https://jitpack.io") { content { includeGroupByRegex("com\\.github\\..*") } } // NewPipe Extractor
    }
}
rootProject.name = "ultra-karaoke-mobile"
include(":app")
