package io.github.fubangkun.outlandssugar.nbt;

import java.lang.annotation.ElementType;
import java.lang.annotation.Retention;
import java.lang.annotation.RetentionPolicy;
import java.lang.annotation.Target;

/** Configures a serialized field or record component. */
@Target({ElementType.FIELD, ElementType.RECORD_COMPONENT})
@Retention(RetentionPolicy.CLASS)
public @interface NbtField {
    /** The NBT key. When blank, the field or component name is used. */
    String value() default "";

    /** When true (the default), a missing key leaves the field's current value untouched. */
    boolean optional() default true;

    /**
     * Storage format for enum-valued fields. Defaults to {@link EnumFormat#NAME} so existing
     * persisted data keeps its string representation.
     */
    EnumFormat enumFormat() default EnumFormat.NAME;
}
