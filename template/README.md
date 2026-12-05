# Outlands Mod Development Kit

A template for Minecraft 1.12.2 mods built with the standalone Outlands Gradle plugin. The plugin
downloads the Outlands loader, builds an MCP-named game jar, remaps the project, and produces a
reobfuscated jar — without Unimined, ModDevGradle, or any other build plugin. It builds on the
Gradle API, ASM, Shadow, IDEA Ext, Spotless, and Vineflower only.

What the kit provides out of the box:

- Compile-time annotation processors for registry entries, network packets, and NBT serialization.
- A bytecode-level physical side check that catches client-only calls in common code before a
  dedicated server ever loads them.
- Automatic Mixin config generation, access-transformer mapping, and SRG/MCP remapping.
- A one-command project initializer, a template doctor, and a CI workflow that builds on every push
  and releases on tags.

## Requirements

JDK 25 is provisioned through a Gradle toolchain; the foojay resolver downloads it automatically
when it is missing. No other local setup is needed.

## Quick start

Set `mod_id`, `mod_name`, and `root_package` in `gradle.properties`, then let `initMod` do the file
moves that are tedious to do by hand:

```bash
./gradlew initMod --preview   # list the planned changes, touch nothing
./gradlew initMod             # apply them
```

`initMod` rewrites the properties, moves the example sources into your package, renames the example
AT and Mixin files, and moves `assets/modid` to `assets/<mod id>`. The asset rename matters: model
bindings resolve against the registry name, so a stale namespace renders every item as the
missing-texture checkerboard.

All options are optional and act as overrides for scripted use; the properties stay the source of
truth. `--mod-id`, `--mod-name`, `--root-package`, `--mod-version`, and `--mod-class` override the
corresponding values. Three flags cover one-shot actions instead of configuration:

| Flag | Effect |
| --- | --- |
| `--preview` | Print the plan without writing anything |
| `--force` | Overwrite destination files that already exist |
| `--strip-examples` | Delete the demo packets, registry entries, NBT types and item models, and turn off access transformers, Mixin and the coremod |
| `--no-git` | Skip creating a git repository |

`--strip-examples` also removes `<mod id>_at.cfg`, the Mixin classes, `ModMixinConfigPlugin` and
`ExampleLoadingPlugin`, and sets `use_access_transformer`, `use_mixins` and `is_coremod` to `false`.
What remains is the main class, `Reference`, the proxy pair and `IProxy`.

When the project is not already inside a git work tree, `initMod` finishes by running `git init`,
staging everything the template `.gitignore` allows, and creating an `Initial commit`. An existing
repository is never touched — no new commit, no staging — and `--no-git` skips the step entirely. A
missing `user.name` or `user.email` downgrades the commit to a warning; the migration itself still
succeeds.

Every change is planned and validated before a single file is written, so a conflict aborts the run
with the complete list of clashes and leaves the project untouched. Re-running with the same values
is a no-op; running with a different `mod_id` on an already-migrated project fails loudly, because
the old package can no longer be inferred.

To configure manually instead:

1. Set `mod_id`, `mod_name`, `root_package`, and `mod_version` in `gradle.properties`.
2. Rename `src/main/resources/modid_at.cfg` to `<your mod id>_at.cfg` (or change
   `access_transformer_locations`), and remove the example entry if you do not need an access
   transformer.
3. Move the classes under `com.example.modid` into your own package. `Reference` is generated from
   `src/main/java-templates`; keep it in your top-level package.
4. Move `src/main/resources/assets/modid` to `assets/<your mod id>` and update the namespace inside
   the JSON files.
5. Run `./gradlew outlandsDoctor` to review leftover placeholders and enabled features whose files
   are missing. It is advisory and never blocks the build.
6. Run `./gradlew build` and `./gradlew runClient`.

## Project layout

| Path | Contents |
| --- | --- |
| `gradle/repo/` | Embedded local Maven repository holding the Outlands plugin and sugar jar |
| `src/main/java/` | Mod sources, starting with the `com.example.modid` examples |
| `src/main/java-templates/` | Sources expanded with `{{ placeholder }}` values at build time |
| `src/main/resources/` | Resources packaged into the jar, including the example AT file |
| `src/test/java/` | JUnit tests, compiled and run against the MCP-named game jar |

