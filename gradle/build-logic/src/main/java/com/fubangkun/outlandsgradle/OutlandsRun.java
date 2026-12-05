package com.fubangkun.outlandsgradle;

import org.gradle.api.Named;
import org.gradle.api.file.DirectoryProperty;
import org.gradle.api.provider.ListProperty;
import org.gradle.api.provider.MapProperty;
import org.gradle.api.provider.Property;

import javax.annotation.Nonnull;

/**
 * A single run configuration (client or server) launched against the Outlands runtime.
 */
public abstract class OutlandsRun implements Named {
    private final String name;

    @javax.inject.Inject
    public OutlandsRun(String name) {
        this.name = name;
    }

    @Override
    public final @Nonnull String getName() {
        return name;
    }

    @Override
    public final boolean equals(Object other) {
        if (this == other) {
            return true;
        }
        return other instanceof OutlandsRun run && name.equals(run.name);
    }

    @Override
    public final int hashCode() {
        return name.hashCode();
    }

    /**
     * Either {@code client} or {@code server}.
     */
    public abstract Property<String> getType();

    public abstract Property<String> getUsername();

    public abstract Property<String> getAccessToken();

    public abstract Property<String> getUuid();

    /**
     * JVM arguments of the run. The plugin starts the JVM with {@code -Xmx2G} and passes this
     * list after it, followed by the {@code extra_jvm_args} build property.
     */
    public abstract ListProperty<String> getJvmArgs();

    public abstract ListProperty<String> getProgramArgs();

    public abstract MapProperty<String, String> getSystemProperties();

    public abstract DirectoryProperty getGameDirectory();
}
