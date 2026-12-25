package io.github.fubangkun.outlandssugar.side;

import java.lang.annotation.ElementType;
import java.lang.annotation.Retention;
import java.lang.annotation.RetentionPolicy;
import java.lang.annotation.Target;

/**
 * Suppresses {@code verifyOutlandsSideCalls} for a class, method or constructor.
 *
 * <p>Use this only for intentional reflective entry points such as {@code @SidedProxy} targets that
 * a scanner cannot follow.
 */
@Target({ElementType.TYPE, ElementType.METHOD, ElementType.CONSTRUCTOR})
@Retention(RetentionPolicy.CLASS)
public @interface SuppressSideCheck {}
