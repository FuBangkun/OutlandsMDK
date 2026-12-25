package io.github.fubangkun.outlandsgradle.internal;

import java.io.IOException;
import java.nio.charset.StandardCharsets;
import java.nio.file.Files;
import java.nio.file.Path;
import java.nio.file.StandardCopyOption;
import java.util.ArrayList;
import java.util.List;
import java.util.Locale;
import java.util.regex.Matcher;
import java.util.regex.Pattern;
import java.util.stream.Stream;
import javax.lang.model.SourceVersion;
import org.gradle.api.DefaultTask;
import org.gradle.api.GradleException;
import org.gradle.api.file.DirectoryProperty;
import org.gradle.api.provider.Property;
import org.gradle.api.tasks.Input;
import org.gradle.api.tasks.Internal;
import org.gradle.api.tasks.Optional;
import org.gradle.api.tasks.TaskAction;
import org.gradle.api.tasks.options.Option;
import org.gradle.work.DisableCachingByDefault;

/**
 * One-click template initialization task: updates {@code gradle.properties}, renames template
 * resource files, moves example Java sources to the target package, and rewrites package/class
 * references.
 */
@DisableCachingByDefault(because = "Rewrites project template files in place")
public abstract class InitModTask extends DefaultTask {
    private static final String TEMPLATE_PACKAGE = "com.example.modid";
    private static final String TEMPLATE_ROOT_PACKAGE = "com.example";
    private static final String TEMPLATE_MOD_ID = "modid";
    private static final String TEMPLATE_MOD_NAME = "Mod Name";
    private static final String TEMPLATE_MOD_CLASS = "ExampleMod";
    private static final Pattern MOD_ID_PATTERN = Pattern.compile("^[a-z][a-z0-9_-]{1,63}$");
    private static final Pattern EXAMPLE_MOD_REF = Pattern.compile("\\bExampleMod\\b");

    private static void validateInputs(String modId, String modName, String rootPackage) {
        List<String> errors = new ArrayList<>();
        if (modId == null || modId.isBlank() || TEMPLATE_MOD_ID.equalsIgnoreCase(modId)) {
            errors.add("mod_id must be set and cannot be 'modid'");
        } else if (!MOD_ID_PATTERN.matcher(modId).matches()) {
            errors.add("mod_id '" + modId + "' must match " + MOD_ID_PATTERN.pattern());
        }

        if (modName == null || modName.isBlank() || TEMPLATE_MOD_NAME.equalsIgnoreCase(modName)) {
            errors.add("mod_name must be set and cannot be 'Mod Name'");
        }

        if (rootPackage == null
                || rootPackage.isBlank()
                || TEMPLATE_ROOT_PACKAGE.equalsIgnoreCase(rootPackage)) {
            errors.add("root_package must be set and cannot be 'com.example'");
        } else if (!SourceVersion.isName(rootPackage)) {
            errors.add("root_package '" + rootPackage + "' is not a valid Java package name");
        }

        if (!errors.isEmpty()) {
            throw new GradleException(
                    "Cannot initialize mod:\n  - "
                            + String.join("\n  - ", errors)
                            + "\nUsage:\n  ./gradlew initMod --mod-id=mymod --mod-name=\"My Mod\" --root-package=com.author");
        }
    }

    private static String resolveValue(String explicit, String fromProperties) {
        if (explicit != null && !explicit.isBlank()) {
            return explicit.trim();
        }
        return fromProperties == null ? null : fromProperties.trim();
    }

    private static String readProperty(List<String> lines, String key) {
        for (String line : lines) {
            String trimmed = line.trim();
            if (trimmed.isEmpty() || trimmed.startsWith("#") || trimmed.startsWith("!")) {
                continue;
            }
            int eq = trimmed.indexOf('=');
            if (eq > 0 && trimmed.substring(0, eq).trim().equals(key)) {
                return trimmed.substring(eq + 1).trim();
            }
        }
        return null;
    }

