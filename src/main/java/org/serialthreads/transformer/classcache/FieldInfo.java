package org.serialthreads.transformer.classcache;

import static org.objectweb.asm.Opcodes.ACC_FINAL;
import static org.objectweb.asm.Opcodes.ACC_PRIVATE;
import static org.objectweb.asm.Opcodes.ACC_STATIC;

/**
 * Field info for fields of scanned classes.
 * Immutable.
 *
 * @param access
 *         Access flags of field.
 * @param name
 *         Name of field.
 * @param desc
 *         Field descriptor.
 */
public record FieldInfo(int access, String name, String desc) {
    /**
     * ID of field: name + desc.
     */
    public String id() {
        return name + desc;
    }

    /**
     * Is this field private?
     */
    public boolean isPrivate() {
        return (access & ACC_PRIVATE) != 0;
    }

    /**
     * Is this field static?
     */
    public boolean isStatic() {
        return (access & ACC_STATIC) != 0;
    }

    /**
     * Is this field final?
     */
    public boolean isFinal() {
        return (access & ACC_FINAL) != 0;
    }

    @Override
    public String toString() {
        return "Field info " + id();
    }
}
