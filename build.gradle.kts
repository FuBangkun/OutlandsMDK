import com.diffplug.gradle.spotless.SpotlessExtension

plugins {
    base
    alias(libs.plugins.spotless)
}

spotless {
    format("misc") {
        target("*.gradle.kts", ".gitignore", ".github/**/*.yml")
        trimTrailingWhitespace()
        leadingTabsToSpaces(4)
        endWithNewline()
    }
}

// Same conventions the plugin configures for generated mod projects, applied to this repo's own
// code so the toolchain stays as tidy as the templates it ships. Subprojects declare the plugin
// in their own `plugins` block; this only reacts to it being present.
subprojects {
    plugins.withId("com.diffplug.spotless") {
        extensions.configure<SpotlessExtension> {
            format("misc") {
                target("*.gradle.kts", ".gitignore")
                trimTrailingWhitespace()
                leadingTabsToSpaces(4)
                endWithNewline()
            }
            java {
                target("src/main/java/**/*.java", "src/test/java/**/*.java")
                googleJavaFormat("2.0.0").aosp()
                removeUnusedImports()
                trimTrailingWhitespace()
                endWithNewline()
            }
        }
    }
}

allprojects {
    version = providers.gradleProperty("outlands_mdk_version").getOrElse("0.1.0")
}

val mdkDir = layout.buildDirectory.dir("mdk")
// Publishing must not write into mdkDir: Gradle deletes untracked files from a Copy task's
// destination before running it, which would wipe the freshly published artifacts on CI.
val repoDir = layout.buildDirectory.dir("repo")

tasks.register<Delete>("cleanMdk") {
    group = "outlands"
    description = "Removes the previous packaging and publishing directories."
    delete(mdkDir, repoDir)
}

tasks.register("publishMdkPlugins") {
    group = "outlands"
    description = "Publishes the plugin, plugin marker and sugar jar into build/repo for verifyMdk."
    dependsOn(
        "cleanMdk",
        ":plugin:publishAllPublicationsToOutlandsMdkRepository",
        ":sugar:publishAllPublicationsToOutlandsMdkRepository",
    )
}

tasks.register<Copy>("prepareMdk") {
    group = "outlands"
    description = "Copies the template project into the packaging directory."
    dependsOn("cleanMdk")
    from("template") {
        // The wrapper comes from this repo instead, so there is only one version to maintain.
        exclude("gradlew", "gradlew.bat", "gradle/wrapper/**")
    }
    // The root repo is the single source of truth for the Gradle wrapper: the packaged template
    // always ships the same Gradle version as this repo, with no manual syncing.
    from("gradlew", "gradlew.bat")
    from("gradle/wrapper") {
        into("gradle/wrapper")
    }
    into(mdkDir)
}

tasks.register<Copy>("syncTemplateWrapper") {
    group = "outlands"
    description = "Copies this repo's Gradle wrapper into template/ so the source template matches."
    from("gradlew", "gradlew.bat")
    from("gradle/wrapper") {
        into("gradle/wrapper")
    }
    into("template")
}

abstract class PatchMdkTask : DefaultTask() {
    @get:Internal
    abstract val mdkDirectory: DirectoryProperty

    @get:Input
    abstract val pluginVersion: Property<String>

    @get:Input
    abstract val outlandsVersion: Property<String>