    private static void updateGradleProperties(
            Path propertiesPath,
            List<String> lines,
            String rootPackage,
            String modId,
            String modName,
            String modVersion,
            String targetPackage,
            boolean preview,
            List<String> actions)
            throws IOException {
        if (lines.isEmpty()) {
            return;
        }
        List<String> updated = new ArrayList<>(lines.size());
        boolean changed = false;
        for (String line : lines) {
            String replacement = line;
            String trimmed = line.trim();
            if (!trimmed.startsWith("#") && !trimmed.startsWith("!")) {
                int eq = line.indexOf('=');
                if (eq > 0) {
                    String key = line.substring(0, eq).trim();
                    String value = line.substring(eq + 1).trim();
                    switch (key) {
                        case "root_package" -> replacement = "root_package = " + rootPackage;
                        case "mod_id" -> replacement = "mod_id = " + modId;
                        case "mod_name" -> replacement = "mod_name = " + modName;
                        case "mod_version" -> {
                            if (modVersion != null && !modVersion.isBlank()) {
                                replacement = "mod_version = " + modVersion.trim();
                            }
                        }
                        case "coremod_plugin_class_name", "mixin_plugin", "mixin_package" -> {
                            if (value.startsWith(TEMPLATE_PACKAGE + ".")) {
                                replacement =
                                        key
                                                + " = "
                                                + targetPackage
                                                + value.substring(TEMPLATE_PACKAGE.length());
                            }
                        }
                        default -> {}
                    }
                }
            }
            if (!replacement.equals(line)) {
                changed = true;
            }
            updated.add(replacement);
        }
        if (changed) {
            actions.add(
                    "Update gradle.properties (mod_id="
                            + modId
                            + ", mod_name="
                            + modName
                            + ", root_package="
                            + rootPackage
                            + ")");
            if (!preview) {
                Files.write(propertiesPath, updated, StandardCharsets.UTF_8);
            }
        }
    }

    private static void renameResourceIfPresent(
            Path source,
            Path target,
            String replaceFrom,
            String replaceTo,
            boolean preview,
            List<String> actions)
            throws IOException {
        if (!Files.isRegularFile(source)) {
            return;
        }
        if (!source.equals(target) && Files.exists(target)) {
            throw new GradleException("Target resource already exists: " + target);
        }
        if (!source.equals(target)) {
            actions.add("Rename " + source.getFileName() + " -> " + target.getFileName());
        }
        if (replaceFrom != null) {
            String content = Files.readString(source, StandardCharsets.UTF_8);
            String updated = content.replace(replaceFrom, replaceTo);
            if (!updated.equals(content)) {
                actions.add("Rewrite package references in " + target.getFileName());
            }
            if (!preview) {
                Files.writeString(source, updated, StandardCharsets.UTF_8);
            }
        }
        if (!preview && !source.equals(target)) {
            Files.move(source, target, StandardCopyOption.REPLACE_EXISTING);
        }
    }

    private static void migrateSourceRoot(
            Path sourceRoot,
            String targetPackage,
            String modClass,
            boolean preview,
            List<String> actions)
            throws IOException {
        Path oldPackageDir = sourceRoot.resolve(TEMPLATE_PACKAGE.replace('.', '/'));
        if (!Files.isDirectory(oldPackageDir)) {
            return;
        }
        Path newPackageDir = sourceRoot.resolve(targetPackage.replace('.', '/'));
        List<Path> files;
        try (Stream<Path> walk = Files.walk(oldPackageDir)) {
            files = walk.filter(Files::isRegularFile).toList();
        }
        for (Path sourceFile : files) {
            Path relative = oldPackageDir.relativize(sourceFile);
            Path targetFile = newPackageDir.resolve(relative);
            if (relative.toString().equals(TEMPLATE_MOD_CLASS + ".java")
                    && !TEMPLATE_MOD_CLASS.equals(modClass)) {
                targetFile = newPackageDir.resolve(modClass + ".java");
            }
            if (!sourceFile.equals(targetFile) && Files.exists(targetFile)) {
                throw new GradleException("Target source file already exists: " + targetFile);
            }
            String content = Files.readString(sourceFile, StandardCharsets.UTF_8);
            String updated = content.replace(TEMPLATE_PACKAGE, targetPackage);
            if (!TEMPLATE_MOD_CLASS.equals(modClass)) {
                updated =
                        EXAMPLE_MOD_REF
                                .matcher(updated)
                                .replaceAll(Matcher.quoteReplacement(modClass));
            }
            actions.add(
                    "Move "
                            + sourceRoot.relativize(sourceFile)
                            + " -> "
                            + sourceRoot.relativize(targetFile));
            if (!preview) {
                Files.createDirectories(targetFile.getParent());
                Files.writeString(targetFile, updated, StandardCharsets.UTF_8);
                if (!sourceFile.equals(targetFile)) {
                    Files.delete(sourceFile);
                }
            }
        }
        if (!preview && !oldPackageDir.equals(newPackageDir)) {
            pruneEmptyParents(oldPackageDir, sourceRoot);
        }
    }

    private static void pruneEmptyParents(Path directory, Path stopAt) throws IOException {
        Path current = directory;
        while (current != null && !current.equals(stopAt) && Files.isDirectory(current)) {
            try (Stream<Path> entries = Files.list(current)) {
                if (entries.findAny().isPresent()) {
                    break;
                }
            }
            Files.deleteIfExists(current);
            current = current.getParent();
        }
    }