`mcmod.info` and `pack.mcmeta` are generated from `gradle.properties`, the access transformers,
the coremod settings, and the Mixin configs — the template ships no copy of either. To add custom
JSON fields, place `mcmod.info` or `pack.mcmeta` under `src/main/resources`; a hand-written file
takes precedence and is never overwritten.

## Tasks

| Task | Description |
| --- | --- |
| `initMod` | Configures the template and migrates the example files |
| `outlandsDoctor` | Reports placeholders and missing files for enabled features |
| `runClient` | Launches the development client |
| `runServer` | Launches the development server |
| `genSources` | Decompiles the game jar for IDE navigation |
| `build` | Compiles, tests, and produces the reobfuscated jar |
| `verifyOutlandsSideCalls` | Checks for cross-side references in common code |
| `reobfJar` | Reobfuscates the built jar from MCP to SRG names |
| `generateMixinJson` | Generates a missing Mixin config from the configured list |
| `syncOutlandsMixinConfigs` | Scans compiled `@Mixin` classes and updates the configs |
| `generateOutlandsAssetConstants` | Generates type-safe constants from language files, textures and JSON resources |
| `publishToMavenLocal` | Publishes to `~/.m2` (requires `publish_to_local_maven = true`) |
| `spotlessApply` / `spotlessCheck` | Formats or verifies sources (requires `enable_spotless = true`) |

## Asset constants

Set `generate_asset_constants = true` (the default) to generate constants from
`src/main/resources/assets/<mod id>` into `build/generated/sources/outlands/assets/java`, which is
wired into the main source set. No manual `dependsOn` is needed: adding the generated directory to
`main.java` makes Gradle track the task as a dependency of `compileJava`.

`asset_constants_kinds` controls what is scanned and defaults to `lang,textures,sounds`. The heavier
JSON-backed kinds — `loot_tables`, `recipes`, `models` and `blockstates` — are opt-in, because their
`ResourceLocation` fields are initialized eagerly in `<clinit>` and large asset trees can add a lot
of class data.

| Source | Generated class | Example |
| --- | --- | --- |
| `lang/en_us.lang` | `ModLang` | `ModLang.TILE_MYMOD_MANA_ORE_NAME` — the English text is shown in the constant's Javadoc |
| `lang/en_us.lang` | `ModLangClient` | `ModLangClient.formatTILE_MYMOD_MANA_ORE_NAME()` — validates argument count and calls `I18n.format` |
| `textures/**/*.png` | `ModTextures` | `ModTextures.Blocks.MANA_ORE`, `ModTextures.Gui.HUD` |
| `sounds.json` | `ModSounds` | `ModSounds.ITEM_MYMOD_PING` |
| `loot_tables/**/*.json` | `ModLootTables` | `ModLootTables.CHESTS_DUNGEON` |
| `recipes/**/*.json` | `ModRecipes` | `ModRecipes.EXAMPLE_ITEM` |
| `models/**/*.json` | `ModModels` | `ModModels.ITEM_EXAMPLE_ITEM` |
| `blockstates/**/*.json` | `ModBlockstates` | `ModBlockstates.MANA_ORE` |

Only the `String` keys and `ResourceLocation` values live in the common classes; the `I18n` helpers
are isolated in `ModLangClient`, which carries `@SideOnly(Side.CLIENT)` so a dedicated server never
loads the client class. Identifier collisions are resolved with a numeric suffix and a warning, and
source files are scanned in sorted order to keep incremental builds stable.

`asset_i18n_missing` controls missing-key checks against `en_us.lang` in other language files:
`warn` (default), `error`, or `off`. Override the generated package with
`asset_constants_package`; it defaults to `<root_package>.<mod_id>.assets`.

## Running

The client uses `run/` as its game directory; the server uses `run/server/`. Mod dependencies are
not copied into the `mods` folder — the run tasks hand them to the loader directly from Gradle's
dependency cache. The folder is still read by the game, so you can drop a jar in by hand, but the
same mod must then not be declared in the build: the loader identifies mods by file path and would
load it twice.

On first start the server writes `eula.txt` and a `server.properties` with `online-mode=false`, so
development clients do not need a premium account. Edit the generated file to change the value; an
existing `server.properties` is never overwritten.

Every run starts with `-Xmx2G`. The run's own `jvmArgs` and `extra_jvm_args` are appended, and
because the JVM honors the last value of an option, `-Xmx4G` raises the heap:

```kotlin
outlands {
    runs.named("server") {
        jvmArgs.add("-Dfoo=bar")
    }
}
```

