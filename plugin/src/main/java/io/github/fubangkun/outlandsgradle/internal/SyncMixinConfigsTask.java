package io.github.fubangkun.outlandsgradle.internal;

import groovy.json.JsonSlurper;
import java.io.File;
import java.io.IOException;
import java.io.InputStream;
import java.nio.charset.StandardCharsets;
import java.nio.file.Files;
import java.nio.file.Path;
import java.util.*;
import java.util.stream.Stream;
import org.gradle.api.DefaultTask;
import org.gradle.api.file.ConfigurableFileCollection;
import org.gradle.api.file.DirectoryProperty;
import org.gradle.api.provider.ListProperty;
import org.gradle.api.provider.Property;
import org.gradle.api.tasks.*;
import org.gradle.api.tasks.Optional;
import org.gradle.work.DisableCachingByDefault;
import org.objectweb.asm.*;

/**
 * Scans compiled classes with ASM for {@code @Mixin} annotations and generates or updates {@code
 * *.mixins.json} configurations.
 *
 * <p>When a config file does not exist under {@code src/main/resources}, it is generated into
 * {@link #getOutputDirectory()} using {@link #getMixinPackage()} and {@link #getMixinPlugin()}.
 * When a manual config file already exists under {@code src/main/resources}, it is updated in place
 * so custom fields are preserved without creating duplicate resource entries.
 */
@DisableCachingByDefault(
        because = "Generates and optionally updates Mixin configuration JSON files")
public abstract class SyncMixinConfigsTask extends DefaultTask {
    private static final String MIXIN_DESCRIPTOR = "Lorg/spongepowered/asm/mixin/Mixin;";
    private static final String SIDE_ONLY_DESCRIPTOR =
            "Lnet/minecraftforge/fml/relauncher/SideOnly;";

    private static DiscoveredMixin inspectClass(Path classFile) throws IOException {
        try (InputStream in = Files.newInputStream(classFile)) {
            ClassReader reader = new ClassReader(in);
            MixinClassScanner scanner = new MixinClassScanner();
            reader.accept(
                    scanner,
                    ClassReader.SKIP_CODE | ClassReader.SKIP_DEBUG | ClassReader.SKIP_FRAMES);
            if (!scanner.isMixin || scanner.className == null) {
                return null;
            }
            return new DiscoveredMixin(scanner.className, scanner.resolveSide());
        }
    }

    private static List<String> readStringList(Object value) {
        if (!(value instanceof List<?> list)) {
            return List.of();
        }
        List<String> result = new ArrayList<>(list.size());
        for (Object item : list) {
            if (item != null) {
                result.add(String.valueOf(item));
            }
        }
        return result;
    }

    private static String formatJsonObject(Map<String, Object> map, int indent) {
        if (map.isEmpty()) {
            return "{}";
        }
        StringBuilder sb = new StringBuilder("{\n");
        String pad = " ".repeat(indent + 2);
        int index = 0;
        for (Map.Entry<String, Object> entry : map.entrySet()) {
            if (index++ > 0) {
                sb.append(",\n");
            }
            sb.append(pad)
                    .append(quote(entry.getKey()))
                    .append(": ")
                    .append(formatJsonValue(entry.getValue(), indent + 2));
        }
        sb.append('\n').repeat(" ", indent).append('}');
        return sb.toString();
    }

    private static String formatJsonValue(Object value, int indent) {
        if (value == null) {
            return "null";
        }
        if (value instanceof Boolean || value instanceof Number) {
            return value.toString();
        }
        if (value instanceof Map<?, ?> map) {
            Map<String, Object> ordered = new LinkedHashMap<>();
            for (Map.Entry<?, ?> e : map.entrySet()) {
                ordered.put(String.valueOf(e.getKey()), e.getValue());
            }
            return formatJsonObject(ordered, indent);
        }
        if (value instanceof List<?> list) {
            if (list.isEmpty()) {
                return "[]";
            }
            StringBuilder sb = new StringBuilder("[\n");
            String pad = " ".repeat(indent + 2);
            for (int i = 0; i < list.size(); i++) {
                if (i > 0) {
                    sb.append(",\n");
                }
                sb.append(pad).append(formatJsonValue(list.get(i), indent + 2));
            }
            sb.append('\n').repeat(" ", indent).append(']');
            return sb.toString();
        }
        return quote(String.valueOf(value));
    }

