package io.github.fubangkun.outlandsgradle.internal;

import java.io.IOException;
import java.nio.charset.StandardCharsets;
import java.nio.file.Files;
import java.nio.file.Path;
import java.util.List;
import org.gradle.api.DefaultTask;
import org.gradle.api.file.DirectoryProperty;
import org.gradle.api.provider.ListProperty;
import org.gradle.api.provider.Property;
import org.gradle.api.tasks.*;
import org.gradle.work.DisableCachingByDefault;

/**
 * Writes {@code mcmod.info} and {@code pack.mcmeta} from the build properties.
 *
 * <p>Both files are derived entirely from {@code gradle.properties} and the access-transformer,
 * coremod and Mixin values the plugin already computed, so the template does not ship them. A
 * hand-written file at the same path under {@code src/main/resources} takes precedence and is left
 * untouched, which keeps custom JSON fields possible.
 */
@DisableCachingByDefault(because = "Writes mcmod.info and pack.mcmeta from build properties.")
public abstract class GenerateModMetadataTask extends DefaultTask {
    private static String value(Property<String> property) {
        return property.getOrElse("");
    }

    private static String quote(String value) {
        StringBuilder result = new StringBuilder("\"");
        for (int i = 0; i < value.length(); i++) {
            char character = value.charAt(i);
            switch (character) {
                case '\\' -> result.append("\\\\");
                case '"' -> result.append("\\\"");
                case '\n' -> result.append("\\n");
                case '\r' -> result.append("\\r");
                case '\t' -> result.append("\\t");
                default -> result.append(character);
            }
        }
        return result.append('"').toString();
    }

    @Input
    public abstract Property<String> getModId();

    @Input
    public abstract Property<String> getModName();

    @Input
    public abstract Property<String> getModVersion();

    @Input
    @Optional
    public abstract Property<String> getModDescription();

    @Input
    public abstract ListProperty<String> getAuthors();

    @Input
    @Optional
    public abstract Property<String> getCredits();

    @Input
    @Optional
    public abstract Property<String> getUrl();

    @Input
    @Optional
    public abstract Property<String> getUpdateJson();

    @Input
    @Optional
    public abstract Property<String> getLogoPath();

    @Input
    @Optional
    public abstract Property<String> getLicense();

    @Input
    @Optional
    public abstract Property<String> getIssueTracker();

    @Input
    @Optional
    public abstract Property<String> getIconItem();

    @Input
    @Optional
    public abstract Property<String> getIconPath();

    @Input
    @Optional
    public abstract Property<String> getBackgroundPath();

    @Input
    public abstract ListProperty<String> getAccessTransformers();

    @Input
    @Optional
    public abstract Property<String> getCoremodClass();

    @Input
    public abstract Property<Boolean> getAlsoMod();

    @Input
    public abstract ListProperty<String> getMixins();

    /** The project's own resources directory, checked for hand-written overrides. */
    @InputDirectory
    @Optional
    @PathSensitive(PathSensitivity.RELATIVE)
    public abstract DirectoryProperty getManualResourcesDirectory();

    @OutputDirectory
    public abstract DirectoryProperty getOutputDirectory();

    @TaskAction
    public void generate() throws IOException {
        Path output = getOutputDirectory().get().getAsFile().toPath();
        Files.createDirectories(output);
        Files.deleteIfExists(output.resolve("mcmod.info"));
        Files.deleteIfExists(output.resolve("pack.mcmeta"));

        Path manual =
                getManualResourcesDirectory().isPresent()
                        ? getManualResourcesDirectory().get().getAsFile().toPath()
                        : null;
        if (manual != null && Files.isRegularFile(manual.resolve("mcmod.info"))) {
            getLogger().info("Keeping the hand-written src/main/resources/mcmod.info.");
        } else {
            Files.writeString(output.resolve("mcmod.info"), mcmodInfo(), StandardCharsets.UTF_8);
        }
        if (manual != null && Files.isRegularFile(manual.resolve("pack.mcmeta"))) {
            getLogger().info("Keeping the hand-written src/main/resources/pack.mcmeta.");
        } else {
            Files.writeString(output.resolve("pack.mcmeta"), packMcmeta(), StandardCharsets.UTF_8);
        }
    }

