package io.github.fubangkun.outlandsgradle.internal;

import java.io.*;
import java.nio.charset.StandardCharsets;
import java.nio.file.Files;
import java.nio.file.Path;
import java.util.*;
import java.util.zip.ZipEntry;
import java.util.zip.ZipFile;
import org.objectweb.asm.ClassReader;
import org.objectweb.asm.tree.AnnotationNode;
import org.objectweb.asm.tree.ClassNode;
import org.objectweb.asm.tree.FieldNode;
import org.objectweb.asm.tree.MethodNode;

/**
 * Indexes the physical side of classes, methods and fields from annotated bytecode.
 *
 * <p>The index is built from the MCP-named game jar, remapped mod dependencies and the project's
 * own classes. Explicit {@code @SideOnly} / {@code @ClientOnly} / {@code @ServerOnly} annotations
 * win; package prefixes and the class hierarchy are used as fallbacks because {@code Minecraft}
 * itself is not annotated in 1.12.2.
 */
public final class SideSymbolIndex {
    private static final String SIDE_ONLY = "Lnet/minecraftforge/fml/relauncher/SideOnly;";
    private static final String CLIENT_ONLY = "Lio/github/fubangkun/outlandssugar/side/ClientOnly;";
    private static final String SERVER_ONLY = "Lio/github/fubangkun/outlandssugar/side/ServerOnly;";
    private static final String SUPPRESS =
            "Lio/github/fubangkun/outlandssugar/side/SuppressSideCheck;";
    private static final String EVENT_BUS_SUBSCRIBER =
            "Lnet/minecraftforge/fml/common/Mod$EventBusSubscriber;";

    private final Map<String, Side> classes = new HashMap<>();
    private final Map<String, Side> methods = new HashMap<>();
    private final Map<String, Side> fields = new HashMap<>();
    private final Map<String, String> superClasses = new HashMap<>();
    private final Map<String, List<String>> interfaces = new HashMap<>();
    private final Set<String> suppressedClasses = new HashSet<>();
    private final Set<String> suppressedMethods = new HashSet<>();
    private final Map<String, Side> resolvedClasses = new HashMap<>();

    static String methodKey(String owner, String name, String descriptor) {
        return owner + "." + name + descriptor;
    }

    static String fieldKey(String owner, String name) {
        return owner + "." + name;
    }

    static Side packageSide(String internalName) {
        if (internalName.startsWith("net/minecraft/client/")
                || internalName.startsWith("net/minecraftforge/client/")
                || internalName.startsWith("org/lwjgl/")
                || internalName.startsWith("com/mojang/blaze3d/")) {
            return Side.CLIENT;
        }
        if (internalName.startsWith("net/minecraft/server/dedicated/")) {
            return Side.SERVER;
        }
        return Side.COMMON;
    }

    /** Builds a fresh index from jars and class directories, or loads a matching cached index. */
    public static SideSymbolIndex loadOrBuild(
            List<File> inputs, File cache, org.gradle.api.logging.Logger logger)
            throws IOException {
        String fingerprint = fingerprint(inputs);
        if (cache.isFile()) {
            try (BufferedReader reader =
                    Files.newBufferedReader(cache.toPath(), StandardCharsets.UTF_8)) {
                String first = reader.readLine();
                if (fingerprint.equals(first)) {
                    SideSymbolIndex index = new SideSymbolIndex();
                    String line;
                    while ((line = reader.readLine()) != null) {
                        index.readEntry(line);
                    }
                    logger.info("Loaded cached side symbol index: {}", cache);
                    return index;
                }
            } catch (IOException ignored) {
                // Rebuild on a corrupt cache.
            }
        }
        SideSymbolIndex index = new SideSymbolIndex();
        for (File input : inputs) {
            if (input.isDirectory()) {
                index.scanDirectory(input.toPath());
            } else if (input.isFile() && input.getName().endsWith(".jar")) {
                index.scanJar(input);
            } else if (input.isFile() && input.getName().endsWith(".class")) {
                index.scanClass(Files.readAllBytes(input.toPath()));
            }
        }
        Path parent = cache.toPath().getParent();
        if (parent != null) {
            Files.createDirectories(parent);
        }
        try (BufferedWriter writer =
                Files.newBufferedWriter(cache.toPath(), StandardCharsets.UTF_8)) {
            writer.write(fingerprint);
            writer.newLine();
            for (Map.Entry<String, Side> entry : index.classes.entrySet()) {
                writer.write("C " + entry.getKey() + " " + entry.getValue() + "\n");
            }
            for (Map.Entry<String, Side> entry : index.methods.entrySet()) {
                writer.write("M " + entry.getKey() + " " + entry.getValue() + "\n");
            }
            for (Map.Entry<String, Side> entry : index.fields.entrySet()) {
                writer.write("F " + entry.getKey() + " " + entry.getValue() + "\n");
            }
            for (String name : index.suppressedClasses) {
                writer.write("X " + name + "\n");
            }
            for (String name : index.suppressedMethods) {
                writer.write("Y " + name + "\n");
            }
            for (Map.Entry<String, String> entry : index.superClasses.entrySet()) {
                writer.write("S " + entry.getKey() + " " + entry.getValue() + "\n");
            }
            for (Map.Entry<String, List<String>> entry : index.interfaces.entrySet()) {
                for (String itf : entry.getValue()) {
                    writer.write("I " + entry.getKey() + " " + itf + "\n");
                }
            }
        }
        logger.info(
                "Built side symbol index with {} class, {} method and {} field entries",
                index.classes.size(),
                index.methods.size(),
                index.fields.size());
        return index;
    }