    private static String toPascalCase(String modId) {
        StringBuilder result = new StringBuilder();
        for (String part : modId.split("[-_]+")) {
            if (part.isEmpty()) {
                continue;
            }
            result.append(Character.toUpperCase(part.charAt(0)));
            if (part.length() > 1) {
                result.append(part.substring(1).toLowerCase(Locale.ROOT));
            }
        }
        return result.isEmpty() ? TEMPLATE_MOD_CLASS : result.toString();
    }

    @Input
    @Optional
    @Option(option = "mod-id", description = "Target mod_id (lowercase, e.g. mymod)")
    public abstract Property<String> getModId();

    @Input
    @Optional
    @Option(option = "mod-name", description = "Target mod_name (e.g. \"My Mod\")")
    public abstract Property<String> getModName();

    @Input
    @Optional
    @Option(option = "root-package", description = "Target root_package (e.g. com.author)")
    public abstract Property<String> getRootPackage();

    @Input
    @Optional
    @Option(option = "mod-version", description = "Target mod_version (e.g. 1.0.0)")
    public abstract Property<String> getModVersion();

    @Input
    @Optional
    @Option(
            option = "mod-class",
            description = "Main @Mod class name (defaults to PascalCase of mod_id)")
    public abstract Property<String> getModClass();

    @Input
    @Option(option = "preview", description = "Preview planned changes without modifying files")
    public abstract Property<Boolean> getPreview();

    @Internal
    public abstract DirectoryProperty getProjectDirectory();

    @TaskAction
    public void initialize() throws IOException {
        Path root = getProjectDirectory().get().getAsFile().toPath();
        Path propertiesPath = root.resolve("gradle.properties");
        List<String> propertiesLines =
                Files.isRegularFile(propertiesPath)
                        ? Files.readAllLines(propertiesPath, StandardCharsets.UTF_8)
                        : List.of();

        String modId =
                resolveValue(getModId().getOrNull(), readProperty(propertiesLines, "mod_id"));
        String modName =
                resolveValue(getModName().getOrNull(), readProperty(propertiesLines, "mod_name"));
        String rootPackage =
                resolveValue(
                        getRootPackage().getOrNull(),
                        readProperty(propertiesLines, "root_package"));
        String modVersion = getModVersion().getOrNull();
        boolean preview = getPreview().getOrElse(false);

        validateInputs(modId, modName, rootPackage);

        String packageSegment = modId.replace('-', '_');
        String targetPackage = rootPackage + "." + packageSegment;
        if (!SourceVersion.isName(targetPackage)) {
            throw new GradleException(
                    "Derived Java package '"
                            + targetPackage
                            + "' is not a valid Java package name.");
        }

        String modClass = getModClass().getOrNull();
        if (modClass == null || modClass.isBlank()) {
            modClass = toPascalCase(modId);
        } else {
            modClass = modClass.trim();
        }
        if (!SourceVersion.isIdentifier(modClass) || SourceVersion.isKeyword(modClass)) {
            throw new GradleException("Invalid mod class name '" + modClass + "'.");
        }

        List<String> actions = new ArrayList<>();

        updateGradleProperties(
                propertiesPath,
                propertiesLines,
                rootPackage,
                modId,
                modName,
                modVersion,
                targetPackage,
                preview,
                actions);

        Path resourcesDir = root.resolve("src/main/resources");
        renameResourceIfPresent(
                resourcesDir.resolve(TEMPLATE_MOD_ID + "_at.cfg"),
                resourcesDir.resolve(modId + "_at.cfg"),
                null,
                targetPackage,
                preview,
                actions);
        renameResourceIfPresent(
                resourcesDir.resolve(TEMPLATE_MOD_ID + ".mixins.json"),
                resourcesDir.resolve(modId + ".mixins.json"),
                TEMPLATE_PACKAGE,
                targetPackage,
                preview,
                actions);

        migrateSourceRoot(root.resolve("src/main/java"), targetPackage, modClass, preview, actions);
        migrateSourceRoot(
                root.resolve("src/main/java-templates"), targetPackage, modClass, preview, actions);
        migrateSourceRoot(root.resolve("src/test/java"), targetPackage, modClass, preview, actions);

        if (actions.isEmpty()) {
            getLogger().lifecycle("initMod: nothing to change.");
            return;
        }

        getLogger()
                .lifecycle(
                        preview
                                ? "initMod preview ({} action(s)):"
                                : "initMod completed ({} action(s)):",
                        actions.size());
        for (String action : actions) {
            getLogger().lifecycle("  - {}", action);
        }
        if (!preview) {
            getLogger()
                    .lifecycle(
                            "Next: run `./gradlew outlandsDoctor` and `./gradlew build` to verify.");
        }
    }
}