    private static String quote(String s) {
        StringBuilder sb = new StringBuilder("\"");
        for (int i = 0; i < s.length(); i++) {
            char c = s.charAt(i);
            switch (c) {
                case '\\' -> sb.append("\\\\");
                case '"' -> sb.append("\\\"");
                case '\n' -> sb.append("\\n");
                case '\r' -> sb.append("\\r");
                case '\t' -> sb.append("\\t");
                default -> sb.append(c);
            }
        }
        return sb.append('"').toString();
    }

    @InputFiles
    @PathSensitive(PathSensitivity.RELATIVE)
    public abstract ConfigurableFileCollection getClassesDirs();

    @Input
    public abstract ListProperty<String> getConfigs();

    @Input
    public abstract Property<String> getMixinPackage();

    @Input
    @Optional
    public abstract Property<String> getMixinPlugin();

    @InputDirectory
    @PathSensitive(PathSensitivity.RELATIVE)
    public abstract DirectoryProperty getResourcesDirectory();

    @OutputDirectory
    public abstract DirectoryProperty getOutputDirectory();

    @TaskAction
    public void sync() throws IOException {
        Path resources = getResourcesDirectory().get().getAsFile().toPath();
        Path outputRoot = getOutputDirectory().get().getAsFile().toPath();
        List<ConfigEntry> entries = loadOrCreateConfigs(resources, outputRoot, getConfigs().get());
        if (entries.isEmpty()) {
            return;
        }

        List<DiscoveredMixin> discovered = scanClasses();
        // Match longest package first so nested mixin configs don't duplicate entries.
        entries.sort(
                Comparator.comparingInt((ConfigEntry e) -> e.mixinPackage.length()).reversed());

        for (DiscoveredMixin mixin : discovered) {
            for (ConfigEntry entry : entries) {
                String prefix = entry.mixinPackage + ".";
                if (mixin.className().startsWith(prefix)) {
                    String relativeName = mixin.className().substring(prefix.length());
                    switch (mixin.side()) {
                        case CLIENT -> entry.client.add(relativeName);
                        case SERVER -> entry.server.add(relativeName);
                        case COMMON -> entry.common.add(relativeName);
                    }
                    break;
                }
            }
        }

        for (ConfigEntry entry : entries) {
            Collections.sort(entry.common);
            Collections.sort(entry.client);
            Collections.sort(entry.server);

            List<String> existingCommon = readStringList(entry.json.get("mixins"));
            List<String> existingClient = readStringList(entry.json.get("client"));
            List<String> existingServer = readStringList(entry.json.get("server"));

            boolean listsMatch =
                    existingCommon.equals(entry.common)
                            && existingClient.equals(entry.client)
                            && existingServer.equals(entry.server);
            if (listsMatch && Files.isRegularFile(entry.outputFile)) {
                continue;
            }

            entry.json.put("client", entry.client);
            entry.json.put("mixins", entry.common);
            entry.json.put("server", entry.server);
            Files.createDirectories(entry.outputFile.getParent());
            Files.writeString(
                    entry.outputFile,
                    formatJsonObject(entry.json, 0) + "\n",
                    StandardCharsets.UTF_8);
            getLogger()
                    .lifecycle(
                            "Synced Mixin config: {} (client={}, mixins={}, server={})",
                            entry.outputFile.getFileName(),
                            entry.client.size(),
                            entry.common.size(),
                            entry.server.size());
        }
    }

    private List<ConfigEntry> loadOrCreateConfigs(
            Path resources, Path outputRoot, List<String> configs) {
        List<ConfigEntry> entries = new ArrayList<>();
        JsonSlurper slurper = new JsonSlurper();
        String defaultPackage = getMixinPackage().get().trim();
        String plugin = getMixinPlugin().getOrElse("").trim();

        for (String config : configs) {
            Path manualFile = resources.resolve(config);
            if (Files.isRegularFile(manualFile)) {
                Object parsed = slurper.parse(manualFile.toFile(), StandardCharsets.UTF_8.name());
                if (!(parsed instanceof Map<?, ?> rawMap)) {
                    continue;
                }
                Map<String, Object> json = new LinkedHashMap<>();
                for (Map.Entry<?, ?> e : rawMap.entrySet()) {
                    json.put(String.valueOf(e.getKey()), e.getValue());
                }
                Object pkg = json.get("package");
                if (pkg instanceof String mixinPackage && !mixinPackage.isBlank()) {
                    entries.add(new ConfigEntry(manualFile, mixinPackage.trim(), json));
                }
                continue;
            }

            Path generatedFile = outputRoot.resolve(config);
            Map<String, Object> json = new LinkedHashMap<>();
            json.put("required", true);
            json.put("package", defaultPackage);
            if (!plugin.isEmpty()) {
                json.put("plugin", plugin);
            }
            json.put("compatibilityLevel", "JAVA_25");
            json.put("target", "@env(DEFAULT)");
            json.put("client", List.of());
            json.put("mixins", List.of());
            json.put("server", List.of());
            json.put("setSourceFile", true);
            json.put("minVersion", "0.8.7");
            entries.add(new ConfigEntry(generatedFile, defaultPackage, json));
        }
        return entries;
    }

