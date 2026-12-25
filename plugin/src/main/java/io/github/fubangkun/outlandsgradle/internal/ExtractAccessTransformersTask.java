package io.github.fubangkun.outlandsgradle.internal;

import java.io.File;
import java.io.InputStream;
import java.nio.file.Files;
import java.nio.file.Path;
import java.util.ArrayList;
import java.util.List;
import java.util.Locale;
import java.util.jar.JarEntry;
import java.util.jar.JarFile;
import java.util.jar.Manifest;
import org.gradle.api.DefaultTask;
import org.gradle.api.file.ConfigurableFileCollection;
import org.gradle.api.file.DirectoryProperty;
import org.gradle.api.tasks.*;

/**
 * Extracts the access transformer files declared by mod jars through the {@code FMLAT} manifest
 * attribute.
 *
 * <p>Their rules are written with SRG names, like the ones inside the published jars themselves.
 * The development jar is patched with them so that a mod can touch the members it was built
 * against; a development run does not apply the access transformers of a mod that lives outside the
 * mods folder.
 */
@org.gradle.work.DisableCachingByDefault(because = "Small file copy with no value in caching")
public abstract class ExtractAccessTransformersTask extends DefaultTask {
    @InputFiles
    @PathSensitive(PathSensitivity.NONE)
    public abstract ConfigurableFileCollection getModJars();

    @OutputDirectory
    public abstract DirectoryProperty getOutputDirectory();

    @TaskAction
    public void extract() throws Exception {
        Path outputDirectory = getOutputDirectory().get().getAsFile().toPath();
        if (Files.exists(outputDirectory)) {
            try (var files = Files.walk(outputDirectory)) {
                files.sorted(java.util.Comparator.reverseOrder())
                        .forEach(path -> {
                            try {
                                Files.deleteIfExists(path);
                            } catch (java.io.IOException exception) {
                                throw new java.io.UncheckedIOException(exception);
                            }
                        });
            }
        }
        Files.createDirectories(outputDirectory);

        for (File jar : getModJars().getFiles()) {
            List<String> declared = new ArrayList<>();
            try (JarFile jarFile = new JarFile(jar)) {
                Manifest manifest = jarFile.getManifest();
                if (manifest == null) {
                    continue;
                }
                String attribute = manifest.getMainAttributes().getValue("FMLAT");
                if (attribute == null) {
                    continue;
                }
                for (String name : attribute.split("[, ]+")) {
                    if (!name.isBlank()) {
                        declared.add(name.trim());
                    }
                }
                String baseName = jar.getName().toLowerCase(Locale.ROOT);
                for (String name : declared) {
                    JarEntry entry = jarFile.getJarEntry("META-INF/" + name);
                    if (entry == null) {
                        continue;
                    }
                    Path target = outputDirectory.resolve(baseName + "-" + name.replace('/', '_'));
                    try (InputStream in = jarFile.getInputStream(entry)) {
                        Files.copy(in, target);
                    }
                }
            }
        }
    }
}
