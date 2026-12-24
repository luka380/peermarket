pluginManagement {
    repositories {
        gradlePluginPortal()
        mavenCentral()
        google()
    }
}

plugins {
    // Downloads a JDK 21 when none is installed.
    id("org.gradle.toolchains.foojay-resolver-convention") version "1.0.0"
}

dependencyResolutionManagement {
    repositories {
        mavenCentral()
        google()
    }
}

rootProject.name = "peermarket"
enableFeaturePreview("TYPESAFE_PROJECT_ACCESSORS")

include("shared", "server", "harness", "desktopApp")
