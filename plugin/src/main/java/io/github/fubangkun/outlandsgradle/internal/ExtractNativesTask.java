package io.github.fubangkun.outlandsgradle.internal;

import java.io.IOException;
import java.io.InputStream;
import java.nio.file.Files;
import java.nio.file.Path;
import java.nio.file.StandardCopyOption;
import java.nio.file.attribute.PosixFilePermission;
import java.util.List;
import java.util.Locale;
import java.util.Set;
import java.util.zip.ZipEntry;
import java.util.zip.ZipFile;
import org.gradle.api.DefaultTask;
import org.gradle.api.file.ConfigurableFileCollection;
import org.gradle.api.file.DirectoryProperty;
import org.gradle.api.file.RegularFileProperty;
import org.gradle.api.tasks.*;
import org.gradle.work.DisableCachingByDefault;

@DisableCachingByDefault(
        because = "Natives are small local artifacts and the game libraries are already shared")
public abstract class ExtractNativesTask extends DefaultTask {
    private static int extractArchive(Path jar, Path natives) throws IOException {
        int extracted = 0;
        try (ZipFile zip = new ZipFile(jar.toFile())) {
            var entries = zip.entries();
            while (entries.hasMoreElements()) {
                ZipEntry entry = entries.nextElement();
                if (entry.isDirectory()) {
                    continue;
                }
                String name = entry.getName();
                String lower = name.toLowerCase(Locale.ROOT);
                if (!(lower.endsWith(".dll")
                        || lower.endsWith(".so")
                        || lower.endsWith(".dylib"))) {
                    continue;
                }
                Path target = natives.resolve(Path.of(name).getFileName().toString());
                try (InputStream in = zip.getInputStream(entry)) {
                    Files.copy(in, target, StandardCopyOption.REPLACE_EXISTING);
                    extracted++;
                } catch (java.nio.file.AccessDeniedException exception) {
                    // A running development client can hold the native DLL; an existing copy is
                    // fine.
                }
                if (lower.endsWith(".so") || lower.endsWith(".dylib")) {
                    try {
                        Files.setPosixFilePermissions(
                                target,
                                Set.of(
                                        PosixFilePermission.OWNER_READ,
                                        PosixFilePermission.OWNER_WRITE,
                                        PosixFilePermission.OWNER_EXECUTE,
                                        PosixFilePermission.GROUP_READ,
                                        PosixFilePermission.GROUP_EXECUTE,
                                        PosixFilePermission.OTHERS_READ,
                                        PosixFilePermission.OTHERS_EXECUTE));
                    } catch (UnsupportedOperationException ignored) {
                        // Windows
                    }
                }
            }
        }
        return extracted;
    }

    @InputFile
    @PathSensitive(PathSensitivity.NONE)
    public abstract RegularFileProperty getNativeArchivesFile();

    @InputFiles
    @PathSensitive(PathSensitivity.NONE)
    public abstract ConfigurableFileCollection getLibraries();

    @Internal
    public abstract DirectoryProperty getLibrariesDirectory();

    @OutputDirectory
    public abstract DirectoryProperty getOutputDirectory();

    @TaskAction
    public void extract() throws IOException {
        Path libraries = getLibrariesDirectory().get().getAsFile().toPath().normalize();
        Path natives = getOutputDirectory().get().getAsFile().toPath();
        Files.createDirectories(natives);

        List<String> archives =
                Files.readAllLines(getNativeArchivesFile().get().getAsFile().toPath());
        int extracted = 0;
        for (String archive : archives) {
            if (archive.isBlank()) {
                continue;
            }
            Path relative = Path.of(archive).normalize();
            if (relative.isAbsolute() || relative.startsWith("..")) {
                throw new IOException("Invalid native archive path: " + archive);
            }
            Path jar = libraries.resolve(relative).normalize();
            if (!jar.startsWith(libraries) || !Files.isRegularFile(jar)) {
                throw new IOException("Native archive not found: " + jar);
            }
            extracted += extractArchive(jar, natives);
        }
        getLogger().info("Extracted {} native files from {} archives", extracted, archives.size());
    }
}
