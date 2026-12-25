package io.github.fubangkun.outlandssugar.nbt;

/** Storage format for enum-valued {@link NbtField}s. */
public enum EnumFormat {
    /** Store the enum constant name as a string (the default, backward-compatible format). */
    NAME,
    /** Store the enum ordinal as an integer, with bounds-safe loading. */
    ORDINAL
}