    private String mcmodInfo() {
        String modId = getModId().get();
        return "{\n"
                + "  \"modList\": [\n"
                + "    {\n"
                + "      \"modid\": "
                + quote(modId)
                + ",\n"
                + "      \"name\": "
                + quote(getModName().get())
                + ",\n"
                + "      \"version\": "
                + quote(getModVersion().get())
                + ",\n"
                + "      \"mcversion\": \"1.12.2\",\n"
                + "      \"description\": "
                + quote(value(getModDescription()))
                + ",\n"
                + "      \"authorList\": ["
                + joinAuthors()
                + "],\n"
                + "      \"credits\": "
                + quote(value(getCredits()))
                + ",\n"
                + "      \"url\": "
                + quote(value(getUrl()))
                + ",\n"
                + "      \"updateJSON\": "
                + quote(value(getUpdateJson()))
                + ",\n"
                + "      \"logoFile\": "
                + quote(value(getLogoPath()))
                + ",\n"
                + "      \"modProperties\": {\n"
                + "        \"license\": "
                + quote(value(getLicense()))
                + ",\n"
                + "        \"issueTrackerUrl\": "
                + quote(value(getIssueTracker()))
                + ",\n"
                + "        \"iconItem\": "
                + quote(value(getIconItem()))
                + ",\n"
                + "        \"iconFile\": "
                + quote(value(getIconPath()))
                + ",\n"
                + "        \"backgroundFile\": "
                + quote(value(getBackgroundPath()))
                + "\n"
                + "      }\n"
                + "    }\n"
                + "  ],\n"
                + "  \"jar\": {\n"
                + "    \"schemaVersion\": 1,\n"
                + "    \"license\": "
                + quote(value(getLicense()))
                + ",\n"
                + "    \"at\": "
                + array(getAccessTransformers().getOrElse(List.of()))
                + ",\n"
                + "    \"coremod\": "
                + coremodJson()
                + ",\n"
                + "    \"alsoMod\": "
                + getAlsoMod().getOrElse(true)
                + ",\n"
                + "    \"mixins\": "
                + mixinsJson()
                + "\n"
                + "  }\n"
                + "}\n";
    }

    private String packMcmeta() {
        return "{\n"
                + "  \"pack\": {\n"
                + "    \"description\": "
                + quote(getModName().get() + " Resources")
                + ",\n"
                + "    \"pack_format\": 3\n"
                + "  }\n"
                + "}\n";
    }

    private String joinAuthors() {
        List<String> authors = getAuthors().getOrElse(List.of());
        StringBuilder result = new StringBuilder();
        for (int i = 0; i < authors.size(); i++) {
            if (i > 0) {
                result.append(", ");
            }
            result.append(quote(authors.get(i)));
        }
        return result.toString();
    }

    private String array(List<String> values) {
        StringBuilder result = new StringBuilder("[");
        for (int i = 0; i < values.size(); i++) {
            if (i > 0) {
                result.append(", ");
            }
            result.append(quote(values.get(i)));
        }
        return result.append(']').toString();
    }

    private String coremodJson() {
        String coremod = getCoremodClass().getOrElse("").trim();
        return coremod.isEmpty() ? "null" : quote(coremod);
    }

    private String mixinsJson() {
        List<String> configs = getMixins().getOrElse(List.of());
        StringBuilder result = new StringBuilder("[");
        for (int i = 0; i < configs.size(); i++) {
            if (i > 0) {
                result.append(", ");
            }
            result.append("{\"config\": ").append(quote(configs.get(i))).append('}');
        }
        return result.append(']').toString();
    }
}
