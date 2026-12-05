package com.fubangkun.outlandssugar.registry;

import java.lang.annotation.ElementType;
import java.lang.annotation.Retention;
import java.lang.annotation.RetentionPolicy;
import java.lang.annotation.Target;

/**
 * Registers an {@code IForgeRegistryEntry} field during the matching Forge registry event.
 *
 * <p>Applied to a {@code public static final} field, the field is registered with the name derived
 * from {@link #value()} or from the field name in lower snake case. Applied to a class, every
 * {@code public static final} field of a registry-entry type is registered with that class's
 * settings; use {@link Skip} to opt a field out.
 *
 * <p>The generated {@code AutoRegistries} and {@code AutoClientRegistries} classes live in the
 * package passed through {@code -Aoutlands.registerPackage}.
 */
@Target({ElementType.FIELD, ElementType.TYPE})
@Retention(RetentionPolicy.CLASS)
public @interface AutoRegister {
    /**
     * The registry name. When blank, the field name is converted to lower snake case.
     */
    String value() default "";

    /**
     * For {@code Block} fields, also register an {@code ItemBlock} during the item event.
     */
    boolean itemBlock() default true;

    /**
     * For {@code Item} fields and blocks with an item form, bind the default inventory model.
     */
    boolean model() default true;

    /**
     * Excludes a field from a class annotated with {@link AutoRegister}.
     */
    @Target(ElementType.FIELD)
    @Retention(RetentionPolicy.CLASS)
    @interface Skip {
    }
}
