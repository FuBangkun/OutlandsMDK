plugins {
    `java-library`
    `maven-publish`
    alias(libs.plugins.spotless)
}

group = "com.fubangkun"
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
    publications {
        create<MavenPublication>("mavenJava") {
            artifactId = "outlands-sugar"
            from(components["java"])
        }
    }
    repositories {
        maven {
            name = "OutlandsMdk"
            // Publish outside build/mdk: see the same note in plugin/build.gradle.kts.
            url = rootProject.layout.buildDirectory.dir("repo").get().asFile.toURI()
        }
    }
}
