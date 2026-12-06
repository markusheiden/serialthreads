package org.serialthreads.transformer.classcache;

import org.jspecify.annotations.Nullable;
import org.objectweb.asm.Type;
import org.serialthreads.Executor;
import org.serialthreads.Interrupt;
import org.serialthreads.Interruptible;
import org.serialthreads.transformer.NotTransformableException;
import org.slf4j.Logger;
import org.slf4j.LoggerFactory;

import java.util.HashMap;
import java.util.HashSet;
import java.util.Map;
import java.util.Set;

import static java.util.Objects.requireNonNull;

/**
 * Class info for scanned classes.
 *
 * @param isInterface
 *         The class is an interface.
 * @param type
 *         ASM type representation for this class.
 * @param className
 *         (Internal) name of this class.
 * @param superClassName
 *         (Internal) name of direct super class. {@code null} for {@link Object}.
 * @param classes
 *         All super classes or interfaces this class extends or implements.
 * @param methods
 *         All methods of this class and its super classes.
 * @param fields
 *         All fields of this class and its super classes.
 * @param interruptible
 *         The class has at least one interruptible method.
 */
public record ClassInfo(
        boolean isInterface,
        Type type,
        String className,
        @Nullable Type superType,
        @Nullable String superClassName,
        Set<String> classes,
        Map<String, FieldInfo> fields,
        Map<String, MethodInfo> methods,
        boolean interruptible) {
    /**
     * Logger.
     */
    private static final Logger logger = LoggerFactory.getLogger(ClassInfo.class);

    private static final Type TYPE_EXECUTOR = Type.getType(Executor.class);
    private static final Type TYPE_INTERRUPTIBLE = Type.getType(Interruptible.class);
    private static final Type TYPE_INTERRUPT = Type.getType(Interrupt.class);

    /**
     * Canonical constructor: Copies the collections into immutable ones.
     */
    public ClassInfo {
        classes = Set.copyOf(classes);
        fields = Map.copyOf(fields);
        methods = Map.copyOf(methods);
    }

    /**
     * Constructor.
     *
     * @param isInterface
     *         Is this class an interface?
     * @param className
     *         Internal name of this class.
     * @param superClassName
     *         Internal name of the direct super class.
     * @param declaredMethods
     *         Methods directly defined in the class and their interruptible status.
     * @param declaredFields
     *         Fields directly defined in the class.
     */
    public ClassInfo(
            boolean isInterface, String className, @Nullable String superClassName,
            Map<String, MethodInfo> declaredMethods, Map<String, FieldInfo> declaredFields) {
        var anyMethodIsInterruptible = declaredMethods.values().stream()
                .anyMatch(method -> isInterruptible(method) || isInterrupt(method));

        for (var method : declaredMethods.values()) {
            if (isInterrupt(method) && !method.desc().equals("()V")) {
                throw new NotTransformableException(
                        "Interrupt method " + method.id() + " in class " + className +
                        " must not have parameters nor a return value");
            }
        }

        this(
                isInterface,
                Type.getObjectType(className),
                className,
                superClassName != null ? Type.getObjectType(superClassName) : null,
                superClassName,
                Set.of(className),
                declaredFields,
                declaredMethods,
                anyMethodIsInterruptible);
    }

    /**
     * Extends or implements this class the given super class or interface?.
     *
     * @param superClassName
     *         Name of super class to check.
     */
    public boolean hasSuperClass(String superClassName) {
        return classes.contains(superClassName);
    }

    /**
     * Is the given field of this class a final instance field?.
     * Such a field does not change anymore after the construction of its owner.
     *
     * @param fieldId
     *         Field ID = name + desc.
     */
    public boolean isFinalField(String fieldId) {
        var field = fields.get(fieldId);
        return field != null && field.isFinal() && !field.isStatic();
    }

    /**
     * Is the given method of this class an executor?.
     *
     * @param methodId
     *         Method ID = name + desc.
     */
    public boolean isExecutor(String methodId) {
        return methodInfo(methodId).hasAnnotation(TYPE_EXECUTOR);
    }

    /**
     * Is the given method of this class interruptible?.
     *
     * @param methodId
     *         Method ID = name + desc.
     */
    public boolean isInterruptible(String methodId) {
        return isInterruptible(methodInfo(methodId));
    }

    private static boolean isInterruptible(MethodInfo method) {
        return method.hasAnnotation(TYPE_INTERRUPTIBLE);
    }

    /**
     * Is the given method of this class an interrupt?.
     *
     * @param methodId
     *         Method ID = name + desc.
     */
    public boolean isInterrupt(String methodId) {
        return isInterrupt(methodInfo(methodId));
    }

    private static boolean isInterrupt(MethodInfo method) {
        return method.hasAnnotation(TYPE_INTERRUPT);
    }

    /**
     * Info for the given method.
     *
     * @param methodId
     *         Method ID = name + desc.
     */
    @Nullable MethodInfo getMethodInfo(String methodId) {
        return methods.get(methodId);
    }

    /**
     * Info for the given method, which has to exist.
     *
     * @param methodId
     *         Method ID = name + desc.
     */
    private MethodInfo methodInfo(String methodId) {
        return requireNonNull(getMethodInfo(methodId), () -> "Method %s of class %s".formatted(methodId, className));
    }

    /**
     * Merge interruptible status of a scanned class (classInfo) into the status of a subclass (this).
     *
     * @param classInfo
     *         Interruptible status of superclass.
     */
    ClassInfo merge(ClassInfo classInfo) {
        logger.debug("Merging interruptible status of class {} into status of class {}", classInfo.className(), className());

        var allClasses = new HashSet<>(classes);
        allClasses.addAll(classInfo.classes());

        var allFields = new HashMap<>(fields);
        classInfo.fields().forEach((fieldId, field) -> {
            // Private fields are not inherited. Fields of this class hide the fields of the super class.
            if (!field.isPrivate()) {
                allFields.putIfAbsent(fieldId, field);
            }
        });

        var allMethods = new HashMap<>(methods);
        classInfo.methods().forEach((methodId, method) -> {
            if (method.isPrivate() || method.isInitializer()) {
                // Private methods, constructors and class initializers are not inherited.
                return;
            }

            var ownerMethod = getMethodInfo(methodId);
            if (ownerMethod == null) {
                // Inherit the (immutable) method info.
                allMethods.put(methodId, method);
            } else if (method.isStatic() || ownerMethod.isStatic() || ownerMethod.isPrivate()) {
                // The method of this class does not override the method of the super class, it just hides it.
            } else if (isInterruptible(method) != isInterruptible(ownerMethod)) {
                throw new NotTransformableException(
                        "Interruptible status of method " + methodId + " in class " + className() +
                        " does not match its definition in the super class or interface " + classInfo.className());
            } else if (isInterrupt(method) != isInterrupt(ownerMethod)) {
                throw new NotTransformableException(
                        "Interrupt status of method " + methodId + " in class " + className() +
                        " does not match its definition in the super class or interface " + classInfo.className());
            }

            // Executor status need not be checked.
        });

        return new ClassInfo(
                isInterface,
                type,
                className,
                superType,
                superClassName,
                allClasses,
                allFields,
                allMethods,
                interruptible || classInfo.interruptible());
    }
}
