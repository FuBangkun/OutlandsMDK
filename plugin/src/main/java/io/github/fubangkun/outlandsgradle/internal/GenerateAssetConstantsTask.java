package io.github.fubangkun.outlandsgradle.internal;

import groovy.json.JsonSlurper;
import java.io.IOException;
import java.nio.charset.StandardCharsets;
import java.nio.file.Files;
import java.nio.file.Path;
import java.util.*;
import java.util.regex.Matcher;
import java.util.regex.Pattern;
import java.util.stream.Stream;
import javax.lang.model.SourceVersion;
import org.gradle.api.DefaultTask;
import org.gradle.api.GradleException;
import org.gradle.api.file.DirectoryProperty;
import org.gradle.api.provider.Property;
import org.gradle.api.tasks.*;
import org.gradle.api.tasks.Optional;
import org.gradle.work.DisableCachingByDefault;

/**
 * Generates type-safe constants for the resources shipped by a mod.
 *
 * <p>The generated classes contain only {@code String} keys and {@code ResourceLocation} values,
 * which are safe on both physical sides. Format helpers that call {@code I18n} are isolated in a
 * separate {@code @SideOnly(Side.CLIENT)} class so a dedicated server never loads that code.
 */
@DisableCachingByDefault(because = "Reads project resources and writes generated Java sources")
public abstract class GenerateAssetConstantsTask extends DefaultTask {
    private static final String GENERATED_BY =
            "io.github.fubangkun.outlandsgradle.internal.GenerateAssetConstantsTask";
    private static final Pattern PLACEHOLDER = Pattern.compile("(?<!%)%(?:(\\d+)\\$)?[sdifoxXeE]");
    private static final Set<String> RESERVED = Set.of("true", "false", "null", "_");
    private static final List<String[]> EXTRA_RESOURCES =
            List.of(
                    new String[] {"loot_tables", "ModLootTables"},
                    new String[] {"recipes", "ModRecipes"},
                    new String[] {"models", "ModModels"},
                    new String[] {"blockstates", "ModBlockstates"});

    private static TreeMap<String, String> readLang(Path file) throws IOException {
        TreeMap<String, String> values = new TreeMap<>();
        for (String raw : Files.readAllLines(file, StandardCharsets.UTF_8)) {
            String line = raw.trim();
            if (line.isEmpty() || line.startsWith("#") || line.startsWith("!")) {
                continue;
            }
            int equals = line.indexOf('=');
            if (equals > 0) {
                values.put(line.substring(0, equals).trim(), line.substring(equals + 1).trim());
            }
        }
        return values;
    }

    private static String langClass(
            String packageName, TreeMap<String, String> english, Map<String, String> constants) {
        StringBuilder code = header(packageName);
        code.append("public final class ModLang {\n");
        code.append("    private ModLang() {\n    }\n");
        for (Map.Entry<String, String> entry : english.entrySet()) {
            code.append("    /** \"").append(javadoc(entry.getValue())).append("\" */\n");
            code.append("    public static final String ")
                    .append(constants.get(entry.getKey()))
                    .append(" = \"")
                    .append(javaString(entry.getKey()))
                    .append("\";\n");
        }
        code.append("}\n");
        return code.toString();
    }

    private static String langClientClass(
            String packageName, TreeMap<String, String> english, Map<String, String> constants) {
        StringBuilder code = header(packageName);
        code.append(
                "@net.minecraftforge.fml.relauncher.SideOnly(net.minecraftforge.fml.relauncher.Side.CLIENT)\n");
        code.append("public final class ModLangClient {\n");
        code.append("    private ModLangClient() {\n    }\n");
        for (Map.Entry<String, String> entry : english.entrySet()) {
            String constant = constants.get(entry.getKey());
            int arguments = placeholderCount(entry.getValue());
            StringBuilder parameters = new StringBuilder();
            StringBuilder argumentsList = new StringBuilder();
            for (int i = 0; i < arguments; i++) {
                if (i > 0) {
                    parameters.append(", ");
                    argumentsList.append(", ");
                }
                parameters.append("Object arg").append(i);
                argumentsList.append("arg").append(i);
            }
            code.append("    /** \"").append(javadoc(entry.getValue())).append("\" */\n");
            code.append("    public static String format")
                    .append(constant)
                    .append("(")
                    .append(parameters)
                    .append(") {\n");
            code.append("        return net.minecraft.client.resources.I18n.format(ModLang.")
                    .append(constant)
                    .append(arguments == 0 ? "" : ", ")
                    .append(argumentsList)
                    .append(");\n");
            code.append("    }\n");
        }
        code.append("}\n");
        return code.toString();
    }