    @TaskAction
    fun patch() {
        val root = mdkDirectory.get().asFile
        val pluginVer = pluginVersion.get()
        val outlandsVer = outlandsVersion.get()

        // The template carries {{ ... }} placeholders, same as java-templates. Replace them
        // literally and verify they are gone — checking that the target value merely appears
        // would pass even when the replacement never ran (the template's old value looked real).
        val buildFile = root.resolve("build.gradle.kts")
        val buildText = buildFile.readText().replace("{{ plugin_version }}", pluginVer)
        buildFile.writeText(buildText)

        val propertiesFile = root.resolve("gradle.properties")
        val propertiesText = propertiesFile.readText().replace("{{ outlands_version }}", outlandsVer)
        propertiesFile.writeText(propertiesText)

        // Fail loudly if ANY {{ ... }} survived — a typo in the placeholder name would otherwise
        // leave an unresolved token in the zip and break the plugin version resolution.
        val placeholder = Regex("""\{\{\s*[a-zA-Z0-9_]+\s*}}""")
        if (placeholder.containsMatchIn(buildText)) {
            throw GradleException("patchMdk: an unresolved {{ ... }} placeholder remains in build.gradle.kts")
        }
        if (placeholder.containsMatchIn(propertiesText)) {
            throw GradleException("patchMdk: an unresolved {{ ... }} placeholder remains in gradle.properties")
        }
    }
}

tasks.register<PatchMdkTask>("patchMdk") {
    group = "outlands"
    description = "Pins the packaged template to this kit's plugin and loader versions."
    dependsOn("prepareMdk")
    mdkDirectory.set(mdkDir)
    pluginVersion.set(providers.gradleProperty("outlands_mdk_version").orElse("0.1.0"))
    outlandsVersion.set(providers.gradleProperty("outlands_version").orElse("0.14.1"))
}

tasks.register<Zip>("packageMdk") {
    group = "outlands"
    description = "Builds the distributable Outlands MDK zip."
    dependsOn("patchMdk")
    archiveBaseName.set("OutlandsMDK")
    archiveVersion.set(providers.gradleProperty("outlands_mdk_version").orElse("0.1.0"))
    from(mdkDir)
    filesMatching("gradlew") {
        // The Zip task drops the executable bit; restore it so Linux/macOS users can run it.
        permissions { unix("0755") }
    }
}

// Publishing tasks may run in parallel with cleanMdk; force the clean to happen first so the repo
// never contains artifacts from a previous version.
for (name in listOf("plugin", "sugar")) {
    project(":$name").tasks.matching {
        it.name.endsWith("ToOutlandsMdkRepository")
    }.configureEach {
        dependsOn(rootProject.tasks.named("cleanMdk"))
    }
}

val verifyInitScript = layout.buildDirectory.file("verify-mdk.init.gradle.kts")

abstract class WriteVerifyInitScriptTask : DefaultTask() {
    @get:Internal
    abstract val repoDirectory: DirectoryProperty

    @get:OutputFile
    abstract val initScript: RegularFileProperty

    @TaskAction
    fun write() {
        val repoUri = repoDirectory.get().asFile.toURI().toString()
        val script = initScript.get().asFile
        script.parentFile.mkdirs()
        script.writeText(
            """
            beforeSettings {
                pluginManagement {
                    repositories {
                        maven {
                            name = "OutlandsMdkLocal"
                            url = uri("$repoUri")
                        }
                    }
                }
            }
            allprojects {
                repositories {
                    maven {
                        name = "OutlandsMdkLocal"
                        url = uri("$repoUri")
                    }
                }
            }
            """.trimIndent() + "\n"
        )
    }
}

val writeVerifyInitScript = tasks.register<WriteVerifyInitScriptTask>("writeVerifyInitScript") {
    group = "outlands"
    description = "Generates a temporary Gradle init script pointing verifyMdk at build/repo."
    dependsOn("publishMdkPlugins")
    repoDirectory.set(repoDir)
    initScript.set(verifyInitScript)
}

tasks.register<Exec>("verifyMdk") {
    group = "outlands"
    description = "Builds the packaged template against build/repo to prove the zip is usable."
    dependsOn("packageMdk", writeVerifyInitScript)
    workingDir(mdkDir)
    val isWindows = System.getProperty("os.name").lowercase().contains("windows")
    commandLine(
        if (isWindows) "gradlew.bat" else "./gradlew",
        "build",
        "-I",
        verifyInitScript.get().asFile.absolutePath,
    )
}
