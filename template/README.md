# Outlands Mod Development Kit

A template for Minecraft 1.12.2 mods built with the standalone Outlands Gradle plugin. The plugin
downloads the Outlands loader, builds an MCP-named game jar, remaps the project, and produces a
reobfuscated jar — without Unimined, ModDevGradle, or any other build plugin.

Out of the box:

- Compile-time annotation processors for registry entries, network packets, and NBT serialization.
- A bytecode-level physical side check that catches client-only calls in common code.
- Automatic Mixin config generation, access-transformer mapping, and SRG/MCP remapping.
- A one-command project initializer, a template doctor, and a CI workflow.

JDK 25 is provisioned through a Gradle toolchain (the foojay resolver downloads it if missing); no
other local setup is needed.

## Quick start

Set `mod_id`, `mod_name`, and `root_package` in `gradle.properties`, then run:

```bash
./gradlew initMod --preview   # list the planned changes, touch nothing
./gradlew initMod             # apply them
./gradlew runClient
```

`initMod` rewrites the properties, moves the example sources into your package, renames the example
AT and Mixin files, and moves `assets/modid` to `assets/<mod id>`. The asset rename matters: model
bindings resolve against the registry name, so a stale namespace renders every item as the
missing-texture checkerboard. All changes are validated before anything is written; a conflict
aborts the run with the full list of clashes.

| Flag | Effect |
| --- | --- |
| `--preview` | Print the plan without writing anything |
| `--force` | Overwrite destination files that already exist |
| `--strip-examples` | Delete the demo packets, registry entries, NBT types and item models, and turn off access transformers, Mixin and the coremod |
| `--no-git` | Skip creating a git repository |

`--mod-id`, `--mod-name`, `--root-package`, `--mod-version`, and `--mod-class` override the
corresponding properties for scripted use. `--strip-examples` leaves only the main class,
`Reference`, the proxy pair and `IProxy`. If the project is not already in a git work tree,
`initMod` runs `git init`, stages everything, and creates an `Initial commit`; an existing repository
is never touched. Re-running with the same values is a no-op; changing `mod_id` after migration
fails loudly.

To configure manually instead: set the four properties above, rename `modid_at.cfg` and the
`assets/modid` folder, move the classes under `com.example.modid` into your package (keep
`Reference` in `src/main/java-templates`), then run `./gradlew outlandsDoctor` to review leftover
placeholders.

## Project layout

| Path | Contents |
| --- | --- |
| `gradle/repo/` | Embedded local Maven repository holding the plugin and sugar jar |
| `src/main/java/` | Mod sources, starting with the `com.example.modid` examples |
| `src/main/java-templates/` | Sources expanded with `{{ placeholder }}` values at build time |
| `src/main/resources/` | Resources packaged into the jar, including the example AT file |
| `src/test/java/` | JUnit tests, compiled and run against the MCP-named game jar |

`mcmod.info` and `pack.mcmeta` are generated from `gradle.properties` and the AT/Mixin/Coremod
settings; the template ships no copy of either. Hand-written versions under `src/main/resources`
take precedence.

## Tasks

| Task | Description |
| --- | --- |
| `initMod` | Configures the template and migrates the example files |
| `outlandsDoctor` | Reports placeholders and missing files for enabled features |
| `runClient` / `runServer` | Launches the development client or server |
| `genSources` | Decompiles the game jar for IDE navigation |
| `build` | Compiles, tests, and produces the reobfuscated jar |
| `verifyOutlandsSideCalls` | Checks for cross-side references in common code |
| `reobfJar` | Reobfuscates the built jar from MCP to SRG names |
| `generateMixinJson` / `syncOutlandsMixinConfigs` | Generates or updates Mixin configs |
| `generateOutlandsAssetConstants` | Generates type-safe constants from resources |
| `publishToMavenLocal` | Publishes to `~/.m2` (requires `publish_to_local_maven = true`) |
| `spotlessApply` / `spotlessCheck` | Formats or verifies sources (requires `enable_spotless = true`) |

## Asset constants

With `generate_asset_constants = true` (default), constants are generated into
`build/generated/sources/outlands/assets/java` and wired into the main source set.
`asset_constants_kinds` defaults to `lang,textures,sounds`; add `loot_tables`, `recipes`, `models`,
or `blockstates` only if needed — their eager `ResourceLocation` fields add class data.

