package io.github.fubangkun.outlandsgradle.internal;

import java.io.File;
import java.io.IOException;
import java.io.InputStream;
import java.nio.charset.StandardCharsets;
import java.nio.file.Files;
import java.nio.file.Path;
import java.util.*;
import java.util.concurrent.ExecutorService;
import java.util.concurrent.Executors;
import java.util.concurrent.Future;
import java.util.zip.ZipEntry;
import java.util.zip.ZipFile;
import org.gradle.api.DefaultTask;
import org.gradle.api.file.DirectoryProperty;
import org.gradle.api.file.RegularFileProperty;
import org.gradle.api.provider.Property;
import org.gradle.api.tasks.*;

/**
 * Reads {@code version.json} from the Outlands installer and downloads every library the game
 * needs, honoring the Mojang rule set. Native archive paths are recorded for the run-only
 * extraction task.
 */
@org.gradle.work.DisableCachingByDefault(
        because = "Network and jar preparation tasks are not cacheable")
public abstract class DownloadLibrariesTask extends DefaultTask {
    private static Map<String, Object> readVersionJson(Path installer) throws IOException {
        try (ZipFile zip = new ZipFile(installer.toFile())) {
            ZipEntry entry = zip.getEntry("version.json");
            if (entry == null) {
                throw new IOException("installer does not contain version.json");
            }
            try (InputStream in = zip.getInputStream(entry)) {
                return Downloader.readJson(new String(in.readAllBytes(), StandardCharsets.UTF_8));
            }
        }
    }

    private static Download toDownload(Map<String, Object> artifact, Path librariesDir) {
        if (artifact == null) {
            return null;
        }
        String url = str(artifact.get("url"));
        String path = str(artifact.get("path"));
        if (url == null || path == null) {
            return null;
        }
        return new Download(url, str(artifact.get("sha1")), librariesDir.resolve(path));
    }

    private static String str(Object value) {
        return value == null ? null : value.toString();
    }

    private static void downloadAll(List<Download> downloads) throws Exception {
        try (ExecutorService pool = Executors.newFixedThreadPool(6)) {
            List<Future<?>> futures = new ArrayList<>();
            for (Download download : downloads) {
                futures.add(
                        pool.submit(() -> {
                            Downloader.download(download.url, download.path, download.sha1);
                            return null;
                        }));
            }
            for (Future<?> future : futures) {
                future.get();
            }
        }
    }

    private static boolean rulesAllow(List<Object> rules, String osName, String osArch) {
        if (rules == null || rules.isEmpty()) {
            return true;
        }
        boolean allowed = false;
        for (Object value : rules) {
            Map<String, Object> rule = Downloader.obj(value);
            if (rule == null) {
                continue;
            }
            Map<String, Object> os = Downloader.obj(rule.get("os"));
            if (os != null) {
                String name = str(os.get("name"));
                String arch = str(os.get("arch"));
                if (name != null && !name.equals(osName) && !name.equals(osName + "-" + osArch)) {
                    continue;
                }
                if (arch != null && !arch.equals(osArch)) {
                    continue;
                }
            }
            allowed = "allow".equals(str(rule.get("action")));
        }
        return allowed;
    }

    private static String classifierOf(String name) {
        String[] parts = name.split(":");
        return parts.length >= 4 ? parts[3] : null;
    }

    private static boolean isNativeClassifier(String classifier) {
        return classifier.startsWith("natives-")
                || classifier.contains("natives")
                || classifier.startsWith("linux-")
                || classifier.startsWith("windows-")
                || classifier.startsWith("macos-")
                || classifier.startsWith("osx-");
    }

    private static boolean classifierAllowed(String classifier, String osName, String osArch) {
        String lower = classifier.toLowerCase(Locale.ROOT);
        String expectedOs = null;
        String expectedArch = null;
        if (lower.contains("windows")) {
            expectedOs = "windows";
        } else if (lower.contains("macos") || lower.contains("osx")) {
            expectedOs = "osx";
        } else if (lower.contains("linux")) {
            expectedOs = "linux";
        } else if (lower.contains("freebsd")) {
            expectedOs = "freebsd";
        }
        if (expectedOs == null) {
            return true;
        }
        if (!expectedOs.equals(osName)) {
            return false;
        }
        if (lower.contains("arm64") || lower.contains("aarch64")) {
            expectedArch = "aarch64";
        } else if (lower.contains("x86_64") || lower.contains("amd64")) {
            expectedArch = "x86_64";
        }
        return expectedArch == null || expectedArch.equals(osArch);
    }

