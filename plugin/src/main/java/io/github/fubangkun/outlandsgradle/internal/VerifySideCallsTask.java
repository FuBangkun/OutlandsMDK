package io.github.fubangkun.outlandsgradle.internal;

import java.io.File;
import java.io.IOException;
import java.nio.charset.StandardCharsets;
import java.nio.file.Files;
import java.util.ArrayList;
import java.util.List;
import org.gradle.api.DefaultTask;
import org.gradle.api.GradleException;
import org.gradle.api.file.ConfigurableFileCollection;
import org.gradle.api.file.DirectoryProperty;
import org.gradle.api.file.RegularFileProperty;
import org.gradle.api.provider.Property;
import org.gradle.api.tasks.*;
import org.gradle.work.DisableCachingByDefault;

/**
 * Verifies that common code does not reference client-only or server-only symbols.
 *
 * <p>The task runs after {@code compileJava} and builds a cached symbol index from the MCP-named
 * game jar, remapped mod dependencies and the project's own classes before scanning method bodies.
 */
@DisableCachingByDefault(
        because =
                "Scans project classes for cross-side calls; results depend on external tooling state.")
public abstract class VerifySideCallsTask extends DefaultTask {
    @InputFiles
    @SkipWhenEmpty
    @PathSensitive(PathSensitivity.RELATIVE)
    public abstract ConfigurableFileCollection getClassesDirectories();

    @InputFiles
    @PathSensitive(PathSensitivity.NONE)
    public abstract ConfigurableFileCollection getSymbolJars();

    @Input
    public abstract Property<String> getMode();

    @Internal
    public abstract DirectoryProperty getBuildDirectory();

    @OutputFile
    public abstract RegularFileProperty getReportFile();

    @TaskAction
    public void verify() throws Exception {
        String mode = getMode().getOrElse("error").toLowerCase(java.util.Locale.ROOT);
        if ("off".equals(mode)) {
            getLogger().lifecycle("Side call check is disabled (side_check_mode=off).");
            writeReport(List.of());
            return;
        }

        List<File> inputs = new ArrayList<>(getSymbolJars().getFiles());
        inputs.addAll(getClassesDirectories().getFiles());
        File cache = getBuildDirectory().file("outlands/side-symbols.txt").get().getAsFile();
        SideSymbolIndex index = SideSymbolIndex.loadOrBuild(inputs, cache, getLogger());

        List<SideCallScanner.Violation> violations = new ArrayList<>();
        for (File directory : getClassesDirectories().getFiles()) {
            violations.addAll(new SideCallScanner(index).scan(directory.toPath()));
        }
        writeReport(violations.stream().map(SideCallScanner.Violation::toString).toList());

        if (violations.isEmpty()) {
            getLogger().lifecycle("Side call check passed ({} symbols indexed).", inputs.size());
            return;
        }
        StringBuilder message =
                new StringBuilder("Found ")
                        .append(violations.size())
                        .append(" cross-side reference(s):\n");
        for (SideCallScanner.Violation violation : violations) {
            message.append("  - ").append(violation).append('\n');
        }
        if ("warn".equals(mode)) {
            getLogger().warn(message.toString());
        } else {
            throw new GradleException(
                    message
                            + "Fix the references above, isolate them in a "
                            + "client/server class, or suppress a deliberate reflective entry point with "
                            + "@SuppressSideCheck.");
        }
    }

    private void writeReport(List<String> lines) throws IOException {
        File report = getReportFile().get().getAsFile();
        File parent = report.getParentFile();
        if (parent != null) {
            Files.createDirectories(parent.toPath());
        }
        Files.write(report.toPath(), lines, StandardCharsets.UTF_8);
    }
}
