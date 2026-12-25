package io.github.fubangkun.outlandsgradle.internal;

import java.io.*;
import java.nio.file.Files;
import java.nio.file.Path;
import java.util.*;
import java.util.jar.Manifest;
import java.util.stream.Stream;
import java.util.zip.ZipEntry;
import java.util.zip.ZipFile;
import java.util.zip.ZipOutputStream;
import org.gradle.api.DefaultTask;
import org.gradle.api.file.ConfigurableFileCollection;
import org.gradle.api.file.DirectoryProperty;
import org.gradle.api.file.RegularFileProperty;
import org.gradle.api.tasks.*;
import org.objectweb.asm.ClassReader;
import org.objectweb.asm.Handle;
import org.objectweb.asm.Opcodes;
import org.objectweb.asm.commons.Remapper;
import org.objectweb.asm.tree.ClassNode;
import org.objectweb.asm.tree.FieldNode;
import org.objectweb.asm.tree.MethodNode;

/**
 * Remaps mod dependency jars from SRG to MCP names so the project can compile against them.
 *
 * <p>Published mod jars reference game members by SRG name. Development code is written with MCP
 * names, so a class that extends a game class through a dependency would otherwise fail to override
 * the interface methods the compiler sees.
 */
@org.gradle.work.DisableCachingByDefault(because = "Depends on local game artifacts")
public abstract class RemapModJarsTask extends DefaultTask {
    private static boolean isClass(ZipEntry entry) {
        String name = entry.getName();
        return !entry.isDirectory()
                && name.endsWith(".class")
                && !"module-info.class".equals(name)
                && !name.endsWith("/module-info.class");
    }

    private static boolean isSignatureFile(String name) {
        String upper = name.toUpperCase(Locale.ROOT);
        return upper.startsWith("META-INF/")
                && (upper.endsWith(".SF")
                        || upper.endsWith(".DSA")
                        || upper.endsWith(".RSA")
                        || upper.endsWith(".EC")
                        || upper.startsWith("META-INF/SIG-"));
    }

    /**
     * Rewriting class bytes invalidates the digest recorded for every entry of a signed jar, so the
     * signature files are dropped and the manifest keeps only its main attributes. A signed jar
     * that no longer matches its digests makes the loader reject the whole mod file.
     */
    private static byte[] stripSignatureDigests(byte[] bytes) throws IOException {
        Manifest manifest = new Manifest(new ByteArrayInputStream(bytes));
        manifest.getEntries().clear();
        manifest.getMainAttributes()
                .keySet()
                .removeIf(key -> {
                    String name = String.valueOf(key).toUpperCase(Locale.ROOT);
                    return "SIGNATURE-VERSION".equals(name) || name.contains("DIGEST");
                });
        ByteArrayOutputStream out = new ByteArrayOutputStream();
        manifest.write(out);
        return out.toByteArray();
    }

    @InputFiles
    @PathSensitive(PathSensitivity.NONE)
    public abstract ConfigurableFileCollection getInputJars();

    @InputFiles
    @PathSensitive(PathSensitivity.NONE)
    public abstract ConfigurableFileCollection getReusableInputJars();

    @InputDirectory
    @org.gradle.api.tasks.Optional
    @PathSensitive(PathSensitivity.NONE)
    public abstract DirectoryProperty getReusableOutputDirectory();

    @InputFile
    @PathSensitive(PathSensitivity.NONE)
    public abstract RegularFileProperty getSrgJar();

    @InputFile
    @PathSensitive(PathSensitivity.NONE)
    public abstract RegularFileProperty getMcpMappings();

    @OutputDirectory
    public abstract DirectoryProperty getOutputDirectory();

