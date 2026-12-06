package org.serialthreads.transformer.classcache;

import org.jspecify.annotations.Nullable;
import org.objectweb.asm.ClassVisitor;
import org.objectweb.asm.FieldVisitor;
import org.objectweb.asm.MethodVisitor;

import java.util.Map;
import java.util.TreeMap;

import static java.util.Objects.requireNonNull;
import static org.objectweb.asm.Opcodes.ACC_INTERFACE;
import static org.objectweb.asm.Opcodes.ASM9;

/**
 * Visitor which checks all methods for the presence of the @Interruptible annotation and collects all fields.
 */
public class ClassInfoVisitor extends ClassVisitor {
    private boolean isInterface;
    // Are set by visit(), which is called first.
    private @Nullable String className;
    private @Nullable String superClassName;
    private String @Nullable [] interfaceNames;

    private final Map<String, MethodInfo> methods;
    private final Map<String, FieldInfo> fields;

    public ClassInfoVisitor() {
        super(ASM9);

        this.methods = new TreeMap<>();
        this.fields = new TreeMap<>();
    }

    @Override
    public void visit(int version, int access, String name, @Nullable String signature, @Nullable String superName, String @Nullable [] interfaces) {
        super.visit(version, access, name, signature, superName, interfaces);

        isInterface = (access & ACC_INTERFACE) != 0;
        className = name;
        superClassName = superName;
        interfaceNames = interfaces;
    }

    @Override
    public @Nullable FieldVisitor visitField(int access, String name, String desc, @Nullable String signature, @Nullable Object value) {
        var info = new FieldInfo(access, name, desc);
        fields.put(info.id(), info);
        return null;
    }

    @Override
    public MethodVisitor visitMethod(int access, String name, String desc, String signature, String[] exceptions) {
        return new MethodInfoVisitor(access, name, desc, methods);
    }

    public boolean isInterface() {
        return isInterface;
    }

    public String getClassName() {
        return requireNonNull(className, "Class has not been visited");
    }

    public @Nullable String getSuperClassName() {
        return superClassName;
    }

    public String @Nullable [] getInterfaceNames() {
        return interfaceNames;
    }

    public Map<String, MethodInfo> getMethods() {
        return methods;
    }

    public Map<String, FieldInfo> getFields() {
        return fields;
    }
}
