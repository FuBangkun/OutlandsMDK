package io.github.fubangkun.outlandsgradle.internal;

import java.io.IOException;
import java.nio.charset.StandardCharsets;
import java.nio.file.Files;
import java.nio.file.Path;
import java.util.Map;
import java.util.regex.Matcher;
import java.util.regex.Pattern;
import org.gradle.api.DefaultTask;
import org.gradle.api.file.ConfigurableFileCollection;
import org.gradle.api.file.DirectoryProperty;
import org.gradle.api.provider.MapProperty;
import org.gradle.api.tasks.*;
import org.gradle.work.DisableCachingByDefault;

/**
 * Expands {@code {{ property }}} placeholders in {@code java-templates} and {@code
 * resources-templates}, similar to Blossom but implemented with the Gradle API only.
 */
@DisableCachingByDefault(because = "Expands template placeholders into generated sources.")
public abstract class ProcessTemplatesTask extends DefaultTask {
    private static final Pattern PLACEHOLDER = Pattern.compile("\\{\\{\\s*([a-zA-Z0-9_]+)\\s*}}");

    private static void clean(Path directory) throws IOException {
        if (!Files.exists(directory)) {
            return;
        }
        try (var files = Files.walk(directory)) {
            for (Path path :
                    (Iterable<Path>)
                            files.sorted(java.util.Comparator.reverseOrder())
                                            .filter(path -> !path.equals(directory))
                                    ::iterator) {
                Files.delete(path);
            }
        }
    }

    private static String expand(String template, Map<String, String> properties) {
        Matcher matcher = PLACEHOLDER.matcher(template);
        StringBuilder result = new StringBuilder();
        while (matcher.find()) {
            String value = properties.get(matcher.group(1));
            matcher.appendReplacement(
                    result, Matcher.quoteReplacement(value != null ? value : matcher.group()));
        }
        matcher.appendTail(result);
        return result.toString();
    }

    @InputFiles
    @PathSensitive(PathSensitivity.RELATIVE)
    public abstract ConfigurableFileCollection getSourceDirectories();

    @Input
    public abstract MapProperty<String, String> getTemplateProperties();

    @OutputDirectory
    public abstract DirectoryProperty getOutputDirectory();

    @TaskAction
    public void process() throws IOException {
        Map<String, String> properties = getTemplateProperties().get();
        Path output = getOutputDirectory().get().getAsFile().toPath();
        clean(output);
        Files.createDirectories(output);
        for (java.io.File sourceDirectory : getSourceDirectories().getFiles()) {
            Path sourceRoot = sourceDirectory.toPath();
            if (!Files.isDirectory(sourceRoot)) {
                continue;
            }
            try (var files = Files.walk(sourceRoot)) {
                for (Path source : (Iterable<Path>) files.filter(Files::isRegularFile)::iterator) {
                    Path target = output.resolve(sourceRoot.relativize(source).toString());
                    Files.createDirectories(target.getParent());
                    Files.writeString(
                            target,
                            expand(Files.readString(source, StandardCharsets.UTF_8), properties),
                            StandardCharsets.UTF_8);
                }
            }
        }
    }
}