`runServer` skips the asset download; only a client run needs assets. Both raw game artifacts and
assets are shared across projects, so a second project only redoes the remapping. `outlands_version`
pins the loader's SemVer release (for example `0.13.2`; prereleases are named `0.14.0-rc.1`), and the
cache folder is keyed by that exact string, so switching versions downloads a fresh set and leaves
the previous folder behind to delete when convenient.

| Folder | Contents |
| --- | --- |
| `~/.gradle/caches/outlands/<outlands_version>` | `outlands-universal.jar`, `outlands-srg.jar`, `outlands-installer.jar`, `libraries/` |
| `~/.gradle/caches/outlands/minecraft/1.12.2` | `vanilla-client.jar`, `client-extra.jar` |
| `~/.gradle/caches/outlands/assets` | Asset index and objects |

Derived artifacts — the AT-applied jar, the MCP-named jar, decompiled sources, and remapped mod
jars — stay in the project's `build/outlands` folder, because they depend on that project's access
transformers and dependencies.

## Mod dependencies

Declare mods with the mod configurations, or the game will crash at runtime:

| Configuration | Compile time | Development runs | Remapped |
| --- | --- | --- | --- |
| `modImplementation` | Yes | Yes | Yes |
| `modCompileOnly` | Yes | No | Yes |
| `modRuntimeOnly` | No | Yes | Yes |
| `modLibrary` | Yes | Yes | No |

```kotlin
dependencies {
    modImplementation("curse.maven:had-enough-items-557549:9641480")
}
```

`modImplementation` and `modRuntimeOnly` dependencies are passed to the loader as remapped copies
from `build/outlands`, without a duplicate in the `mods` folder. The loader registers them as mods
and puts them on the launch class loader, which is where Mixin finds the classes a mixin targets.
Plain `implementation` dependencies are ordinary libraries and are not treated as mods.

### Bundling libraries

- `contain` copies the dependency to `META-INF/libraries` and names it in the manifest
  (`ContainedDeps`), which is what makes the loader mount it as a library.
- `shaded` unpacks the dependency into the jar, or merges it with the Shadow plugin when
  `enable_shadow = true`.

## Annotations

The annotations below are shipped in the `outlands-sugar` jar inside `gradle/repo/`. The plugin
configures their processors, so no extra build script setup is required.

### Registry entries: `@AutoRegister`

Registers a Forge 1.12.2 entry from a `public static final` field during the matching
`RegistryEvent.Register<T>`. Apply it to individual fields, or to a holder class to register every
public static final registry-entry field; `@AutoRegister.Skip` excludes one field from a class scan.

```java
public final class ModItems {
    @AutoRegister("example_item")
    public static final Item CUSTOM_ITEM = new Item();
}
```

`value()` defaults to the field name in lower snake case. `itemBlock()` (blocks only) also registers
an `ItemBlock` during the item event, and `model()` binds the default inventory model during
`ModelRegistryEvent`. Two classes are generated in `<package>.registry`:

- `AutoRegistries` — common registrations, safe to load on a dedicated server.
- `AutoClientRegistries` — model bindings, annotated with `Side.CLIENT` so client-only classes are
  never loaded on the server.

A missing `assets/<mod id>/models/item/<name>.json` produces a compile warning. After `initMod`,
rename the example `assets/modid` folder to your mod id as well.

### Network packets: `@AutoPacket`

Turns a `record` into a `SimpleNetworkWrapper` packet. The processor generates one class that
implements both `IMessage` and `IMessageHandler`, with `ByteBuf` serialization for every component,
plus a central `AutoPackets` helper for registration and sending. Each packet therefore costs one
class, not two.

```java
@AutoPacket(side = PacketSide.SERVER)
public record PingPacket(int count, String message, BlockPos pos) {
    public void handle(MessageContext ctx) {
        ExampleMod.LOGGER.info("Received {}", count);
    }
}
```

- `side()` selects `CLIENT`, `SERVER`, or `BOTH` registration.
- `id()` defaults to `-1`, which takes the lowest free ID in alphabetical order of qualified name.
  That order changes whenever a record is renamed or moved to another package, so set `id`
  explicitly once a packet ships; the processor warns about every implicit ID it assigns.
- `mainThread()` defaults to `true` and schedules handling on the game thread.

The record declares either `public void handle(MessageContext ctx)` or
`public static void handle(PingPacket packet, MessageContext ctx)`. Register the generated packets
once, and send them through the same helper:

