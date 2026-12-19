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

println(
    "DIAG sugar publish repo = " + rootProject.layout.buildDirectory.dir("mdk/gradle/repo").get().asFile
        + " rootDir=" + rootProject.projectDir
)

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
            url = rootProject.layout.buildDirectory.dir("mdk/gradle/repo").get().asFile.toURI()
        }
    }
}
