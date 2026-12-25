package io.github.fubangkun.outlandsgradle.internal;

import java.io.IOException;
import java.nio.file.Path;
import java.util.List;
import java.util.Map;
import org.gradle.api.DefaultTask;
import org.gradle.api.file.RegularFileProperty;
import org.gradle.api.provider.Property;
import org.gradle.api.tasks.Input;
import org.gradle.api.tasks.OutputFile;
import org.gradle.api.tasks.TaskAction;

/**
 * Downloads the official vanilla client jar for the configured Minecraft version. The non-class
 * entries of that jar supply the language files, models and other resources that the Outlands game
 * jar does not contain.
 */
@org.gradle.work.DisableCachingByDefault(
        because = "Network and jar preparation tasks are not cacheable")
public abstract class DownloadVanillaTask extends DefaultTask {
    private static final String VERSION_MANIFEST =
            "https://launchermeta.mojang.com/mc/game/version_manifest_v2.json";

    @Input
    public abstract Property<String> getMinecraftVersion();

    @OutputFile
    public abstract RegularFileProperty getClientJar();

    @TaskAction
    public void download() throws Exception {
        String version = getMinecraftVersion().get();
        Path output = getClientJar().get().getAsFile().toPath();
        Path metadata = output.resolveSibling(output.getFileName() + ".json");
        Downloader.download(VERSION_MANIFEST, metadata);
        Map<String, Object> manifest = Downloader.readJson(metadata);
        List<Object> versions = Downloader.list(manifest.get("versions"));
        if (versions == null) {
            throw new IOException("version manifest has no versions");
        }
        String versionUrl = null;
        for (Object value : versions) {
            Map<String, Object> entry = Downloader.obj(value);
            if (entry != null && version.equals(String.valueOf(entry.get("id")))) {
                versionUrl = String.valueOf(entry.get("url"));
                break;
            }
        }
        if (versionUrl == null) {
            throw new IOException("Minecraft version " + version + " was not found");
        }
        Path versionFile = output.resolveSibling(output.getFileName() + ".version.json");
        Downloader.download(versionUrl, versionFile);
        Map<String, Object> versionJson = Downloader.readJson(versionFile);
        Map<String, Object> downloads = Downloader.obj(versionJson.get("downloads"));
        Map<String, Object> client =
                downloads == null ? null : Downloader.obj(downloads.get("client"));
        if (client == null) {
            throw new IOException("Minecraft " + version + " has no client download");
        }
        Downloader.download(
                String.valueOf(client.get("url")), output, String.valueOf(client.get("sha1")));
    }
}
