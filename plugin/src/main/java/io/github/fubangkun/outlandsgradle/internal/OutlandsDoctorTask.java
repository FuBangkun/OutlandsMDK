package io.github.fubangkun.outlandsgradle.internal;

import java.io.File;
import java.io.IOException;
import java.nio.file.Files;
import java.nio.file.Path;
import java.util.ArrayList;
import java.util.List;
import java.util.Locale;
import org.gradle.api.DefaultTask;
import org.gradle.api.file.ConfigurableFileCollection;
import org.gradle.api.file.DirectoryProperty;
import org.gradle.api.file.RegularFileProperty;
import org.gradle.api.provider.ListProperty;
import org.gradle.api.provider.Property;
import org.gradle.api.tasks.Input;
import org.gradle.api.tasks.Internal;
import org.gradle.api.tasks.Optional;
import org.gradle.api.tasks.TaskAction;

@org.gradle.work.DisableCachingByDefault(because = "Reports the current project configuration")
public abstract class OutlandsDoctorTask extends DefaultTask {
    private static boolean existsInRoots(Iterable<File> roots, String relativePath) {
        Path relative = Path.of(relativePath);
        for (File root : roots) {
            if (Files.isRegularFile(root.toPath().resolve(relative))) {
                return true;
            }
        }
        return false;
    }

    @Input
    public abstract Property<String> getModId();

    @Input
    public abstract Property<String> getModName();

    @Input
    public abstract Property<String> getTemplatePackage();

    @Input
    public abstract Property<Boolean> getUseAccessTransformer();

    @Input
    public abstract ListProperty<String> getAccessTransformerLocations();

    @Input
    public abstract Property<Boolean> getUseMixins();

    @Input
    @Optional
    public abstract Property<Boolean> getAutoSyncMixins();

    @Input
    @Optional
    public abstract Property<String> getMixinPlugin();

    @Input
    public abstract ListProperty<String> getMixinConfigs();

    @Input
    public abstract Property<Boolean> getCoremodEnabled();

    @Input
    public abstract Property<String> getCoremodPluginClassName();

    @Internal
    public abstract DirectoryProperty getAccessTransformerDirectory();

    @Internal
    public abstract ConfigurableFileCollection getResourceDirectories();

    @Internal
    public abstract ConfigurableFileCollection getJavaSourceDirectories();

    @Internal
    public abstract RegularFileProperty getReleaseWorkflow();

    @TaskAction
    public void diagnose() throws IOException {
        List<String> findings = new ArrayList<>();
        if ("modid".equalsIgnoreCase(getModId().get().trim())) {
            findings.add("Replace the example mod_id 'modid' in gradle.properties.");
        }
        if ("mod name".equalsIgnoreCase(getModName().get().trim())) {
            findings.add("Replace the example mod_name 'Mod Name' in gradle.properties.");
        }
        if (getTemplatePackage().get().toLowerCase(Locale.ROOT).startsWith("com.example")) {
            findings.add(
                    "Replace the example package '"
                            + getTemplatePackage().get()
                            + "' with your own package.");
        }

        if (getUseAccessTransformer().get()) {
            List<String> locations = getAccessTransformerLocations().get();
            if (locations.isEmpty()) {
                findings.add("Access transformers are enabled, but no locations are configured.");
            }
            Path resources = getAccessTransformerDirectory().get().getAsFile().toPath();
            for (String location : locations) {
                if (!Files.isRegularFile(resources.resolve(location))) {
                    findings.add(
                            "Configured access transformer '"
                                    + location
                                    + "' was not found under src/main/resources.");
                }
            }
        }

        if (getUseMixins().get()) {
            List<String> configs = getMixinConfigs().get();
            if (configs.isEmpty()) {
                findings.add("Mixins are enabled, but no mixin configs are configured.");
            }
            if (!getAutoSyncMixins().getOrElse(false)) {
                for (String config : configs) {
                    if (!existsInRoots(getResourceDirectories().getFiles(), config)) {
                        findings.add(
                                "Configured Mixin config '"
                                        + config
                                        + "' was not found in the main resources or resource templates. "
                                        + "Add it or run generateMixinJson.");
                    }
                }
            }
            String pluginClass = getMixinPlugin().getOrElse("").trim();
            if (!pluginClass.isEmpty()
                    && !existsInRoots(
                            getJavaSourceDirectories().getFiles(),
                            pluginClass.replace('.', File.separatorChar) + ".java")) {
                findings.add(
                        "Configured mixin_plugin '"
                                + pluginClass
                                + "' was not found in the main Java sources.");
            }
        }

        if (getCoremodEnabled().get()) {
            String className = getCoremodPluginClassName().get().trim();
            if (className.isEmpty()) {
                findings.add("Coremod is enabled, but coremod_plugin_class_name is empty.");
            } else if (!existsInRoots(
                    getJavaSourceDirectories().getFiles(),
                    className.replace('.', File.separatorChar) + ".java")) {
                findings.add(
                        "Coremod class '"
                                + className
                                + "' was not found in the main Java sources.");
            }
        }

        checkReleasePlaceholders(findings);
        if (findings.isEmpty()) {
            getLogger()
                    .lifecycle(
                            "Outlands Doctor: no template placeholders or missing enabled feature files found.");
            return;
        }

        getLogger().lifecycle("Outlands Doctor found {} item(s) to review:", findings.size());
        for (String finding : findings) {
            getLogger().lifecycle("  - {}", finding);
        }
    }

    private void checkReleasePlaceholders(List<String> findings) throws IOException {
        File workflow = getReleaseWorkflow().get().getAsFile();
        if (!workflow.isFile()) {
            return;
        }
        for (String line : Files.readAllLines(workflow.toPath())) {
            String value = line.trim().toLowerCase(Locale.ROOT);
            if (value.startsWith("modrinth-id:") && value.contains("placeholder")) {
                findings.add(
                        "Replace the Modrinth project ID placeholder in .github/workflows/ci.yml.");
            } else if (value.startsWith("curseforge-id:") && value.contains("placeholder")) {
                findings.add(
                        "Replace the CurseForge project ID placeholder in .github/workflows/ci.yml.");
            }
        }
    }
}