    private static String textureClass(
            String packageName,
            TreeMap<String, TreeMap<String, String>> groups,
            org.gradle.api.logging.Logger logger) {
        StringBuilder code = header(packageName);
        code.append("public final class ModTextures {\n");
        code.append("    private ModTextures() {\n    }\n");
        Set<String> usedTypes = new LinkedHashSet<>();
        for (Map.Entry<String, TreeMap<String, String>> group : groups.entrySet()) {
            String type = className(group.getKey(), "ModTextures", logger);
            String base = type;
            int suffix = 2;
            while (!usedTypes.add(type)) {
                type = base + "_" + suffix++;
                logger.warn(
                        "ModTextures: duplicate nested class name derived from '{}', using '{}'.",
                        group.getKey(),
                        type);
            }
            code.append("    public static final class ").append(type).append(" {\n");
            code.append("        private ").append(type).append("() {\n        }\n");
            NameRegistry names = new NameRegistry(logger);
            for (Map.Entry<String, String> entry : group.getValue().entrySet()) {
                code.append("        public static final net.minecraft.util.ResourceLocation ")
                        .append(names.unique(entry.getKey(), type))
                        .append(" = new net.minecraft.util.ResourceLocation(\"")
                        .append(javaString(entry.getValue()))
                        .append("\");\n");
            }
            code.append("    }\n");
        }
        code.append("}\n");
        return code.toString();
    }

    private static String resourceClass(
            String packageName,
            String className,
            TreeMap<String, String> entries,
            org.gradle.api.logging.Logger logger) {
        StringBuilder code = header(packageName);
        code.append("public final class ").append(className).append(" {\n");
        code.append("    private ").append(className).append("() {\n    }\n");
        NameRegistry names = new NameRegistry(logger);
        for (Map.Entry<String, String> entry : entries.entrySet()) {
            code.append("    public static final net.minecraft.util.ResourceLocation ")
                    .append(names.unique(entry.getKey(), className))
                    .append(" = new net.minecraft.util.ResourceLocation(\"")
                    .append(javaString(entry.getValue()))
                    .append("\");\n");
        }
        code.append("}\n");
        return code.toString();
    }

    private static StringBuilder header(String packageName) {
        StringBuilder code = new StringBuilder();
        code.append("package ").append(packageName).append(";\n\n");
        code.append("import javax.annotation.processing.Generated;\n\n");
        code.append("@Generated(\"").append(GENERATED_BY).append("\")\n");
        return code;
    }

    private static void write(Path output, String name, String content) throws IOException {
        Files.writeString(output.resolve(name), content, StandardCharsets.UTF_8);
    }

    private static int placeholderCount(String value) {
        Matcher matcher = PLACEHOLDER.matcher(value);
        int explicit = 0;
        int sequential = 0;
        while (matcher.find()) {
            String index = matcher.group(1);
            if (index == null) {
                sequential++;
            } else {
                explicit = Math.max(explicit, Integer.parseInt(index));
            }
        }
        // Mixing indexed and sequential placeholders is invalid for Formatter, but taking the
        // larger count still produces a signature that accepts every argument the text can use.
        return Math.max(explicit, sequential);
    }

    private static String javadoc(String value) {
        return value.replace("\\", "\\\\")
                .replace("*/", "*&#47;")
                .replace("\r", " ")
                .replace("\n", " ");
    }

    private static String javaString(String value) {
        return value.replace("\\", "\\\\")
                .replace("\"", "\\\"")
                .replace("\r", "\\r")
                .replace("\n", "\\n");
    }

    private static String constantName(String raw) {
        String name =
                raw.replace('.', '_')
                        .replace('-', '_')
                        .replace(' ', '_')
                        .replace('/', '_')
                        .replace('\\', '_')
                        .replaceAll("[^A-Za-z0-9_]", "_")
                        .toUpperCase(Locale.ROOT);
        if (name.isEmpty()) {
            return "EMPTY";
        }
        if (Character.isDigit(name.charAt(0))) {
            name = "_" + name;
        }
        if (RESERVED.contains(name.toLowerCase(Locale.ROOT))
                || SourceVersion.isKeyword(name.toLowerCase(Locale.ROOT))) {
            name = name + "_";
        }
        return name;
    }

