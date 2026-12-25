package io.github.fubangkun.outlandsgradle.internal;

import java.io.File;
import java.io.InputStream;
import java.nio.charset.StandardCharsets;
import java.nio.file.Files;
import java.nio.file.Path;
import java.util.Enumeration;
import java.util.List;
import java.util.zip.ZipEntry;
import java.util.zip.ZipFile;
import java.util.zip.ZipOutputStream;
import org.gradle.api.DefaultTask;
import org.gradle.api.file.ConfigurableFileCollection;
import org.gradle.api.file.RegularFileProperty;
import org.gradle.api.provider.ListProperty;
import org.gradle.api.provider.Property;
import org.gradle.api.tasks.*;
import org.objectweb.asm.Handle;
import org.objectweb.asm.Opcodes;
import org.objectweb.asm.commons.Remapper;

/**
 * Remaps a jar between the SRG and MCP namespaces using {@link MappingSet}.
 *
 * <p>Going to SRG also rewrites the access transformer files the jar declares, because the loader
 * reads them by SRG member name.
 */
@org.gradle.work.DisableCachingByDefault(
        because = "Network and jar preparation tasks are not cacheable")
public abstract class RemapJarTask extends DefaultTask {
    static Remapper createRemapper(MappingSet mappings, Direction direction) {
        return new Remapper(Opcodes.ASM9) {
            @Override
            public String mapMethodName(String owner, String name, String descriptor) {
                if (direction == Direction.SRG_TO_MCP) {
                    String mapped = mappings.toMcpName(name);
                    return mapped == null ? name : mapped;
                }
                return mappings.mapMethodToSrg(owner, name, descriptor);
            }

            @Override
            public String mapFieldName(String owner, String name, String descriptor) {
                if (direction == Direction.SRG_TO_MCP) {
                    String mapped = mappings.toMcpName(name);
                    return mapped == null ? name : mapped;
                }
                return mappings.mapFieldToSrg(owner, name, descriptor);
            }

            @Override
            public String mapRecordComponentName(String owner, String name, String descriptor) {
                return direction == Direction.SRG_TO_MCP
                        ? mapFieldName(owner, name, descriptor)
                        : mappings.mapFieldToSrg(owner, name, descriptor);
            }

            /**
             * The name of an {@code invokedynamic} instruction is the name of the functional
             * interface method for a lambda. It has to follow the interface, or the generated
             * lambda fails with {@link AbstractMethodError} at run time.
             */
            @Override
            public String mapInvokeDynamicMethodName(
                    String name,
                    String descriptor,
                    Handle bootstrapMethodHandle,
                    Object... bootstrapMethodArguments) {
                if (direction == Direction.SRG_TO_MCP) {
                    String mapped = mappings.toMcpName(name);
                    return mapped == null ? name : mapped;
                }
                return name;
            }
        };
    }

    private static boolean isClass(ZipEntry entry) {
        String name = entry.getName();
        return !entry.isDirectory()
                && name.endsWith(".class")
                && !"module-info.class".equals(name)
                && !name.endsWith("/module-info.class");
    }

    @org.gradle.api.tasks.PathSensitive(org.gradle.api.tasks.PathSensitivity.NONE)
    @InputFile
    public abstract RegularFileProperty getInputJar();

    @org.gradle.api.tasks.PathSensitive(org.gradle.api.tasks.PathSensitivity.NONE)
    @InputFile
    public abstract RegularFileProperty getSrgJar();

    @org.gradle.api.tasks.PathSensitive(org.gradle.api.tasks.PathSensitivity.NONE)
    @InputFile
    public abstract RegularFileProperty getMcpMappings();

    /**
     * The compile classpath of the project: a class being remapped may inherit from a game class
     * through a library class, and that library is where the hierarchy in between is read from.
     */
    @Classpath
    @InputFiles
    public abstract ConfigurableFileCollection getHierarchyClasspath();

    /**
     * Jar entries, relative to the jar root, that are access transformers written with MCP names.
     */
    @Input
    public abstract ListProperty<String> getAccessTransformerEntries();

    @Input
    public abstract Property<Direction> getDirection();

    @OutputFile
    public abstract RegularFileProperty getOutputJar();

    @TaskAction
    public void remap() throws Exception {
        Path input = getInputJar().get().getAsFile().toPath();
        Path output = getOutputJar().get().getAsFile().toPath();
        Files.createDirectories(output.getParent());
        MappingSet mappings =
                MappingSet.load(
                        getSrgJar().get().getAsFile().toPath(),
                        getMcpMappings().get().getAsFile().toPath());
        mappings.setHierarchyClasspath(
                getHierarchyClasspath().getFiles().stream().map(File::toPath).toList());
        Direction direction = getDirection().get();
        Remapper remapper = createRemapper(mappings, direction);
        List<String> accessTransformers = getAccessTransformerEntries().get();

        try (ZipFile zip = new ZipFile(input.toFile());
                ZipOutputStream out = new ZipOutputStream(Files.newOutputStream(output))) {
            // The hierarchy of every class in the jar has to be known before any member is mapped,
            // since a class may override a game member through another class of the same jar.
            Enumeration<? extends ZipEntry> headers = zip.entries();
            while (headers.hasMoreElements()) {
                ZipEntry entry = headers.nextElement();
                if (isClass(entry)) {
                    try (InputStream in = zip.getInputStream(entry)) {
                        mappings.registerHierarchy(in);
                    }
                }
            }

            Enumeration<? extends ZipEntry> entries = zip.entries();
            byte[] buffer = new byte[8192];
            while (entries.hasMoreElements()) {
                ZipEntry entry = entries.nextElement();
                String name = entry.getName();
                ZipEntry copy = new ZipEntry(name);
                copy.setTime(0L);
                out.putNextEntry(copy);
                if (entry.isDirectory()) {
                    out.closeEntry();
                    continue;
                }
                try (InputStream in = zip.getInputStream(entry)) {
                    if (isClass(entry)) {
                        byte[] remapped =
                                MixinAnnotationRemapper.remap(
                                        in.readAllBytes(),
                                        remapper,
                                        mappings,
                                        direction == Direction.MCP_TO_SRG);
                        out.write(remapped);
                    } else if (direction == Direction.MCP_TO_SRG
                            && accessTransformers.contains(name)) {
                        out.write(
                                AccessTransformerTask.remapToSrg(in, mappings)
                                        .getBytes(StandardCharsets.UTF_8));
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

    public enum Direction {
        SRG_TO_MCP,
        MCP_TO_SRG
    }
}
