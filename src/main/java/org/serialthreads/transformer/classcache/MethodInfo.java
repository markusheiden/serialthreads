package org.serialthreads.transformer.classcache;

import org.objectweb.asm.Type;

import java.util.Set;

import static org.objectweb.asm.Opcodes.ACC_PRIVATE;
import static org.objectweb.asm.Opcodes.ACC_STATIC;

/**
 * Method info for methods of scanned classes.
 * Immutable.
 *
 * @param access
 *         Access flags of method.
 * @param name
 *         Name of method.
 * @param desc
 *         Method descriptor.
 * @param annotations
 *         Types of the annotations of this method.
 */
public record MethodInfo(int access, String name, String desc, Set<Type> annotations) {
    /**
     * Constructor.
     */
    public MethodInfo {
        annotations = Set.copyOf(annotations);
    }

    /**
     * ID of method: name + desc.
     */
    public String id() {
        return name + desc;
    }

    /**
     * Is this method private?
     */
    public boolean isPrivate() {
        return (access & ACC_PRIVATE) != 0;
    }

    /**
     * Is this method static?
     */
    public boolean isStatic() {
        return (access & ACC_STATIC) != 0;
    }

    /**
     * Is this method a constructor or a class initializer?
     */
    public boolean isInitializer() {
        return name.startsWith("<");
    }

    /**
     * Is this method annotated with a given type of annotation?
     *
     * @param annotationType
     *         Type of annotation.
     */
    public boolean hasAnnotation(Type annotationType) {
        return annotations.contains(annotationType);
    }

    @Override
    public String toString() {
        return "Method info " + id();
    }
}