    private static String className(
            String raw, String owner, org.gradle.api.logging.Logger logger) {
        String name = constantName(raw);
        StringBuilder mixed = new StringBuilder();
        for (String part : name.split("_")) {
            if (!part.isEmpty()) {
                mixed.append(part.charAt(0));
                if (part.length() > 1) {
                    mixed.append(part.substring(1).toLowerCase(Locale.ROOT));
                }
            }
        }
        String result = mixed.isEmpty() ? "Unnamed" : mixed.toString();
        if (Character.isDigit(result.charAt(0))) {
            result = "_" + result;
        }
        return result;
    }

    @Input
    public abstract Property<String> getModId();

    @Input
    public abstract Property<String> getPackageName();

    /**
     * Comparison mode for keys missing from translations: {@code off}, {@code warn} or {@code
     * error}.
     */
    @Input
    public abstract Property<String> getI18nMissingMode();

    /**
     * Resource kinds to scan: lang, textures, sounds, loot_tables, recipes, models, blockstates.
     */
    @Input
    public abstract org.gradle.api.provider.ListProperty<String> getKinds();

    @Optional
    @InputDirectory
    @PathSensitive(PathSensitivity.RELATIVE)
    public abstract DirectoryProperty getAssetsDirectory();

    @OutputDirectory
    public abstract DirectoryProperty getOutputDirectory();

    @TaskAction
    public void generate() throws IOException {
        Path output = getOutputDirectory().get().getAsFile().toPath();
        Files.createDirectories(output);
        // Generated sources are owned by this task; remove stale files when inputs disappear.
        try (Stream<Path> previous = Files.walk(output)) {
            for (Path file :
                    previous.filter(Files::isRegularFile)
                            .filter(path -> path.getFileName().toString().endsWith(".java"))
                            .toList()) {
                Files.delete(file);
            }
        }

        Path assets =
                getAssetsDirectory().getOrNull() == null
                        ? null
                        : getAssetsDirectory().get().getAsFile().toPath();
        if (assets == null || !Files.isDirectory(assets)) {
            getLogger()
                    .info("No assets directory at {}; skipping asset constant generation.", assets);
            return;
        }

        String modId = getModId().get();
        String packageName = getPackageName().get();
        Set<String> kinds = new HashSet<>();
        for (String kind : getKinds().get()) {
            kinds.add(kind.trim().toLowerCase(Locale.ROOT));
        }
        Path langDir = assets.resolve("lang");
        Path english = kinds.contains("lang") ? langDir.resolve("en_us.lang") : null;
        TreeMap<String, String> englishKeys =
                english != null && Files.isRegularFile(english)
                        ? readLang(english)
                        : new TreeMap<>();

        if (!englishKeys.isEmpty()) {
            NameRegistry names = new NameRegistry(getLogger());
            TreeMap<String, String> constants = new TreeMap<>();
            for (Map.Entry<String, String> entry : englishKeys.entrySet()) {
                constants.put(entry.getKey(), names.unique(entry.getKey(), "ModLang"));
            }
            write(output, "ModLang.java", langClass(packageName, englishKeys, constants));
            write(
                    output,
                    "ModLangClient.java",
                    langClientClass(packageName, englishKeys, constants));
        }
        checkTranslations(langDir, englishKeys);

        Path textures = kinds.contains("textures") ? assets.resolve("textures") : null;
        if (textures != null && Files.isDirectory(textures)) {
            TreeMap<String, TreeMap<String, String>> groups = new TreeMap<>();
            List<Path> files;
            try (Stream<Path> walk = Files.walk(textures)) {
                files =
                        walk.filter(Files::isRegularFile)
                                .filter(path -> path.getFileName().toString().endsWith(".png"))
                                .sorted()
                                .toList();
            }
            for (Path file : files) {
                Path relative = textures.relativize(file);
                String group = relative.getName(0).toString();
                String location = modId + ":textures/" + relative.toString().replace('\\', '/');
                // Keep the raw relative path as the map key. Folding it into a Java identifier here
                // would silently overwrite a/b.png with a_b.png before NameRegistry can warn.
                String key =
                        relative.getNameCount() > 1
                                ? relative.subpath(1, relative.getNameCount())
                                        .toString()
                                        .replace('\\', '/')
                                : relative.getFileName().toString();
                key = key.replaceFirst("\\.png$", "");
                groups.computeIfAbsent(group, ignored -> new TreeMap<>()).put(key, location);
            }
            if (!groups.isEmpty()) {
                write(output, "ModTextures.java", textureClass(packageName, groups, getLogger()));
            }
        }

        Path sounds = kinds.contains("sounds") ? assets.resolve("sounds.json") : null;
        if (sounds != null && Files.isRegularFile(sounds)) {
            Object parsed = new JsonSlurper().parse(sounds.toFile());
            if (!(parsed instanceof Map<?, ?> raw)) {
                throw new GradleException("Expected a JSON object at " + sounds);
            }
            TreeMap<String, String> entries = new TreeMap<>();
            for (Map.Entry<?, ?> entry : raw.entrySet()) {
                if (entry.getKey() instanceof String key) {
                    entries.put(key, modId + ":" + key);
                }
            }
            if (!entries.isEmpty()) {
                write(
                        output,
                        "ModSounds.java",
                        resourceClass(packageName, "ModSounds", entries, getLogger()));
            }
        }

        for (String[] spec : EXTRA_RESOURCES) {
            if (!kinds.contains(spec[0])) {
                continue;
            }
            Path directory = assets.resolve(spec[0]);
            if (!Files.isDirectory(directory)) {
                continue;
            }
            TreeMap<String, String> entries = new TreeMap<>();
            List<Path> files;
            try (Stream<Path> walk = Files.walk(directory)) {
                files =
                        walk.filter(Files::isRegularFile)
                                .filter(path -> path.getFileName().toString().endsWith(".json"))
                                .sorted()
                                .toList();
            }
            for (Path file : files) {
                String relative = directory.relativize(file).toString().replace('\\', '/');
                String name = relative.replaceFirst("\\.json$", "");
                entries.put(name, modId + ":" + name);
            }
            if (!entries.isEmpty()) {
                write(
                        output,
                        spec[1] + ".java",
                        resourceClass(packageName, spec[1], entries, getLogger()));
            }
        }
    }

