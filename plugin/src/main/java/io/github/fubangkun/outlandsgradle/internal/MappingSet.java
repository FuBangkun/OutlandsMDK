package io.github.fubangkun.outlandsgradle.internal;

import java.io.*;
import java.nio.charset.StandardCharsets;
import java.nio.file.Files;
import java.nio.file.Path;
import java.util.*;
import java.util.zip.ZipEntry;
import java.util.zip.ZipFile;
import org.objectweb.asm.ClassReader;
import org.objectweb.asm.ClassVisitor;
import org.objectweb.asm.Opcodes;
import org.objectweb.asm.tree.ClassNode;
import org.objectweb.asm.tree.FieldNode;
import org.objectweb.asm.tree.MethodNode;

/**
 * SRG -> MCP (and the reverse) member mappings for Outlands' SRG-named game jar.
 *
 * <p>Class names are identical in both namespaces for 1.12.2, so only methods and fields need
 * remapping. The SRG member names in the game jar and the CSV files shipped by {@code mcp_stable}
 * are enough to build a complete mapping without NFRT or any other tool.
 *
 * <p>MCP names are not unique: the same name is used by unrelated classes, and for methods that
 * implement a JDK interface. A member is therefore only renamed when its owner inherits it from a
 * game class. The hierarchy of the game classes comes from the game jar; the hierarchy of the
 * classes being remapped has to be registered with {@link #registerHierarchy(InputStream)}, and
 * anything between the two (a library class extending a game class) is looked up on the hierarchy
 * classpath.
 */
public final class MappingSet {
    private final Set<String> classes = new HashSet<>();
    private final Map<String, List<Member>> methodsByOwner = new LinkedHashMap<>();
    private final Map<String, List<Member>> fieldsByOwner = new LinkedHashMap<>();
    private final Map<String, String> superClass = new HashMap<>();
    private final Map<String, List<String>> interfaces = new HashMap<>();
    private final Map<String, String> otherSuperClass = new HashMap<>();
    private final Map<String, List<String>> otherInterfaces = new HashMap<>();
    private final Set<String> knownClasses = new HashSet<>();
    private final Set<String> missingClasses = new HashSet<>();
    private final Map<String, String> srgToMcp = new HashMap<>();
    private final Map<String, String> reverseMethodCache = new HashMap<>();
    private final Map<String, String> reverseFieldCache = new HashMap<>();
    private List<Path> hierarchyClasspath = List.of();
    private Map<String, Path> hierarchyIndex;

    public static MappingSet load(Path srgJar, Path mcpZip) throws IOException {
        MappingSet result = new MappingSet();
        result.readCsv(mcpZip, "methods.csv");
        result.readCsv(mcpZip, "fields.csv");
        result.scanJar(srgJar);
        return result;
    }

    private static InputStream openClass(Path container, String owner) throws IOException {
        Path classFile = container.resolve(owner + ".class");
        if (Files.isDirectory(container)) {
            return Files.newInputStream(classFile);
        }
        ZipFile zip = new ZipFile(container.toFile());
        ZipEntry entry = zip.getEntry(owner + ".class");
        if (entry == null) {
            zip.close();
            throw new IOException("Missing " + owner + " in " + container);
        }
        InputStream in = zip.getInputStream(entry);
        return new FilterInputStream(in) {
            @Override
            public void close() throws IOException {
                super.close();
                zip.close();
            }
        };
    }

    private void readCsv(Path mcpZip, String entryName) throws IOException {
        try (ZipFile zip = new ZipFile(mcpZip.toFile())) {
            ZipEntry entry = zip.getEntry(entryName);
            if (entry == null) {
                throw new IOException("Missing " + entryName + " in " + mcpZip);
            }
            try (BufferedReader reader =
                    new BufferedReader(
                            new InputStreamReader(
                                    zip.getInputStream(entry), StandardCharsets.UTF_8))) {
                String line;
                boolean header = true;
                while ((line = reader.readLine()) != null) {
                    if (header) {
                        header = false;
                        continue;
                    }
                    if (line.isBlank()) {
                        continue;
                    }
                    String[] parts = line.split(",", 3);
                    if (parts.length < 2 || parts[0].isBlank() || parts[1].isBlank()) {
                        continue;
                    }
                    srgToMcp.put(parts[0].trim(), parts[1].trim());
                }
            }
        }
    }

