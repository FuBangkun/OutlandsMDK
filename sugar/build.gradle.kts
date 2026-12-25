plugins {
    `java-library`
    `maven-publish`
    alias(libs.plugins.spotless)
    alias(libs.plugins.vanniktech.publish)
}

group = "io.github.fubangkun"
version = rootProject.version

base {
    archivesName.set("outlands-sugar")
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

tasks.jar {
    manifest {
        attributes(
            "Implementation-Title" to "Outlands Sugar",
            "Implementation-Version" to project.version.toString(),
        )
    }
}

publishing {
    repositories {
        maven {
            name = "OutlandsMdk"
            // Publish outside build/mdk: see the same note in plugin/build.gradle.kts.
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
    coordinates("io.github.fubangkun", "outlands-sugar", version.toString())
    pom {
        name.set("Outlands Sugar")
        description.set("Compile-time annotations and annotation processors for Outlands mods.")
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