    @TaskAction
    public void remap() throws Exception {
        Path outputDirectory = getOutputDirectory().get().getAsFile().toPath();
        if (Files.exists(outputDirectory)) {
            try (Stream<Path> files = Files.walk(outputDirectory)) {
                files.sorted(Comparator.reverseOrder())
                        .forEach(path -> {
                            try {
                                Files.deleteIfExists(path);
                            } catch (IOException exception) {
                                throw new java.io.UncheckedIOException(exception);
                            }
                        });
            }
        }
        Files.createDirectories(outputDirectory);

        List<File> inputs = getInputJars().getFiles().stream().sorted().toList();
        if (inputs.isEmpty()) {
            getLogger().info("No mod dependency jars to remap.");
            return;
        }
        if (reuseRemappedInputs(inputs, outputDirectory)) {
            return;
        }

        MappingSet mappings =
                MappingSet.load(
                        getSrgJar().get().getAsFile().toPath(),
                        getMcpMappings().get().getAsFile().toPath());

        // Some mods ship both the MCP and the SRG name of an overridden member. Renaming the SRG
        // one would create a duplicate method or field, so the declared members are collected first
        // and a name that is already taken is left untouched.
        Map<String, Set<String>> declaredMembers = new HashMap<>();

        // The hierarchy of every dependency has to be known before any member is mapped, since a
        // class may override a game member through another class of the same jar.
        for (File input : inputs) {
            try (ZipFile zip = new ZipFile(input)) {
                Enumeration<? extends ZipEntry> headers = zip.entries();
                while (headers.hasMoreElements()) {
                    ZipEntry entry = headers.nextElement();
                    if (!isClass(entry)) {
                        continue;
                    }
                    byte[] bytes;
                    try (InputStream in = zip.getInputStream(entry)) {
                        bytes = in.readAllBytes();
                    }
                    mappings.registerHierarchy(new java.io.ByteArrayInputStream(bytes));
                    ClassNode node = new ClassNode();
                    new ClassReader(bytes)
                            .accept(
                                    node,
                                    ClassReader.SKIP_CODE
                                            | ClassReader.SKIP_DEBUG
                                            | ClassReader.SKIP_FRAMES);
                    Set<String> members =
                            declaredMembers.computeIfAbsent(node.name, ignored -> new HashSet<>());
                    for (MethodNode method : node.methods) {
                        members.add("M " + method.name + " " + method.desc);
                    }
                    for (FieldNode field : node.fields) {
                        members.add("F " + field.name + " " + field.desc);
                    }
                }
            }
        }

        Remapper remapper =
                new Remapper(Opcodes.ASM9) {
                    @Override
                    public String mapMethodName(String owner, String name, String descriptor) {
                        String mapped = mappings.toMcpName(name);
                        if (mapped == null || mapped.equals(name)) {
                            return name;
                        }
                        Set<String> members = declaredMembers.get(owner);
                        if (members != null && members.contains("M " + mapped + " " + descriptor)) {
                            return name;
                        }
                        return mapped;
                    }

                    @Override
                    public String mapFieldName(String owner, String name, String descriptor) {
                        String mapped = mappings.toMcpName(name);
                        if (mapped == null || mapped.equals(name)) {
                            return name;
                        }
                        Set<String> members = declaredMembers.get(owner);
                        if (members != null && members.contains("F " + mapped + " " + descriptor)) {
                            return name;
                        }
                        return mapped;
                    }

                    @Override
                    public String mapRecordComponentName(
                            String owner, String name, String descriptor) {
                        return mapFieldName(owner, name, descriptor);
                    }

                    @Override
                    public String mapInvokeDynamicMethodName(
                            String name,
                            String descriptor,
                            Handle bootstrapMethodHandle,
                            Object... bootstrapMethodArguments) {
                        String mapped = mappings.toMcpName(name);
                        return mapped == null ? name : mapped;
                    }
                };

        byte[] buffer = new byte[8192];
        for (File input : inputs) {
            Path output = outputDirectory.resolve(input.getName());
            try (ZipFile zip = new ZipFile(input);
                    ZipOutputStream out = new ZipOutputStream(Files.newOutputStream(output))) {
                Enumeration<? extends ZipEntry> entries = zip.entries();
                while (entries.hasMoreElements()) {
                    ZipEntry entry = entries.nextElement();
                    if (isSignatureFile(entry.getName())) {
                        continue;
                    }
                    ZipEntry copy = new ZipEntry(entry.getName());
                    copy.setTime(0L);
                    out.putNextEntry(copy);
                    if (entry.isDirectory()) {
                        out.closeEntry();
                        continue;
                    }
                    try (InputStream in = zip.getInputStream(entry)) {
                        if ("META-INF/MANIFEST.MF".equalsIgnoreCase(entry.getName())) {
                            out.write(stripSignatureDigests(in.readAllBytes()));
                        } else if (isClass(entry)) {
                            out.write(
                                    MixinAnnotationRemapper.remap(
                                            in.readAllBytes(), remapper, mappings, false));
                        } else {
                            int read;
                            while ((read = in.read(buffer)) != -1) {
                                out.write(buffer, 0, read);
                            }
                        }
                    }
                    out.closeEntry();
                }
            }
        }
    }

    private boolean reuseRemappedInputs(List<File> inputs, Path outputDirectory)
            throws IOException {
        if (!getReusableOutputDirectory().isPresent()
                || !new HashSet<>(inputs)
                        .equals(new HashSet<>(getReusableInputJars().getFiles()))) {
            return false;
        }

        Path reusableDirectory = getReusableOutputDirectory().get().getAsFile().toPath();
        for (File input : inputs) {
            if (!Files.isRegularFile(reusableDirectory.resolve(input.getName()))) {
                return false;
            }
        }
        for (File input : inputs) {
            Files.copy(
                    reusableDirectory.resolve(input.getName()),
                    outputDirectory.resolve(input.getName()));
        }
        getLogger()
                .info(
                        "Reused {} remapped mod dependencies from the compile classpath.",
                        inputs.size());
        return true;
    }
}