    private void scanJar(Path srgJar) throws IOException {
        try (ZipFile zip = new ZipFile(srgJar.toFile())) {
            var entries = zip.entries();
            while (entries.hasMoreElements()) {
                ZipEntry entry = entries.nextElement();
                if (entry.isDirectory()
                        || !entry.getName().endsWith(".class")
                        || entry.getName().startsWith("META-INF/")) {
                    continue;
                }
                try (InputStream in = zip.getInputStream(entry)) {
                    ClassNode node = new ClassNode();
                    new ClassReader(in)
                            .accept(
                                    node,
                                    ClassReader.SKIP_CODE
                                            | ClassReader.SKIP_DEBUG
                                            | ClassReader.SKIP_FRAMES);
                    classes.add(node.name);
                    knownClasses.add(node.name);
                    if (node.superName != null) {
                        superClass.put(node.name, node.superName);
                    }
                    if (node.interfaces != null && !node.interfaces.isEmpty()) {
                        interfaces.put(node.name, new ArrayList<>(node.interfaces));
                    }
                    for (MethodNode method : node.methods) {
                        String mcp = srgToMcp.get(method.name);
                        if (mcp != null) {
                            methodsByOwner
                                    .computeIfAbsent(node.name, ignored -> new ArrayList<>())
                                    .add(new Member(method.name, mcp, method.desc));
                        }
                    }
                    for (FieldNode field : node.fields) {
                        String mcp = srgToMcp.get(field.name);
                        if (mcp != null) {
                            fieldsByOwner
                                    .computeIfAbsent(node.name, ignored -> new ArrayList<>())
                                    .add(new Member(field.name, mcp, field.desc));
                        }
                    }
                } catch (RuntimeException ignored) {
                    // Not every class in the release jar is a readable class file; skip those.
                }
            }
        }
    }

    /**
     * Jars and directories that may hold a superclass sitting between a remapped class and a game
     * class. A class that is found neither there nor in the game jar ends the search: none of the
     * JDK's members are mapped.
     */
    public void setHierarchyClasspath(List<Path> classpath) {
        this.hierarchyClasspath = new ArrayList<>(classpath);
    }

    /**
     * Records the superclass and interfaces of a class outside the game jar, without reading its
     * code. Remapped classes have to be registered this way before their members are mapped.
     */
    public void registerHierarchy(InputStream classFile) throws IOException {
        new ClassReader(classFile)
                .accept(
                        new ClassVisitor(Opcodes.ASM9) {
                            @Override
                            public void visit(
                                    int version,
                                    int access,
                                    String name,
                                    String signature,
                                    String superName,
                                    String[] classInterfaces) {
                                registerHierarchy(
                                        name,
                                        superName,
                                        classInterfaces == null
                                                ? List.of()
                                                : List.of(classInterfaces));
                            }
                        },
                        ClassReader.SKIP_CODE | ClassReader.SKIP_DEBUG | ClassReader.SKIP_FRAMES);
    }

    private void registerHierarchy(String name, String superName, List<String> classInterfaces) {
        if (name == null || !knownClasses.add(name)) {
            return;
        }
        if (superName != null) {
            otherSuperClass.put(name, superName);
        }
        if (!classInterfaces.isEmpty()) {
            otherInterfaces.put(name, new ArrayList<>(classInterfaces));
        }
    }

    public String toMcpName(String srgName) {
        return srgToMcp.get(srgName);
    }

    public String mapMethodToSrg(String owner, String name, String descriptor) {
        String key = owner + '.' + name + descriptor;
        String cached = reverseMethodCache.get(key);
        if (cached != null) {
            return cached;
        }
        String mapped = findInHierarchy(owner, name, descriptor, methodsByOwner, new HashSet<>());
        if (mapped == null) {
            mapped = name;
        }
        reverseMethodCache.put(key, mapped);
        return mapped;
    }

    public String mapFieldToSrg(String owner, String name, String descriptor) {
        String key = owner + '.' + name + descriptor;
        String cached = reverseFieldCache.get(key);
        if (cached != null) {
            return cached;
        }
        String mapped = findInHierarchy(owner, name, descriptor, fieldsByOwner, new HashSet<>());
        if (mapped == null) {
            mapped = name;
        }
        reverseFieldCache.put(key, mapped);
        return mapped;
    }

