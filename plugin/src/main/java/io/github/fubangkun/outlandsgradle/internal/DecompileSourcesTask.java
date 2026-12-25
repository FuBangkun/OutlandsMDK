package io.github.fubangkun.outlandsgradle.internal;

import java.io.File;
import java.net.URL;
import javax.inject.Inject;
import org.gradle.api.DefaultTask;
import org.gradle.api.file.RegularFileProperty;
import org.gradle.api.model.ObjectFactory;
import org.gradle.api.tasks.InputFile;
import org.gradle.api.tasks.OutputFile;
import org.gradle.api.tasks.TaskAction;
import org.gradle.process.ExecOperations;
import org.gradle.work.DisableCachingByDefault;

/** Decompiles the MCP-named game jar with Vineflower so the IDE can open Minecraft sources. */
@DisableCachingByDefault(
        because =
                "Decompiles the MCP-named game jar with Vineflower so the IDE can open Minecraft sources.")
public abstract class DecompileSourcesTask extends DefaultTask {
    private static final String DECOMPILER_CLASS =
            "org.jetbrains.java.decompiler.main.decompiler.ConsoleDecompiler";

    /**
     * Vineflower is a runtime dependency of the plugin, so its jar is already on the plugin
     * classpath.
     */
    private static File decompilerJar() {
        try {
            URL location =
                    Class.forName(DECOMPILER_CLASS)
                            .getProtectionDomain()
                            .getCodeSource()
                            .getLocation();
            return new File(location.toURI());
        } catch (Exception exception) {
            throw new IllegalStateException("Vineflower is not on the plugin classpath", exception);
        }
    }

    @InputFile
    @org.gradle.api.tasks.PathSensitive(org.gradle.api.tasks.PathSensitivity.NONE)
    public abstract RegularFileProperty getInputJar();

    @OutputFile
    public abstract RegularFileProperty getOutputJar();

    @Inject
    protected abstract ExecOperations getExecOperations();

    @Inject
    protected abstract ObjectFactory getObjectFactory();

    @TaskAction
    public void decompile() {
        File input = getInputJar().get().getAsFile();
        File output = getOutputJar().get().getAsFile();
        if (output.exists() && !output.delete()) {
            throw new IllegalStateException("Could not delete " + output);
        }
        getExecOperations()
                .javaexec(spec -> {
                    spec.setClasspath(getObjectFactory().fileCollection().from(decompilerJar()));
                    spec.getMainClass().set(DECOMPILER_CLASS);
                    spec.args(
                            "-dgs=1",
                            "-din=1",
                            "-rbr=1",
                            "-rsy=1",
                            input.getAbsolutePath(),
                            output.getAbsolutePath());
                });
    }
}