| Source | Generated class | Example |
| --- | --- | --- |
| `lang/en_us.lang` | `ModLang` | `ModLang.TILE_MYMOD_MANA_ORE_NAME` |
| `lang/en_us.lang` | `ModLangClient` | `ModLangClient.formatTILE_MYMOD_MANA_ORE_NAME()` |
| `textures/**/*.png` | `ModTextures` | `ModTextures.Blocks.MANA_ORE` |
| `sounds.json` | `ModSounds` | `ModSounds.ITEM_MYMOD_PING` |
| `loot_tables/**/*.json` | `ModLootTables` | `ModLootTables.CHESTS_DUNGEON` |
| `recipes/**/*.json` | `ModRecipes` | `ModRecipes.EXAMPLE_ITEM` |
| `models/**/*.json` | `ModModels` | `ModModels.ITEM_EXAMPLE_ITEM` |
| `blockstates/**/*.json` | `ModBlockstates` | `ModBlockstates.MANA_ORE` |

`ModLangClient` carries `@SideOnly(Side.CLIENT)` so a dedicated server never loads it.
`asset_i18n_missing` (`warn`/`error`/`off`) checks missing keys in non-English lang files;
`asset_constants_package` overrides the generated package.

## Running

The client uses `run/`, the server `run/server/`. Dependencies are handed to the loader directly
from Gradle's cache — do not also place the same jar in `mods/`, or it loads twice. The first server
start writes `eula.txt` and `server.properties` with `online-mode=false`; existing files are never
overwritten. Every run starts with `-Xmx2G`; add JVM arguments through `outlands.runs`:

```kotlin
outlands {
    runs.named("server") {
        jvmArgs.add("-Dfoo=bar")
        jvmArgs.add("-Xmx4G") // the last -Xmx wins
    }
}
```

`outlands_version` pins the loader release; changing it downloads a fresh cache in
`~/.gradle/caches/outlands/`. Derived artifacts (AT-applied jar, MCP jar, decompiled sources,
remapped mod jars) live in the project's `build/outlands`. `extra_jvm_args` in `gradle.properties`
appends arguments to every run.

## Mod dependencies

Use the mod configurations, or the game will crash at runtime:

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
from `build/outlands`, without a duplicate in `mods/`. Plain `implementation` dependencies are
ordinary libraries, not mods. `contain` copies a dependency to `META-INF/libraries` (loader-mounted);
`shaded` unpacks it into the jar, or merges it with Shadow when `enable_shadow = true`.

## Annotations

Shipped in the `outlands-sugar` jar inside `gradle/repo/`; the plugin configures their processors,
so no extra build script setup is needed.

### `@AutoRegister`

Registers a Forge 1.12.2 entry from a `public static final` field during the matching
`RegistryEvent.Register<T>`. Apply it to fields, or to a holder class to scan all its fields;
`@AutoRegister.Skip` excludes one.

```java
public final class ModItems {
    @AutoRegister("example_item")
    public static final Item CUSTOM_ITEM = new Item();
}
```

`value()` defaults to the field name in lower snake case. `itemBlock()` (blocks only) registers an
`ItemBlock`; `model()` binds the default inventory model. Generates `AutoRegistries` (common) and
`AutoClientRegistries` (client-only, `@SideOnly(Side.CLIENT)`) in `<package>.registry`. A missing
`assets/<mod id>/models/item/<name>.json` produces a compile warning.

### `@AutoPacket`

Turns a `record` into a `SimpleNetworkWrapper` packet. One generated class implements both
`IMessage` and `IMessageHandler`, with `ByteBuf` serialization for every component.

```java
@AutoPacket(side = PacketSide.SERVER)
public record PingPacket(int count, String message, BlockPos pos) {
    public void handle(MessageContext ctx) {
        ExampleMod.LOGGER.info("Received {}", count);
    }
}
```

`side()` selects `CLIENT`, `SERVER`, or `BOTH`. `id()` defaults to `-1` (lowest free ID in
alphabetical order) — set it explicitly once a packet ships, since renaming changes the order.
`mainThread()` defaults to `true`. The record declares either `public void handle(MessageContext)`
or `public static void handle(PingPacket, MessageContext)`. Register and send via the generated
helper:

```java
AutoPackets.registerAll(NETWORK);
AutoPackets.sendToServer(NETWORK, new PingPacket(1, "hello", BlockPos.ORIGIN));
```

`PingPacketMessage` stays in the record's package; `AutoPackets` always goes to
`<root_package>.<mod_id>.network` (override with `packetPackage`). Supported components mirror the
NBT processor: primitives, `String`, `UUID`, `BlockPos`, `Vec3d`, `NBTTagCompound`, `ItemStack`,
`ResourceLocation`, enums, arrays, `List<T>`, and nested records.

### `@NbtSerializable`

Generates a same-package `<Class>Nbt` helper: classes get `write(target, nbt)` / `read(target, nbt)`,
records get `toNbt(value)` / `fromNbt(nbt)`. All non-static, non-transient fields are serialized by
default; `optIn = true` limits this to `@NbtField`, `@NbtIgnore` excludes a field.