    private static String nativeClassifier(Map<String, Object> natives, String osName) {
        for (String key : List.of(osName, "osx".equals(osName) ? "macos" : osName)) {
            String value = str(natives.get(key));
            if (value != null) {
                return value;
            }
        }
        return null;
    }

    private static String currentOsName(String value) {
        String os = value.toLowerCase(Locale.ROOT);
        if (os.contains("win")) {
            return "windows";
        }
        if (os.contains("mac") || os.contains("darwin")) {
            return "osx";
        }
        if (os.contains("freebsd")) {
            return "freebsd";
        }
        return "linux";
    }

    private static String currentOsArch(String value) {
        String arch = value.toLowerCase(Locale.ROOT);
        return arch.contains("aarch64") || arch.contains("arm64") ? "aarch64" : "x86_64";
    }

    @org.gradle.api.tasks.PathSensitive(org.gradle.api.tasks.PathSensitivity.NONE)
    @InputFile
    public abstract RegularFileProperty getInstallerJar();

    @Input
    public abstract Property<String> getOsName();

    @Input
    public abstract Property<String> getOsArch();

    @OutputDirectory
    public abstract DirectoryProperty getLibrariesDirectory();

    @OutputFile
    public abstract RegularFileProperty getNativeArchivesFile();

    @TaskAction
    public void download() throws Exception {
        Path installer = getInstallerJar().get().getAsFile().toPath();
        Path librariesDir = getLibrariesDirectory().get().getAsFile().toPath();
        Files.createDirectories(librariesDir);

        Map<String, Object> version = readVersionJson(installer);
        List<Object> libraries = Downloader.list(version.get("libraries"));
        if (libraries == null) {
            throw new IOException("version.json has no libraries");
        }

        String osName = currentOsName(getOsName().get());
        String osArch = currentOsArch(getOsArch().get());
        List<Download> downloads = new ArrayList<>();
        Set<Path> nativeJars = new LinkedHashSet<>();
        Set<String> seen = new LinkedHashSet<>();

        for (Object value : libraries) {
            Map<String, Object> library = Downloader.obj(value);
            if (library == null
                    || !rulesAllow(Downloader.list(library.get("rules")), osName, osArch)) {
                continue;
            }
            String name = String.valueOf(library.get("name"));
            if (name.startsWith("top.outlands:outlands:")) {
                // The game/loader jar is supplied by the dedicated universal and SRG artifacts.
                continue;
            }
            String classifier = classifierOf(name);
            if (classifier != null && !classifierAllowed(classifier, osName, osArch)) {
                continue;
            }
            Map<String, Object> downloadsSection = Downloader.obj(library.get("downloads"));
            if (downloadsSection == null) {
                continue;
            }
            Map<String, Object> artifact = Downloader.obj(downloadsSection.get("artifact"));
            if (artifact != null) {
                Download download = toDownload(artifact, librariesDir);
                if (download != null && seen.add(download.path.toString())) {
                    downloads.add(download);
                    if (classifier != null && isNativeClassifier(classifier)) {
                        nativeJars.add(download.path);
                    }
                }
            }
            Map<String, Object> natives = Downloader.obj(library.get("natives"));
            if (natives != null) {
                String nativeClassifier = nativeClassifier(natives, osName);
                Map<String, Object> classifiers =
                        Downloader.obj(downloadsSection.get("classifiers"));
                if (nativeClassifier != null && classifiers != null) {
                    Download download =
                            toDownload(
                                    Downloader.obj(classifiers.get(nativeClassifier)),
                                    librariesDir);
                    if (download != null && seen.add(download.path.toString())) {
                        downloads.add(download);
                        nativeJars.add(download.path);
                    }
                }
            }
        }

        downloadAll(downloads);

        Path nativeArchivesFile = getNativeArchivesFile().get().getAsFile().toPath();
        if (nativeArchivesFile.getParent() != null) {
            Files.createDirectories(nativeArchivesFile.getParent());
        }
        List<String> nativeArchivePaths =
                nativeJars.stream()
                        .map(librariesDir::relativize)
                        .map(path -> path.toString().replace(File.separatorChar, '/'))
                        .toList();
        Files.write(nativeArchivesFile, nativeArchivePaths, StandardCharsets.UTF_8);

        getLogger()
                .info(
                        "Prepared {} Outlands libraries ({} native archives)",
                        downloads.size(),
                        nativeJars.size());
    }

    private record Download(String url, String sha1, Path path) {}
}
