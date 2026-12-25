package io.github.fubangkun.outlandsgradle.internal;

import java.nio.file.Path;
import org.gradle.api.DefaultTask;
import org.gradle.api.file.RegularFileProperty;
import org.gradle.api.tasks.InputFile;
import org.gradle.api.tasks.OutputFile;
import org.gradle.api.tasks.TaskAction;

/**
 * Builds the SRG -> MCP mapping file FML and Mixin use in a development run, by combining the SRG
 * member names found in the game jar with the CSV files from the MCP stable archive.
 */
@org.gradle.work.DisableCachingByDefault(
        because = "Network and jar preparation tasks are not cacheable")
public abstract class GenerateMappingsTask extends DefaultTask {
    @org.gradle.api.tasks.PathSensitive(org.gradle.api.tasks.PathSensitivity.NONE)
    @InputFile
    public abstract RegularFileProperty getSrgJar();

    @org.gradle.api.tasks.PathSensitive(org.gradle.api.tasks.PathSensitivity.NONE)
    @InputFile
    public abstract RegularFileProperty getMcpMappings();

    @OutputFile
    public abstract RegularFileProperty getSrgToMcpFile();

    @TaskAction
    public void generate() throws Exception {
        Path srgJar = getSrgJar().get().getAsFile().toPath();
        Path mcpZip = getMcpMappings().get().getAsFile().toPath();
        Path output = getSrgToMcpFile().get().getAsFile().toPath();
        MappingSet.load(srgJar, mcpZip).writeSrgToMcp(output);
        getLogger().info("Wrote SRG -> MCP mappings to {}", output);
    }
}
