plugins {
    `java-gradle-plugin`
    `maven-publish`
    alias(libs.plugins.spotless)
    alias(libs.plugins.vanniktech.publish)
}

group = "io.github.fubangkun"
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
            id = "io.github.fubangkun.outlandsgradle"
            implementationClass = "io.github.fubangkun.outlandsgradle.OutlandsGradlePlugin"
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

mavenPublishing {
    publishToMavenCentral(automaticRelease = false)
    if (providers.gradleProperty("signingInMemoryKey").isPresent
        || providers.gradleProperty("signing.keyId").isPresent
    ) {
        signAllPublications()
    }
    coordinates("io.github.fubangkun", "outlands-gradle-plugin", version.toString())
    pom {
        name.set("Outlands Gradle Plugin")
        description.set("Standalone Gradle plugin for developing Minecraft 1.12.2 Outlands mods.")
        url.set("https://github.com/FuBangkun/OutlandsMDK")
        licenses {
            license {
                name.set("MIT License")
                url.set("https://opensource.org/license/mit")
            }
        }
        developers {
            developer {
                id.set("fubangkun")
                name.set("FuBangkun")
                url.set("https://github.com/FuBangkun")
            }
        }
        scm {
            url.set("https://github.com/FuBangkun/OutlandsMDK")
            connection.set("scm:git:git://github.com/FuBangkun/OutlandsMDK.git")
            developerConnection.set("scm:git:ssh://git@github.com/FuBangkun/OutlandsMDK.git")
        }
    }
}
