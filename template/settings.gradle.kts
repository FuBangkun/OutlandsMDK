pluginManagement {
    repositories {
        maven {
            name = "OutlandsMdk"
            url = uri(rootDir.resolve("gradle/repo"))
        }
        gradlePluginPortal()
        mavenCentral()
    }
}

plugins {
    id("org.gradle.toolchains.foojay-resolver-convention") version "1.0.0"
}

rootProject.name = rootProject.projectDir.getName()