    private String findInHierarchy(
            String owner,
            String mcpName,
            String descriptor,
            Map<String, List<Member>> members,
            Set<String> visited) {
        if (owner == null || !visited.add(owner)) {
            return null;
        }
        for (Member member : members.getOrDefault(owner, List.of())) {
            if (member.mcpName().equals(mcpName)
                    && (descriptor == null || member.descriptor().equals(descriptor))) {
                return member.srgName();
            }
        }
        boolean gameClass = classes.contains(owner);
        if (!gameClass) {
            resolveHierarchy(owner);
        }
        String superName = gameClass ? superClass.get(owner) : otherSuperClass.get(owner);
        String fromSuper = findInHierarchy(superName, mcpName, descriptor, members, visited);
        if (fromSuper != null) {
            return fromSuper;
        }
        List<String> ownerInterfaces =
                gameClass ? interfaces.get(owner) : otherInterfaces.get(owner);
        for (String itf : ownerInterfaces == null ? List.<String>of() : ownerInterfaces) {
            String fromInterface = findInHierarchy(itf, mcpName, descriptor, members, visited);
            if (fromInterface != null) {
                return fromInterface;
            }
        }
        return null;
    }

    /**
     * Reads the hierarchy of a class that is neither in the game jar nor registered yet, and of
     * everything it inherits from, until a known class or the end of the hierarchy is reached.
     */
    private void resolveHierarchy(String owner) {
        if (owner == null || knownClasses.contains(owner) || missingClasses.contains(owner)) {
            return;
        }
        // The JDK is not on the classpath; its members are never mapped, so the search ends here.
        if (owner.startsWith("java/") || owner.startsWith("jdk/") || owner.startsWith("sun/")) {
            missingClasses.add(owner);
            return;
        }
        try {
            Path container = classContainer(owner);
            if (container == null) {
                missingClasses.add(owner);
                return;
            }
            try (InputStream in = openClass(container, owner)) {
                registerHierarchy(in);
            }
            resolveHierarchy(otherSuperClass.get(owner));
            for (String itf : otherInterfaces.getOrDefault(owner, List.of())) {
                resolveHierarchy(itf);
            }
        } catch (IOException | RuntimeException exception) {
            // A class that cannot be read is treated like one that is not there.
            missingClasses.add(owner);
        }
    }

    private Path classContainer(String owner) throws IOException {
        if (hierarchyIndex == null) {
            Map<String, Path> index = new HashMap<>();
            for (Path root : hierarchyClasspath) {
                if (!Files.isRegularFile(root) || !root.toString().endsWith(".jar")) {
                    continue;
                }
                try (ZipFile zip = new ZipFile(root.toFile())) {
                    for (ZipEntry entry : Collections.list(zip.entries())) {
                        String name = entry.getName();
                        if (name.endsWith(".class")) {
                            index.putIfAbsent(
                                    name.substring(0, name.length() - ".class".length()), root);
                        }
                    }
                } catch (IOException ignored) {
                    // A jar that cannot be read simply contributes nothing to the hierarchy.
                }
            }
            hierarchyIndex = index;
        }
        String classFile = owner + ".class";
        for (Path root : hierarchyClasspath) {
            if (Files.isRegularFile(root.resolve(classFile))) {
                return root;
            }
        }
        return hierarchyIndex.get(owner);
    }

    /**
     * Writes an SRG -> MCP mapping file in TSRG format, which is what FML and Mixin parse in a
     * development run.
     */
    public void writeSrgToMcp(Path output) throws IOException {
        Path parent = output.getParent();
        if (parent != null) {
            Files.createDirectories(parent);
        }
        java.util.Set<String> owners = new java.util.LinkedHashSet<>(classes);
        owners.addAll(methodsByOwner.keySet());
        owners.addAll(fieldsByOwner.keySet());
        try (BufferedWriter writer = Files.newBufferedWriter(output, StandardCharsets.UTF_8)) {
            for (String owner : owners) {
                writer.write(owner + " " + owner + "\n");
                for (Member member : fieldsByOwner.getOrDefault(owner, List.of())) {
                    writer.write("\t" + member.srgName() + " " + member.mcpName() + "\n");
                }
                for (Member member : methodsByOwner.getOrDefault(owner, List.of())) {
                    writer.write(
                            "\t"
                                    + member.srgName()
                                    + " "
                                    + member.descriptor()
                                    + " "
                                    + member.mcpName()
                                    + "\n");
                }
            }
        }
    }

    public record Member(String srgName, String mcpName, String descriptor) {}
}
