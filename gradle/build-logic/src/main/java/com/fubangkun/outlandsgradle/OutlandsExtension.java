package com.fubangkun.outlandsgradle;

import org.gradle.api.NamedDomainObjectContainer;
import org.gradle.api.file.ConfigurableFileCollection;
import org.gradle.api.file.DirectoryProperty;
import org.gradle.api.model.ObjectFactory;
import org.gradle.api.provider.ListProperty;
import org.gradle.api.provider.Property;

import javax.inject.Inject;

/**
 * {@code outlands { ... }} configuration.
 */
public abstract class OutlandsExtension {
    public static final String DEFAULT_VERSION = "2026.12.11-2";
    public static final String DEFAULT_MCP_MAPPINGS = "de.oceanlabs.mcp:mcp_stable:39-1.12@zip";

    private final NamedDomainObjectContainer<OutlandsRun> runs;

    @Inject
    public OutlandsExtension(ObjectFactory objects) {
        this.runs = objects.domainObjectContainer(OutlandsRun.class, name -> objects.newInstance(OutlandsRun.class, name));
        getDownloadAssets().convention(true);
        getAssetIndex().convention("1.12");
    }

    /**
     * Outlands loader version, for example {@code 2026.12.11-2}.
     */
    public abstract Property<String> getVersion();

    /**
     * Mod id used to group the project's classes and resources for FML discovery.
     */
    public abstract Property<String> getModId();

    /**
     * MCP stable mapping archive used for SRG -> MCP names.
     */
    public abstract Property<String> getMcpMappings();

    /**
     * Access transformer configuration files. Entries are written with MCP member names; the
     * plugin maps them to SRG when it prepares the game jar for a development run and when it
     * reobfuscates the mod jar.
     */
    public abstract ConfigurableFileCollection getAccessTransformers();

    /**
     * Mixin configurations passed to the development runtime.
     */
    public abstract ListProperty<String> getMixinConfigs();

    /**
     * Asset index identifier passed to the game.
     */
    public abstract Property<String> getAssetIndex();

    /**
     * Root directory of the downloaded asset repository. The plugin's convention is a directory
     * in the Gradle user home, shared by every project built against the game.
     */
    public abstract DirectoryProperty getAssetsDirectory();

    /**
     * Whether the plugin should download the 1.12 asset index and objects.
     */
    public abstract Property<Boolean> getDownloadAssets();

    public NamedDomainObjectContainer<OutlandsRun> getRuns() {
        return runs;
    }
}