    private List<DiscoveredMixin> scanClasses() throws IOException {
        List<DiscoveredMixin> mixins = new ArrayList<>();
        for (File dir : getClassesDirs().getFiles()) {
            Path root = dir.toPath();
            if (!Files.isDirectory(root)) {
                continue;
            }
            List<Path> classFiles;
            try (Stream<Path> walk = Files.walk(root)) {
                classFiles =
                        walk.filter(p -> Files.isRegularFile(p) && p.toString().endsWith(".class"))
                                .toList();
            }
            for (Path classFile : classFiles) {
                DiscoveredMixin found = inspectClass(classFile);
                if (found != null) {
                    mixins.add(found);
                }
            }
        }
        return mixins;
    }

    private enum SideBucket {
        COMMON,
        CLIENT,
        SERVER
    }

    private record DiscoveredMixin(String className, SideBucket side) {}

    private static final class ConfigEntry {
        final Path outputFile;
        final String mixinPackage;
        final Map<String, Object> json;
        final List<String> common = new ArrayList<>();
        final List<String> client = new ArrayList<>();
        final List<String> server = new ArrayList<>();

        ConfigEntry(Path outputFile, String mixinPackage, Map<String, Object> json) {
            this.outputFile = outputFile;
            this.mixinPackage = mixinPackage;
            this.json = json;
        }
    }

    private static final class MixinClassScanner extends ClassVisitor {
        final List<String> targets = new ArrayList<>();
        String className;
        boolean isMixin;
        String explicitSide;

        MixinClassScanner() {
            super(Opcodes.ASM9);
        }

        @Override
        public void visit(
                int version,
                int access,
                String name,
                String signature,
                String superName,
                String[] interfaces) {
            this.className = name.replace('/', '.');
        }

        @Override
        public AnnotationVisitor visitAnnotation(String descriptor, boolean visible) {
            if (MIXIN_DESCRIPTOR.equals(descriptor)) {
                isMixin = true;
                return new AnnotationVisitor(Opcodes.ASM9) {
                    @Override
                    public AnnotationVisitor visitArray(String name) {
                        if ("value".equals(name) || "targets".equals(name)) {
                            return new AnnotationVisitor(Opcodes.ASM9) {
                                @Override
                                public void visit(String itemName, Object value) {
                                    if (value instanceof Type type) {
                                        targets.add(type.getInternalName());
                                    } else if (value instanceof String str) {
                                        targets.add(str.replace('.', '/'));
                                    }
                                }
                            };
                        }
                        return null;
                    }
                };
            }
            if (SIDE_ONLY_DESCRIPTOR.equals(descriptor)) {
                return new AnnotationVisitor(Opcodes.ASM9) {
                    @Override
                    public void visitEnum(String name, String desc, String value) {
                        if ("value".equals(name)) {
                            explicitSide = value;
                        }
                    }
                };
            }
            return null;
        }

        SideBucket resolveSide() {
            if ("CLIENT".equals(explicitSide)) {
                return SideBucket.CLIENT;
            }
            if ("SERVER".equals(explicitSide)) {
                return SideBucket.SERVER;
            }
            if (className != null) {
                if (className.contains(".mixin.client.") || className.endsWith(".client")) {
                    return SideBucket.CLIENT;
                }
                if (className.contains(".mixin.server.") || className.endsWith(".server")) {
                    return SideBucket.SERVER;
                }
            }
            if (!targets.isEmpty()) {
                boolean allClient =
                        targets.stream()
                                .allMatch(t ->
                                        t.startsWith("net/minecraft/client/")
                                                || t.startsWith("net/minecraftforge/client/"));
                if (allClient) {
                    return SideBucket.CLIENT;
                }
                boolean allServer =
                        targets.stream()
                                .allMatch(t -> t.startsWith("net/minecraft/server/dedicated/"));
                if (allServer) {
                    return SideBucket.SERVER;
                }
            }
            return SideBucket.COMMON;
        }
    }
}