    private static String fingerprint(List<File> inputs) {
        StringBuilder builder = new StringBuilder();
        for (File input : inputs) {
            builder.append(input.getAbsolutePath()).append(':');
            if (input.isDirectory()) {
                try (var stream = Files.walk(input.toPath())) {
                    stream.filter(Files::isRegularFile)
                            .sorted()
                            .forEach(path -> {
                                try {
                                    builder.append(path)
                                            .append(':')
                                            .append(Files.getLastModifiedTime(path).toMillis())
                                            .append(':')
                                            .append(Files.size(path))
                                            .append(';');
                                } catch (IOException ignored) {
                                    // A disappearing class file invalidates the cache by omission.
                                }
                            });
                } catch (IOException ignored) {
                    builder.append(input.lastModified()).append(':').append(-1).append(';');
                }
            } else {
                builder.append(input.lastModified()).append(':').append(input.length()).append(';');
            }
        }
        return Integer.toHexString(builder.toString().hashCode());
    }

    static Side annotationSide(List<AnnotationNode> visible, List<AnnotationNode> invisible) {
        Side side = sideOnly(visible);
        return side != null ? side : sideOnly(invisible);
    }

    private static Side sideOnly(List<AnnotationNode> annotations) {
        if (annotations == null) {
            return null;
        }
        for (AnnotationNode annotation : annotations) {
            if (SIDE_ONLY.equals(annotation.desc) && annotation.values != null) {
                for (int i = 0; i + 1 < annotation.values.size(); i += 2) {
                    if ("value".equals(annotation.values.get(i))
                            && annotation.values.get(i + 1) instanceof String[] value
                            && value.length == 2) {
                        return "CLIENT".equals(value[1])
                                ? Side.CLIENT
                                : "SERVER".equals(value[1]) ? Side.SERVER : null;
                    }
                }
            }
            if (CLIENT_ONLY.equals(annotation.desc)) {
                return Side.CLIENT;
            }
            if (SERVER_ONLY.equals(annotation.desc)) {
                return Side.SERVER;
            }
            if (EVENT_BUS_SUBSCRIBER.equals(annotation.desc) && annotation.values != null) {
                Side subscriberSide = eventBusSide(annotation.values);
                if (subscriberSide != null) {
                    return subscriberSide;
                }
            }
        }
        return null;
    }

    private static Side eventBusSide(List<Object> values) {
        boolean hasClient = false;
        boolean hasServer = false;
        for (int i = 0; i + 1 < values.size(); i += 2) {
            if (!"value".equals(values.get(i))) {
                continue;
            }
            Object value = values.get(i + 1);
            if (value instanceof String[] enumValue && enumValue.length == 2) {
                hasClient |= "CLIENT".equals(enumValue[1]);
                hasServer |= "SERVER".equals(enumValue[1]);
            } else if (value instanceof List<?> sides) {
                for (Object item : sides) {
                    if (item instanceof String[] enumValue && enumValue.length == 2) {
                        hasClient |= "CLIENT".equals(enumValue[1]);
                        hasServer |= "SERVER".equals(enumValue[1]);
                    }
                }
            } else if (value instanceof String side) {
                hasClient |= "CLIENT".equals(side);
                hasServer |= "SERVER".equals(side);
            }
        }
        // A subscriber registered for both sides is common code, not a client-only class.
        if (hasClient && !hasServer) {
            return Side.CLIENT;
        }
        if (hasServer && !hasClient) {
            return Side.SERVER;
        }
        return null;
    }

    private static boolean hasAnnotation(
            List<AnnotationNode> visible, List<AnnotationNode> invisible, String descriptor) {
        return contains(visible, descriptor) || contains(invisible, descriptor);
    }

    private static boolean contains(List<AnnotationNode> annotations, String descriptor) {
        if (annotations == null) {
            return false;
        }
        for (AnnotationNode annotation : annotations) {
            if (descriptor.equals(annotation.desc)) {
                return true;
            }
        }
        return false;
    }

    /** Package name of a class, used for the generated package side convention. */
    public static Side declaredPackageSide(String internalName) {
        Side explicit = packageSide(internalName);
        if (explicit != Side.COMMON) {
            return explicit;
        }
        int slash = internalName.lastIndexOf('/');
        String pkg = slash < 0 ? "" : internalName.substring(0, slash).replace('/', '.');
        if (pkg.contains(".client") || pkg.endsWith("client")) {
            return Side.CLIENT;
        }
        if (pkg.contains(".server") || pkg.endsWith("server")) {
            return Side.SERVER;
        }
        return Side.COMMON;
    }

