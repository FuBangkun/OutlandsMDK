package io.github.fubangkun.outlandsgradle.internal;

import java.nio.charset.StandardCharsets;
import java.nio.file.Files;
import java.nio.file.Path;
import org.gradle.api.DefaultTask;
import org.gradle.api.file.RegularFileProperty;
import org.gradle.api.provider.Property;
import org.gradle.api.tasks.Input;
import org.gradle.api.tasks.Optional;
import org.gradle.api.tasks.OutputFile;
import org.gradle.api.tasks.TaskAction;

/**
 * Downloads a single file into the project build directory, reusing an existing copy when the
 * optional SHA-1 still matches. The source URL is recorded next to the file, so changing the loader
 * version (or any other URL change) discards the stale copy instead of silently reusing it.
 */
@org.gradle.work.DisableCachingByDefault(
        because = "Network and jar preparation tasks are not cacheable")
public abstract class DownloadArtifactTask extends DefaultTask {
    @Input
    public abstract Property<String> getUrl();

    @Optional
    @Input
    public abstract Property<String> getSha1();

    @OutputFile
    public abstract RegularFileProperty getOutputFile();

    @TaskAction
    public void download() throws Exception {
        String url = getUrl().get();
        Path target = getOutputFile().get().getAsFile().toPath();
        // The URL is recorded next to the jar, so the marker survives `clean` together with a
        // shared
        // cache entry and a URL change still discards the stale copy.
        Path marker = target.resolveSibling(target.getFileName() + ".url");
        String previous =
                Files.isRegularFile(marker)
                        ? Files.readString(marker, StandardCharsets.UTF_8).trim()
                        : null;
        if (!url.equals(previous) && Files.isRegularFile(target)) {
            getLogger().info("Source URL changed for {}, discarding the cached copy", target);
            Files.delete(target);
        }
        Downloader.download(url, target, getSha1().getOrNull());
        Path parent = marker.getParent();
        if (parent != null) {
            Files.createDirectories(parent);
        }
        Files.writeString(marker, url, StandardCharsets.UTF_8);
    }
}
