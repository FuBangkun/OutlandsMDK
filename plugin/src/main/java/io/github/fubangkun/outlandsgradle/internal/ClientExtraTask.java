package io.github.fubangkun.outlandsgradle.internal;

import java.io.InputStream;
import java.nio.file.Files;
import java.nio.file.Path;
import java.nio.file.StandardCopyOption;
import java.util.Enumeration;
import java.util.zip.ZipEntry;
import java.util.zip.ZipFile;
import java.util.zip.ZipOutputStream;
import org.gradle.api.DefaultTask;
import org.gradle.api.file.RegularFileProperty;
import org.gradle.api.tasks.InputFile;
import org.gradle.api.tasks.OutputFile;
import org.gradle.api.tasks.TaskAction;

/**
 * Extracts the resource entries of a vanilla client jar into a small jar that can be placed on the
 * development runtime classpath.
 */
@org.gradle.work.DisableCachingByDefault(
        because = "Network and jar preparation tasks are not cacheable")
public abstract class ClientExtraTask extends DefaultTask {
    private static boolean isResource(String name) {
        return name.startsWith("assets/") || "pack.mcmeta".equals(name) || "pack.png".equals(name);
    }

    @org.gradle.api.tasks.PathSensitive(org.gradle.api.tasks.PathSensitivity.NONE)
    @InputFile
    public abstract RegularFileProperty getClientJar();

    @OutputFile
    public abstract RegularFileProperty getOutputJar();

    @TaskAction
    public void create() throws Exception {
        Path input = getClientJar().get().getAsFile().toPath();
        Path output = getOutputJar().get().getAsFile().toPath();
        Files.createDirectories(output.getParent());
        // The output lives in a cache shared across projects, so write beside it and publish the
        // finished jar in one move instead of truncating a file another build may be reading.
        Path tmp =
                output.resolveSibling(
                        output.getFileName() + "." + ProcessHandle.current().pid() + ".part");
        try (ZipFile zip = new ZipFile(input.toFile());
                ZipOutputStream out = new ZipOutputStream(Files.newOutputStream(tmp))) {
            Enumeration<? extends ZipEntry> entries = zip.entries();
            byte[] buffer = new byte[8192];
            while (entries.hasMoreElements()) {
                ZipEntry entry = entries.nextElement();
                String name = entry.getName();
                if (!isResource(name)) {
                    continue;
                }
                ZipEntry copy = new ZipEntry(name);
                copy.setTime(0L);
                out.putNextEntry(copy);
                if (!entry.isDirectory()) {
                    try (InputStream in = zip.getInputStream(entry)) {
                        int read;
                        while ((read = in.read(buffer)) != -1) {
                            out.write(buffer, 0, read);
                        }
                    }
                }
                out.closeEntry();
            }
        }
        try {
            Files.move(
                    tmp,
                    output,
                    StandardCopyOption.ATOMIC_MOVE,
                    StandardCopyOption.REPLACE_EXISTING);
        } catch (java.nio.file.AtomicMoveNotSupportedException e) {
            Files.move(tmp, output, StandardCopyOption.REPLACE_EXISTING);
        }
    }
}
