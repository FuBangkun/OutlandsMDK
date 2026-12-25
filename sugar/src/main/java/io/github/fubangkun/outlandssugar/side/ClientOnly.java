package io.github.fubangkun.outlandssugar.side;

import java.lang.annotation.ElementType;
import java.lang.annotation.Retention;
import java.lang.annotation.RetentionPolicy;
import java.lang.annotation.Target;

/**
 * Marks a class, method or field as client-only for the compile-time side check.
 *
 * <p>References to client-only code from a common context are reported by {@code
 * verifyOutlandsSideCalls}.
 */
@Target({ElementType.TYPE, ElementType.METHOD, ElementType.CONSTRUCTOR, ElementType.FIELD})
@Retention(RetentionPolicy.CLASS)
public @interface ClientOnly {}
