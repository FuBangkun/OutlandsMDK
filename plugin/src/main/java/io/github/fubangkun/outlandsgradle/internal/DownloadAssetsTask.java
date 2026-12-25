package io.github.fubangkun.outlandsgradle.internal;

import java.io.IOException;
import java.io.InputStream;
import java.nio.charset.StandardCharsets;
import java.nio.file.Files;
import java.nio.file.Path;
import java.util.ArrayList;
import java.util.List;
import java.util.Map;
import java.util.concurrent.ExecutorService;
import java.util.concurrent.Executors;
import java.util.concurrent.Future;
import java.util.zip.ZipEntry;
import java.util.zip.ZipFile;
import org.gradle.api.DefaultTask;
import org.gradle.api.file.DirectoryProperty;
import org.gradle.api.file.RegularFileProperty;
import org.gradle.api.tasks.InputFile;
import org.gradle.api.tasks.OutputDirectory;
import org.gradle.api.tasks.TaskAction;
import org.jspecify.annotations.NonNull;

/**
 * Downloads the 1.12 asset index and every object it references, laying the result out like a
 * normal {@code assets} directory so the game can use it through {@code --assetsDir}.
 */
@org.gradle.work.DisableCachingByDefault(
        because = "Network and jar preparation tasks are not cacheable")
public abstract class DownloadAssetsTask extends DefaultTask {
    private static final String OBJECTS_BASE = "https://resources.download.minecraft.net/";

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

    private static void downloadAll(List<Download> downloads) throws Exception {
        try (ExecutorService pool = Executors.newFixedThreadPool(8)) {
            List<Future<?>> futures = new ArrayList<>(downloads.size());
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

    private static @NonNull List<Download> createDownloads(
            Map<String, Object> objects, Path assetsDir) {
        List<Download> downloads = new ArrayList<>(objects.size());
        for (Map.Entry<String, Object> entry : objects.entrySet()) {
            Map<String, Object> object = Downloader.obj(entry.getValue());
            if (object == null) {
                continue;
            }
            String hash = String.valueOf(object.get("hash"));
            Path target = assetsDir.resolve("objects").resolve(hash.substring(0, 2)).resolve(hash);
            downloads.add(
                    new Download(OBJECTS_BASE + hash.substring(0, 2) + "/" + hash, hash, target));
        }
        return downloads;
    }

    @org.gradle.api.tasks.PathSensitive(org.gradle.api.tasks.PathSensitivity.NONE)
    @InputFile
    public abstract RegularFileProperty getInstallerJar();

    @OutputDirectory
    public abstract DirectoryProperty getAssetsDirectory();

    @org.gradle.api.tasks.Input
    public abstract org.gradle.api.provider.Property<Boolean> getDownloadEnabled();

    @TaskAction
    public void download() throws Exception {
        if (!getDownloadEnabled().get()) {
            return;
        }
        Path installer = getInstallerJar().get().getAsFile().toPath();
        Path assetsDir = getAssetsDirectory().get().getAsFile().toPath();
        Files.createDirectories(assetsDir);

        Map<String, Object> version = readVersionJson(installer);
        Map<String, Object> assetIndex = Downloader.obj(version.get("assetIndex"));
        if (assetIndex == null) {
            throw new IOException("version.json has no assetIndex");
        }
        String id = String.valueOf(assetIndex.get("id"));
        String indexUrl = String.valueOf(assetIndex.get("url"));
        String indexSha1 = String.valueOf(assetIndex.get("sha1"));
        if (indexSha1.isBlank() || "null".equals(indexSha1)) {
            throw new IOException("assetIndex has no SHA-1 checksum");
        }
        Path indexFile = assetsDir.resolve("indexes").resolve(id + ".json");
        Downloader.download(indexUrl, indexFile, indexSha1);

        Map<String, Object> index = Downloader.readJson(indexFile);
        Map<String, Object> objects = Downloader.obj(index.get("objects"));
        if (objects == null) {
            throw new IOException("asset index has no objects");
        }

        List<Download> downloads = createDownloads(objects, assetsDir);

        getLogger()
                .lifecycle("Downloading {} Minecraft assets into {}", downloads.size(), assetsDir);
        downloadAll(downloads);
    }

    private record Download(String url, String sha1, Path path) {}
}