```java
AutoPackets.registerAll(NETWORK);
AutoPackets.sendToServer(NETWORK, new PingPacket(1, "hello", BlockPos.ORIGIN));
```

The generated `PingPacketMessage` stays in the record's own package, but `AutoPackets` is always
written to the packet package (`<root_package>.<mod_id>.network`, overridable with `packetPackage`).
A record outside that package still works — the registry refers to it by fully qualified name — but
the processor emits a warning, since a `network` package that only holds the registry is confusing.
Because the package is not inferred, building without the plugin fails with an explicit error rather
than placing the registry somewhere unpredictable.

Supported component types mirror the NBT processor: primitives and their boxed forms, `String`,
`UUID`, `BlockPos`, `Vec3d`, `NBTTagCompound`, `ItemStack`, `ResourceLocation`, enums, arrays,
`List<T>`, and nested records.

### NBT serialization: `@NbtSerializable`

Generates a same-package `<Class>Nbt` helper. Classes get `write(target, nbt)` and
`read(target, nbt)`; records get `toNbt(value)` and `fromNbt(nbt)`. Every non-static,
non-transient field is serialized by default; `optIn = true` limits this to `@NbtField`,
`@NbtIgnore` excludes a field, and `@NbtField("key")` selects a custom key.

```java
@NbtSerializable
public final class ManaData {
    @NbtField("mana")
    private int currentMana = 100;

    public int getCurrentMana() { return currentMana; }
    public void setCurrentMana(int value) { currentMana = value; }
}

// In the consumer:
ManaDataNbt.read(data, nbt);
ManaDataNbt.write(data, nbt);
```

Supported types include primitives, `String`, `byte[]`, `int[]`, `UUID`, `BlockPos`, `ItemStack`,
`ResourceLocation`, `NBTTagCompound`, enums, `INBTSerializable<NBTTagCompound>`, `List<T>` of
primitives or strings, and other `@NbtSerializable` types. Reads are guarded by `hasKey`, so an old
save keeps the field's default value; UUID uses `hasUniqueId` because its two longs are stored under
suffixed keys.

Private fields need `getX()`/`isX()` and `setX(...)` accessors, or must be package-private. A
`final` field is accepted only when it implements `INBTSerializable`, which is loaded in place;
`@NbtIgnore` or removing `final` are the alternatives.

### Physical side check

`verifyOutlandsSideCalls` runs after `compileJava` and scans method bodies with ASM. It reports
common code that calls client-only or server-only symbols — method calls, field access, `new`,
casts, class literals, and lambdas — before a dedicated server can fail with
`NoClassDefFoundError`. The report is written to `build/reports/outlands/side-calls.txt`.

`side_check_mode` accepts `off`, `warn`, or `error` (the default). A method is treated as client or
server side when it or its class carries `@ClientOnly`, `@ServerOnly`, or Forge's `@SideOnly`; when
the class lives in a `.client.` or `.server.` package; when the package is a known client or server
package; or when the class extends a side-specific base such as `GuiScreen`. Lambdas inherit the
side of the method that captures them. Use `@SuppressSideCheck` only for deliberate reflective entry
points that the scanner cannot follow — never to silence a genuine cross-side call.

## Access transformers

Write AT files with **MCP names**. The plugin maps the entries to SRG names when it reobfuscates the
jar, and applies them to the game jar of a development run, so the widened members are usable there
too.

`access_transformer_locations` lists the files relative to `src/main/resources`. Each one lands in
the jar under `META-INF/` at that same path, which is where the loader opens it.

## Mixins

1. A manual `mixins.json` is unnecessary: with `use_mixins = true` and `auto_sync_mixins = true`,
   `syncOutlandsMixinConfigs` generates `<mod_id>.mixins.json` in
   `build/generated/resources/outlands/mixins` from your compiled `@Mixin` classes.
2. Set `mixin_package` (defaults to `${root_package}.${mod_id}.mixin`) and the optional
   `mixin_plugin` (`IMixinConfigPlugin`) in `gradle.properties`.
3. `@SideOnly(Side.CLIENT)` / `@SideOnly(Side.SERVER)`, a `.client.` / `.server.` subpackage, or a
   target under `net.minecraft.client.*` routes a mixin to the `client` or `server` list
   automatically.
