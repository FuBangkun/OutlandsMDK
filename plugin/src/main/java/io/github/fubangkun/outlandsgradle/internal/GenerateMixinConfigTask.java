package io.github.fubangkun.outlandsgradle.internal;

import java.io.IOException;
import java.nio.charset.StandardCharsets;
import java.nio.file.Files;
import java.nio.file.Path;
import org.gradle.api.DefaultTask;
import org.gradle.api.file.DirectoryProperty;
import org.gradle.api.provider.ListProperty;
import org.gradle.api.provider.Property;
import org.gradle.api.tasks.*;
import org.gradle.work.DisableCachingByDefault;

/**
 * Creates missing Mixin configuration files from the configured config list, similar to {@code
 * generateMixinJson} in the Outlands MDK templates.
 *
 * <p>No refmap is declared: there is no Mixin annotation processor here. The selectors of a mixin
 * are rewritten to SRG names when the jar is reobfuscated, which is what makes the refmap
 * unnecessary.
 */
@DisableCachingByDefault(because = "Generates a Mixin configuration file when it is missing.")
public abstract class GenerateMixinConfigTask extends DefaultTask {
    @Input
    public abstract ListProperty<String> getConfigs();

    @Input
    public abstract Property<String> getMixinPackage();

    @InputDirectory
    @PathSensitive(PathSensitivity.RELATIVE)
    public abstract DirectoryProperty getResourcesDirectory();

    @TaskAction
    public void generate() throws IOException {
        Path resources = getResourcesDirectory().get().getAsFile().toPath();
        for (String config : getConfigs().get()) {
            Path file = resources.resolve(config);
            if (Files.exists(file)) {
                continue;
            }
            Files.createDirectories(file.getParent());
            Files.writeString(file, json(), StandardCharsets.UTF_8);
            getLogger().lifecycle("Generated Mixin config: {}", file);
        }
    }

    private String json() {
        return "{\n"
                + "  \"package\": \""
                + getMixinPackage().get()
                + "\",\n"
                + "  \"required\": true,\n"
                + "  \"target\": \"@env(DEFAULT)\",\n"
                + "  \"minVersion\": \"0.8.7\",\n"
                + "  \"compatibilityLevel\": \"JAVA_25\",\n"
                + "  \"mixins\": [],\n"
                + "  \"server\": [],\n"
                + "  \"client\": [],\n"
                + "  \"setSourceFile\": true\n"
                + "}\n";
    }
}
