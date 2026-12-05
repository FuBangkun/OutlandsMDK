# Outlands MDK

Source repository for the Outlands 1.12.2 mod development kit. It contains the standalone Gradle
plugin, the compile-time `sugar` annotation processors, and the clean mod template that is shipped
to mod authors.

## Layout

```text
plugin/    Standalone Gradle plugin (`com.fubangkun.outlandsgradle`)
sugar/     Annotation processors and annotations used by mod sources
template/  Clean mod project published to mod authors
```

`template/` is a real Gradle project. It resolves the plugin through a local Maven repository
(`gradle/repo/`) that is embedded in the distributable zip, so a new mod project does not carry the
plugin sources and does not need `includeBuild`.

## Packaging

```bash
./gradlew packageMdk
```

This publishes `plugin`, its plugin marker, and `sugar` into `build/mdk/gradle/repo/`, copies
`template/` next to it, and builds `OutlandsMDK-<version>.zip`.

The Gradle wrapper is not taken from `template/`: packaging always ships the root repo's
`gradlew`, `gradlew.bat` and `gradle/wrapper/`, so the zip's Gradle version matches this repo
automatically and there is only one wrapper to maintain. Use `./gradlew syncTemplateWrapper` if
you also want the copy inside `template/` refreshed in the source repo.

To prove the zip is usable:

```bash
./gradlew verifyMdk
```

This runs `./gradlew build` inside the packaged template. Packaging pins the template's plugin
version and `outlands_version` to the values in the root `gradle.properties`
(`outlands_mdk_version` and `outlands_version`).

## Development

```bash
./gradlew :plugin:build :sugar:build
```

The plugin and sugar projects are ordinary Gradle subprojects, so they compile and test without
building the template first.
