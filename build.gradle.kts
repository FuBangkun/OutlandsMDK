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
    description = "Publishes the plugin, plugin marker and sugar jar into the template's local Maven repository."
    dependsOn("cleanMdk", ":plugin:publish", ":sugar:publish")
}

tasks.register<Copy>("prepareMdk") {
    group = "outlands"
    description = "Copies the template project into the packaging directory."
    dependsOn("publishMdkPlugins")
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
    // Copy the locally published plugin/marker/sugar into the template's embedded repository.
    from(repoDir) {
        into("gradle/repo")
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

tasks.register("patchMdk") {
    group = "outlands"
    description = "Pins the packaged template to this kit's plugin and loader versions."
    dependsOn("prepareMdk")
    notCompatibleWithConfigurationCache("Reads and rewrites the packaged template files.")
    val pluginVersion = providers.gradleProperty("outlands_mdk_version").getOrElse("0.1.0")
    val outlandsVersion = providers.gradleProperty("outlands_version").getOrElse("0.14.1")
    doLast {
        // The template carries {{ ... }} placeholders, same as java-templates. Replace them
        // literally and verify they are gone — checking that the target value merely appears
        // would pass even when the replacement never ran (the template's old value looked real).
        val buildFile = mdkDir.get().file("build.gradle.kts").asFile
        val buildText = buildFile.readText().replace("{{ plugin_version }}", pluginVersion)
        buildFile.writeText(buildText)

        val propertiesFile = mdkDir.get().file("gradle.properties").asFile
        val propertiesText = propertiesFile.readText().replace("{{ outlands_version }}", outlandsVersion)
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

        // The published artifacts must sit inside the embedded repository; a missing one would
        // otherwise only surface later as a cryptic plugin-resolution failure in verifyMdk.
        val repo = mdkDir.get().dir("gradle/repo").asFile
        val markerDir = repo.resolve("com/fubangkun/outlandsgradle/com.fubangkun.outlandsgradle.gradle.plugin/$pluginVersion")
        val sugarDir = repo.resolve("com/fubangkun/outlands-sugar/$pluginVersion")
        for (dir in listOf(markerDir, sugarDir)) {
            val hasPom = dir.isDirectory && dir.listFiles { f -> f.name.endsWith(".pom") }?.isNotEmpty() == true
            if (!hasPom) {
                throw GradleException("patchMdk: no published POM for version $pluginVersion in ${dir.path}")
            }
        }
    }
}

tasks.register<Zip>("packageMdk") {
    group = "outlands"
    description = "Builds the distributable Outlands MDK zip."
    dependsOn("patchMdk")
    archiveBaseName.set("OutlandsMDK")
    archiveVersion.set(provider { project.version.toString() })
    from(mdkDir)
    filesMatching("gradlew") {
        // The Zip task drops the executable bit; restore it so Linux/macOS users can run it.
        permissions { unix("0755") }
    }
}

// Publishing tasks may run in parallel with cleanMdk; force the clean to happen first so the repo
// never contains artifacts from a previous version.
for (name in listOf("plugin", "sugar")) {
    project(":$name").tasks.matching { it.name.startsWith("publish") }.configureEach {
        dependsOn(rootProject.tasks.named("cleanMdk"))
    }
}

tasks.register<Exec>("verifyMdk") {
    group = "outlands"
    description = "Builds the packaged template to prove the zip is usable."
    dependsOn("packageMdk")
    workingDir(mdkDir)
    val isWindows = System.getProperty("os.name").lowercase().contains("windows")
    commandLine(if (isWindows) "gradlew.bat" else "./gradlew", "build")
}