4. The generated `mcmod.info` already lists every configured Mixin config in its `jar` section, so
   no declaration is needed. Add a hand-written `src/main/resources/mcmod.info` only if you need
   custom JSON fields.
5. Development runs receive `-Doutlands.dev.mixin=<config>` automatically. If you need custom JSON
   fields, place `<mod_id>.mixins.json` in `src/main/resources` and it is updated in place instead.

No refmap is needed: when the jar is reobfuscated, the plugin rewrites the member selectors of the
Mixin annotations (`method`, `target`, `@Desc`, `@Accessor`, and so on) to SRG names. A mixin with
`remap = false` keeps its selectors as written.

## Coremod

Set `is_coremod = true` and `coremod_plugin_class_name` in `gradle.properties` when the mod ships an
`IFMLLoadingPlugin`. Set `coremod_includes_mod = false` if the coremod has no `@Mod` class.

## Testing

With `enable_junit_testing = true`, tests under `src/test/java` compile and run against the MCP-named
game jar and the game libraries, so a unit test may use Minecraft classes directly:

```bash
./gradlew test
```

`show_testing_output = true` prints what tests write to standard output. The template includes
round-trip tests for the generated packet and NBT helpers.

## Minecraft sources

`./gradlew genSources` decompiles the MCP-named game jar into
`build/outlands/named/outlands-mcp-sources.jar` and attaches it to the game library in IntelliJ
IDEA. The task also runs before an IDEA sync.

## Publishing

Set `publish_to_maven = true`, `maven_url`, and optionally `maven_name` in `gradle.properties`, then
run `./gradlew publish`. Credentials are read from the Gradle properties
`<maven_name>Username` and `<maven_name>Password` with spaces removed from `maven_name`; for the
default `Mod Name` that is `ModNameUsername` and `ModNamePassword`, taken from
`~/.gradle/gradle.properties` or `ORG_GRADLE_PROJECT_<property>` environment variables.

`publish_to_local_maven = true` enables `publishToMavenLocal`, which publishes to `~/.m2` without a
remote repository.

### CI, GitHub Releases, CurseForge, and Modrinth

`.github/workflows/ci.yml` is the only workflow. Every push or manual run builds the mod and uploads
`build/libs` as an artifact. A tag push also publishes the loadable jar
(`build/libs/<mod id>-<version>.jar`) as a GitHub Release, then uploads it to CurseForge and
Modrinth through `mc-publish`.

The workflow removes the `-dev`, `-sources`, `-javadoc`, and `-shadow` jars before release. Replace
the `modrinth-id` and `curseforge-id` placeholders and add the `MODRINTH_TOKEN` and
`CURSEFORGE_TOKEN` secrets. Until then the upload step is marked `continue-on-error`, so a platform
failure does not fail the job; remove that flag once the IDs and secrets are set. If the build or
the GitHub Release step fails on a tag, the workflow deletes the release and the tag so it can be
retried.

## Output

| File | Description |
| --- | --- |
| `<mod id>-<version>.jar` | Reobfuscated jar for players |
| `<mod id>-<version>-dev.jar` | Development jar with MCP names |
| `<mod id>-<version>-sources.jar` | Sources jar |
| `<mod id>-<version>-javadoc.jar` | Javadoc jar, with `generate_javadocs_jar = true` |
| `<mod id>-<version>-shadow.jar` | Shaded jar with MCP names, with `enable_shadow = true` |

`jar` is finalized by `reobfJar`, so building it alone still leaves the reobfuscated jar behind.
With `enable_shadow = true`, the loadable jar is the reobfuscated `shadowJar` (`reobfShadowJar`)
instead.

## Code formatting

The repository includes an `.editorconfig` for consistent indentation and line endings. Optional
Spotless formatting is enabled with `enable_spotless = true`:

```bash
./gradlew spotlessApply   # format Java sources and Gradle scripts
./gradlew spotlessCheck   # verify formatting (also runs as part of check/build)
```

## IntelliJ IDEA

The plugin configures IDEA through JetBrains' official Gradle integration plugin. The `1. Build`,
`2. Run Client`, and `3. Run Server` configurations appear after a Gradle sync. Do not use the
`Minecraft Client` configuration with the blue icon; use `2. Run Client` instead.

Mod dependencies declared with `modImplementation` or `modCompileOnly` are remapped to MCP names
before sync and added to IDEA's compile classpath, so IDEA shows the remapped local jars rather than
their original Maven coordinates.
