package io.github.fubangkun.outlandsgradle.internal;

import java.io.InputStream;
import java.nio.file.Files;
import java.nio.file.Path;
import java.util.List;
import java.util.zip.ZipEntry;
import java.util.zip.ZipFile;
import java.util.zip.ZipOutputStream;
import org.gradle.api.DefaultTask;
import org.gradle.api.file.RegularFileProperty;
import org.gradle.api.tasks.*;

/**
 * Collects the MCP CSV files into a jar on the class path of a development run.
 *
 * <p>FML reads {@code methods.csv} and {@code fields.csv} from the class path to translate the
 * access transformers of mod files, which are written with SRG names, into the MCP names the
 * development run uses.
 */
@org.gradle.work.DisableCachingByDefault(because = "Small file copy with no value in caching")
public abstract class CreateMappingDataJarTask extends DefaultTask {
    @InputFile
    @PathSensitive(PathSensitivity.NONE)
    public abstract RegularFileProperty getMcpMappings();

    @OutputFile
    public abstract RegularFileProperty getOutputJar();

    @TaskAction
    public void create() throws Exception {
        Path output = getOutputJar().get().getAsFile().toPath();
        Path parent = output.getParent();
        if (parent != null) {
            Files.createDirectories(parent);
        }
        try (ZipFile source = new ZipFile(getMcpMappings().get().getAsFile());
                ZipOutputStream out = new ZipOutputStream(Files.newOutputStream(output))) {
            for (String name : List.of("methods.csv", "fields.csv", "params.csv")) {
                ZipEntry entry = source.getEntry(name);
                if (entry == null) {
                    continue;
                }
                out.putNextEntry(new ZipEntry(name));
                try (InputStream in = source.getInputStream(entry)) {
                    in.transferTo(out);
                }
                out.closeEntry();
            }
        }
    }
}