    private void checkTranslations(Path langDir, TreeMap<String, String> english)
            throws IOException {
        String mode = getI18nMissingMode().getOrElse("warn").toLowerCase(Locale.ROOT);
        if ("off".equals(mode) || !Files.isDirectory(langDir) || english.isEmpty()) {
            return;
        }
        List<Path> files;
        try (Stream<Path> list = Files.list(langDir)) {
            files =
                    list.filter(Files::isRegularFile)
                            .filter(path -> path.getFileName().toString().endsWith(".lang"))
                            .sorted()
                            .toList();
        }
        List<String> findings = new ArrayList<>();
        for (Path file : files) {
            String name = file.getFileName().toString();
            if ("en_us.lang".equals(name)) {
                continue;
            }
            TreeSet<String> translated = new TreeSet<>(readLang(file).keySet());
            TreeSet<String> missing = new TreeSet<>(english.keySet());
            missing.removeAll(translated);
            if (!missing.isEmpty()) {
                findings.add(
                        name
                                + " is missing "
                                + missing.size()
                                + " key(s): "
                                + String.join(", ", missing));
            }
        }
        if (findings.isEmpty()) {
            return;
        }
        String message = "Untranslated language keys:\n  - " + String.join("\n  - ", findings);
        if ("error".equals(mode)) {
            throw new GradleException(message);
        }
        getLogger().warn(message);
    }

    /** Tracks generated identifiers and resolves collisions deterministically. */
    private static final class NameRegistry {
        private final Set<String> used = new LinkedHashSet<>();
        private final org.gradle.api.logging.Logger logger;

        private NameRegistry(org.gradle.api.logging.Logger logger) {
            this.logger = logger;
        }

        private String unique(String raw, String owner) {
            String base = constantName(raw);
            String candidate = base;
            int suffix = 2;
            while (!used.add(candidate)) {
                candidate = base + "_" + suffix++;
                if (logger != null) {
                    logger.warn(
                            "{}: duplicate constant name derived from '{}', using '{}'.",
                            owner,
                            raw,
                            candidate);
                }
            }
            return candidate;
        }
    }
}
