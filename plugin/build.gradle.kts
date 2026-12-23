plugins {
    `java-gradle-plugin`
    `maven-publish`
    alias(libs.plugins.spotless)
}

group = "com.fubangkun"
version = rootProject.version

base {
    archivesName.set("outlands-gradle-plugin")
}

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

// The plugin adds these dependencies to mod projects at runtime, where the root version catalog
// is not visible. Bake the coordinates from the catalog into the jar so the catalog stays the
// single source of truth; the plugin reads them from outlands-mod-catalog.properties.
val generateModCatalog = tasks.register<WriteProperties>("generateModCatalog") {
    group = "outlands"
    description = "Bakes the mod-project dependency coordinates from the version catalog into the plugin jar."
    destinationFile.set(layout.buildDirectory.file("generated/catalog/outlands-mod-catalog.properties"))
    property("lwjglx", libs.lwjglx.map { "${it.module.group}:${it.module.name}:${it.versionConstraint.requiredVersion}" })
    property("junit-jupiter", libs.junit.jupiter.map { "${it.module.group}:${it.module.name}:${it.versionConstraint.requiredVersion}" })
    property("junit-launcher", libs.junit.launcher.map { "${it.module.group}:${it.module.name}:${it.versionConstraint.requiredVersion}" })
    property("jetbrains-annotations", libs.jetbrains.annotations.map { "${it.module.group}:${it.module.name}:${it.versionConstraint.requiredVersion}" })
}
tasks.processResources {
    from(generateModCatalog)
}

tasks.jar {
    manifest {
        attributes(
            "Implementation-Title" to "Outlands Gradle Plugin",
            "Implementation-Version" to project.version.toString(),
        )
    }
}

dependencies {
    implementation(libs.idea.ext)
    implementation(libs.shadow.plugin)
    implementation(libs.spotless.plugin)
    implementation(libs.vineflower)
    implementation(libs.asm)
    implementation(libs.asm.commons)
    implementation(libs.asm.tree)
    testImplementation(libs.junit.jupiter)
    testRuntimeOnly(libs.junit.launcher)
}

tasks.test {
    useJUnitPlatform()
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

publishing {
    repositories {
        maven {
            name = "OutlandsMdk"
            // Publish outside build/mdk: Gradle deletes "stale output files" from prepareMdk's
            // target directory before running it, which would wipe artifacts published there.
            url = rootProject.layout.buildDirectory.dir("repo").get().asFile.toURI()
        }
    }
}
