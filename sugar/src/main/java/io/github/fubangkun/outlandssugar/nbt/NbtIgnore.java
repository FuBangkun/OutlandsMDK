package io.github.fubangkun.outlandssugar.nbt;

import java.lang.annotation.ElementType;
import java.lang.annotation.Retention;
import java.lang.annotation.RetentionPolicy;
import java.lang.annotation.Target;

/** Excludes a field from NBT serialization, like {@code transient} but explicit. */
@Target(ElementType.FIELD)
@Retention(RetentionPolicy.CLASS)
public @interface NbtIgnore {}
