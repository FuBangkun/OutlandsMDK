# Outlands MDK

Source repository for the Outlands 1.12.2 mod development kit. It contains the standalone Gradle
plugin, the compile-time `sugar` annotation processors, and the clean mod template that is shipped
to mod authors.

## Layout

```text
plugin/    Standalone Gradle plugin (`io.github.fubangkun.outlandsgradle`)
sugar/     Annotation processors and annotations used by mod sources
template/  Clean mod project published to mod authors
```

`template/` is a real Gradle project. It resolves `io.github.fubangkun.outlandsgradle` and
`io.github.fubangkun:outlands-sugar` directly from Maven Central, so a new mod project does not
carry plugin sources, does not need `includeBuild`, and has no embedded JARs.

## Packaging

```bash
./gradlew packageMdk
```

This copies `template/` into `build/mdk/`, pins the template's plugin version and
`outlands_version` to the values in the root `gradle.properties` (`outlands_mdk_version` and
`outlands_version`), and builds `OutlandsMDK-<version>.zip`.

The Gradle wrapper is not taken from `template/`: packaging always ships the root repo's
`gradlew`, `gradlew.bat` and `gradle/wrapper/`, so the zip's Gradle version matches this repo
automatically and there is only one wrapper to maintain. Use `./gradlew syncTemplateWrapper` if
you also want the copy inside `template/` refreshed in the source repo.

To prove the zip is usable (even before a new version is published to Maven Central):

```bash
./gradlew verifyMdk
```

This publishes `plugin` and `sugar` into `build/repo/`, injects that local repository via a
temporary Gradle init script, and runs `./gradlew build` inside `build/mdk/`. The packaged zip
itself contains no `gradle/repo/`.

## Development

```bash
./gradlew :plugin:build :sugar:build
```

The plugin and sugar projects are ordinary Gradle subprojects, so they compile and test without
building the template first.