    public Side sideOfClass(String internalName) {
        Side cached = resolvedClasses.get(internalName);
        if (cached != null) {
            return cached;
        }
        return resolveClass(internalName, new HashSet<>());
    }

    private Side resolveClass(String internalName, Set<String> visiting) {
        Side explicit = classes.get(internalName);
        if (explicit != null) {
            resolvedClasses.put(internalName, explicit);
            return explicit;
        }
        if (!visiting.add(internalName)) {
            return Side.COMMON;
        }
        String superName = superClasses.get(internalName);
        if (superName != null) {
            Side fromSuper = resolveClass(superName, visiting);
            if (fromSuper != Side.COMMON) {
                resolvedClasses.put(internalName, fromSuper);
                visiting.remove(internalName);
                return fromSuper;
            }
        }
        for (String itf : interfaces.getOrDefault(internalName, List.of())) {
            Side fromInterface = resolveClass(itf, visiting);
            if (fromInterface != Side.COMMON) {
                resolvedClasses.put(internalName, fromInterface);
                visiting.remove(internalName);
                return fromInterface;
            }
        }
        visiting.remove(internalName);
        Side fallback = packageSide(internalName);
        resolvedClasses.put(internalName, fallback);
        return fallback;
    }

    public Side sideOfMethod(String owner, String name, String descriptor) {
        Side explicit = methods.get(methodKey(owner, name, descriptor));
        return explicit != null ? explicit : sideOfClass(owner);
    }

    public Side sideOfField(String owner, String name) {
        Side explicit = fields.get(fieldKey(owner, name));
        return explicit != null ? explicit : sideOfClass(owner);
    }

    public boolean isSuppressedClass(String internalName) {
        return suppressedClasses.contains(internalName);
    }

    public boolean isSuppressedMethod(String owner, String name, String descriptor) {
        return suppressedMethods.contains(methodKey(owner, name, descriptor));
    }

    private void readEntry(String line) {
        String[] parts = line.split(" ", 3);
        if (parts.length < 2) {
            return;
        }
        switch (parts[0]) {
            case "C" -> classes.put(parts[1], Side.valueOf(parts[2]));
            case "M" -> methods.put(parts[1], Side.valueOf(parts[2]));
            case "F" -> fields.put(parts[1], Side.valueOf(parts[2]));
            case "X" -> suppressedClasses.add(parts[1]);
            case "Y" -> suppressedMethods.add(parts[1]);
            case "S" -> superClasses.put(parts[1], parts[2]);
            case "I" ->
                    interfaces
                            .computeIfAbsent(parts[1], ignored -> new ArrayList<>())
                            .add(parts[2]);
            default -> {
                // ignore
            }
        }
    }

    private void scanJar(File jar) throws IOException {
        try (ZipFile zip = new ZipFile(jar)) {
            Enumeration<? extends ZipEntry> entries = zip.entries();
            while (entries.hasMoreElements()) {
                ZipEntry entry = entries.nextElement();
                if (entry.isDirectory() || !entry.getName().endsWith(".class")) {
                    continue;
                }
                try (InputStream in = zip.getInputStream(entry)) {
                    scanClass(in.readAllBytes());
                }
            }
        }
    }

    private void scanDirectory(Path root) throws IOException {
        try (var stream = Files.walk(root)) {
            for (Path path : (Iterable<Path>) stream.filter(Files::isRegularFile)::iterator) {
                if (path.toString().endsWith(".class")) {
                    scanClass(Files.readAllBytes(path));
                }
            }
        }
    }

    private void scanClass(byte[] bytes) {
        ClassNode node = new ClassNode();
        try {
            new ClassReader(bytes)
                    .accept(
                            node,
                            ClassReader.SKIP_CODE
                                    | ClassReader.SKIP_DEBUG
                                    | ClassReader.SKIP_FRAMES);
        } catch (RuntimeException ignored) {
            return;
        }
        String name = node.name;
        if (name == null) {
            return;
        }
        Side classSide = annotationSide(node.visibleAnnotations, node.invisibleAnnotations);
        if (classSide != null) {
            classes.put(name, classSide);
        }
        if (hasAnnotation(node.visibleAnnotations, node.invisibleAnnotations, SUPPRESS)) {
            suppressedClasses.add(name);
        }
        if (node.superName != null) {
            superClasses.put(name, node.superName);
        }
        if (node.interfaces != null && !node.interfaces.isEmpty()) {
            interfaces.put(name, new ArrayList<>(node.interfaces));
        }
        for (FieldNode field : node.fields) {
            Side side = annotationSide(field.visibleAnnotations, field.invisibleAnnotations);
            if (side != null) {
                fields.put(fieldKey(name, field.name), side);
            }
        }
        for (MethodNode method : node.methods) {
            Side side = annotationSide(method.visibleAnnotations, method.invisibleAnnotations);
            if (side != null) {
                methods.put(methodKey(name, method.name, method.desc), side);
            }
            if (hasAnnotation(method.visibleAnnotations, method.invisibleAnnotations, SUPPRESS)) {
                suppressedMethods.add(methodKey(name, method.name, method.desc));
            }
        }
    }
}
