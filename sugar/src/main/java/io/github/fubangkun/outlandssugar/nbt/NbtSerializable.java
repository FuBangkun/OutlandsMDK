package io.github.fubangkun.outlandssugar.nbt;

import java.lang.annotation.ElementType;
import java.lang.annotation.Retention;
import java.lang.annotation.RetentionPolicy;
import java.lang.annotation.Target;

/**
 * Generates a same-package {@code <ClassName>Nbt} helper with NBT read and write methods.
 *
 * <p>For a class the helper exposes {@code write(target, nbt)} and {@code read(target, nbt)}; for a
 * record it exposes {@code toNbt(value)} and {@code fromNbt(nbt)}. Being generated in the same
 * package lets the helper use package-private and protected fields.
 */
@Target(ElementType.TYPE)
@Retention(RetentionPolicy.CLASS)
public @interface NbtSerializable {
    /**
     * When true, only fields annotated with {@link NbtField} are serialized. Otherwise every
     * non-static, non-transient field is included unless marked {@link NbtIgnore}.
     */
    boolean optIn() default false;
}
