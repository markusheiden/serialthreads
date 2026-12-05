package org.serialthreads.agent;

import org.junit.jupiter.api.extension.ExtendWith;
import org.serialthreads.transformer.Strategies;

import java.lang.annotation.ElementType;
import java.lang.annotation.Inherited;
import java.lang.annotation.Retention;
import java.lang.annotation.RetentionPolicy;
import java.lang.annotation.Target;

/**
 * Transformation parameters.
 */
@Target(ElementType.TYPE)
@Retention(RetentionPolicy.RUNTIME)
@Inherited
@ExtendWith(TransformingExtension.class)
public @interface Transform {
    /**
     * Name of the transformation strategy, see {@link Strategies#byName(String)}, e.g. "FREQUENT5".
     * Empty (the default) for {@link Strategies#DEFAULT}.
     */
    String strategy() default "";

    /**
     * Prefixes of classes to transform. "org.serialthreads." will always be added.
     */
    String[] classPrefixes() default {};
}