```java
@NbtSerializable
public final class ManaData {
    @NbtField("mana")
    private int currentMana = 100;

    public int getCurrentMana() { return currentMana; }
    public void setCurrentMana(int value) { currentMana = value; }
}

ManaDataNbt.read(data, nbt);
ManaDataNbt.write(data, nbt);
```

Reads are guarded by `hasKey`, so old saves keep field defaults. Private fields need `getX()` /
`setX(...)` accessors or package-private visibility; `final` fields are accepted only when they
implement `INBTSerializable`. Supported types include primitives, `String`, `byte[]`, `int[]`,
`UUID`, `BlockPos`, `ItemStack`, `ResourceLocation`, `NBTTagCompound`, enums, `List<T>`, and other
`@NbtSerializable` types.

### Physical side check

`verifyOutlandsSideCalls` runs after `compileJava` and scans method bodies with ASM for common code
that calls client-only or server-only symbols; the report goes to
`build/reports/outlands/side-calls.txt`. `side_check_mode` accepts `off`, `warn`, or `error`
(default). A symbol is side-specific when it carries `@ClientOnly`, `@ServerOnly`, or Forge's
`@SideOnly`, lives in a `.client.` / `.server.` package, or extends a side-specific base such as
`GuiScreen`. Use `@SuppressSideCheck` only for deliberate reflective entry points.

## Runtime modification

**Access transformers** use MCP names; the plugin maps them to SRG names when reobfuscating and
applies them to development game jars. `access_transformer_locations` lists files relative to
`src/main/resources`; each lands under `META-INF/` at the same path.

**Mixins** need no manual config: with `use_mixins = true` and `auto_sync_mixins = true`,
`syncOutlandsMixinConfigs` generates `<mod_id>.mixins.json` from compiled `@Mixin` classes. Set
`mixin_package` (defaults to `${root_package}.${mod_id}.mixin`) and optionally `mixin_plugin`.
`@SideOnly`, a `.client.` / `.server.` subpackage, or a `net.minecraft.client.*` target routes a
mixin to the client or server list automatically. No refmap is needed — selectors are rewritten to
SRG names at reobfuscation; `remap = false` keeps them as written.

**Coremods**: set `is_coremod = true` and `coremod_plugin_class_name` when shipping an
`IFMLLoadingPlugin`, and `coremod_includes_mod = false` if there is no `@Mod` class.

## Testing, publishing, and output

With `enable_junit_testing = true`, tests under `src/test/java` compile and run against the
MCP-named game jar, so they may use Minecraft classes directly:

```bash
./gradlew test
```

`show_testing_output = true` prints test stdout; round-trip tests for generated packets and NBT
helpers are included. `./gradlew genSources` decompiles the game jar into
`build/outlands/named/outlands-mcp-sources.jar` and attaches it to IDEA.

Set `publish_to_maven = true`, `maven_url`, and optionally `maven_name` in `gradle.properties`, then
run `./gradlew publish`. Credentials come from `<maven_name>Username` / `<maven_name>Password`
Gradle properties (spaces removed from `maven_name`) or matching `ORG_GRADLE_PROJECT_*` variables.
`publish_to_local_maven = true` enables `publishToMavenLocal`.

`.github/workflows/ci.yml` builds on every push and uploads `build/libs` as an artifact. A tag push
also creates a GitHub Release and uploads via `mc-publish` to CurseForge and Modrinth; replace the
`modrinth-id` / `curseforge-id` placeholders and add the `MODRINTH_TOKEN` / `CURSEFORGE_TOKEN`
secrets, then remove `continue-on-error` from those steps.

| Output jar | Description |
| --- | --- |
| `<mod id>-<version>.jar` | Reobfuscated jar for players |
| `<mod id>-<version>-dev.jar` | Development jar with MCP names |
| `<mod id>-<version>-sources.jar` | Sources jar |
| `<mod id>-<version>-javadoc.jar` | Javadoc jar (`generate_javadocs_jar = true`) |
| `<mod id>-<version>-shadow.jar` | Shaded jar with MCP names (`enable_shadow = true`) |

`jar` is finalized by `reobfJar`; with Shadow enabled the loadable jar is `reobfShadowJar` instead.

## IDE and formatting

After a Gradle sync, IDEA shows `1. Build`, `2. Run Client`, and `3. Run Server` configurations —
use those, not the blue-icon `Minecraft Client`. `modImplementation` / `modCompileOnly` dependencies
are remapped to MCP names before sync. An `.editorconfig` is included; Spotless is enabled with
`enable_spotless = true`:

```bash
./gradlew spotlessApply   # format Java sources and Gradle scripts
./gradlew spotlessCheck   # verify formatting (also part of build)
```
