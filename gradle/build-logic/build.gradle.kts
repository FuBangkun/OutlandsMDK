plugins {
    `java-gradle-plugin`
}

group = "com.fubangkun"
version = "0.1.0"

repositories {
    mavenCentral()
    gradlePluginPortal()
}

java {
    toolchain {
        languageVersion.set(JavaLanguageVersion.of(25))
    }
    sourceCompatibility = JavaVersion.VERSION_25
    targetCompatibility = JavaVersion.VERSION_25
}

tasks.withType<JavaCompile>().configureEach {
    options.encoding = "UTF-8"
    options.release.set(25)
}

dependencies {
    implementation(project(":sugar"))
    implementation("gradle.plugin.org.jetbrains.gradle.plugin.idea-ext:gradle-idea-ext:1.4.1")
    implementation("com.gradleup.shadow:shadow-gradle-plugin:9.6.1")
    implementation("com.diffplug.spotless:spotless-plugin-gradle:8.12.0")
    implementation("org.vineflower:vineflower:1.11.1")
    implementation("org.ow2.asm:asm:9.11.1")
    implementation("org.ow2.asm:asm-commons:9.11.1")
    implementation("org.ow2.asm:asm-tree:9.11.1")
}

gradlePlugin {
    plugins {
        create("outlands") {
            id = "com.fubangkun.outlandsgradle"
            implementationClass = "com.fubangkun.outlandsgradle.OutlandsGradlePlugin"
            displayName = "Outlands Gradle Plugin"
            description = "Standalone Gradle plugin for developing Outlands mods."
        }
    }
}
