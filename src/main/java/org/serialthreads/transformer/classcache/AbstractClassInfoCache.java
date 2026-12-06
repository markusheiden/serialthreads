package org.serialthreads.transformer.classcache;

import org.jspecify.annotations.Nullable;
import org.objectweb.asm.ClassReader;
import org.objectweb.asm.Handle;
import org.objectweb.asm.Type;
import org.objectweb.asm.tree.ClassNode;
import org.objectweb.asm.tree.FieldInsnNode;
import org.objectweb.asm.tree.MethodInsnNode;
import org.objectweb.asm.tree.MethodNode;
import org.serialthreads.transformer.MissingClassException;
import org.slf4j.Logger;
import org.slf4j.LoggerFactory;

import java.io.IOException;
import java.util.ArrayDeque;
import java.util.Deque;
import java.util.List;
import java.util.Map;
import java.util.concurrent.ConcurrentHashMap;

import static org.objectweb.asm.ClassReader.SKIP_CODE;
import static org.objectweb.asm.ClassReader.SKIP_DEBUG;
import static org.objectweb.asm.ClassReader.SKIP_FRAMES;
import static org.objectweb.asm.Opcodes.H_INVOKEVIRTUAL;
import static org.objectweb.asm.Type.ARRAY;
import static org.objectweb.asm.Type.OBJECT;
import static org.serialthreads.transformer.code.MethodCode.methodName;

/**
 * Abstract implementation of a class info cache.
 */
public abstract class AbstractClassInfoCache implements IClassInfoCache {
    /**
     * Logger.
     */
    protected final Logger logger = LoggerFactory.getLogger(getClass());

    /**
     * Class loader to load class files.
     */
    protected final ClassLoader classLoader;

    /**
     * Classes with their information.
     * Concurrent, because classes may be loaded (and thus scanned) by concurrent threads.
     */
    private final Map<String, ClassInfo> classes = new ConcurrentHashMap<>();

    /**
     * Constructor.
     *
     * @param classLoader
     *         Class loader for loading classes.
     */
    protected AbstractClassInfoCache(ClassLoader classLoader) {
        this.classLoader = classLoader;
    }

    @Override
    public boolean isInterface(String className) {
        return getClassInfo(className).isInterface();
    }

    @Override
    public @Nullable Type getSuperClass(String className) {
        return getClassInfo(className).superType();
    }

    @Override
    public boolean hasSuperClass(String className, String superClassName) {
        var classType = Type.getObjectType(className);
        if (classType.getSort() == ARRAY) {
            return hasSuperClassArray(className, superClassName);
        }

        return getClassInfo(className).hasSuperClass(superClassName);
    }

    private boolean hasSuperClassArray(String className, String superClassName) {
        var classType = Type.getObjectType(className);
        var superClassType = Type.getObjectType(superClassName);

        if (superClassType.getSort() != ARRAY) {
            // Only possible non array super class is Object.
            return superClassType.equals(Type.getType(Object.class));
        }

        if (classType.getDimensions() != superClassType.getDimensions()) {
            // Arrays dimension mismatch.
            return false;
        }

        if (classType.getElementType().getSort() != OBJECT) {
            // Primitive arrays -> no inheritance.
            return classType.getElementType().equals(superClassType.getElementType());
        }

        // Non-primitive arrays with same dimension -> check inheritance relationship of element types.
        return hasSuperClass(classType.getElementType().getInternalName(), superClassType.getElementType().getInternalName());
    }

    @Override
    public boolean isExecutor(ClassNode clazz, MethodNode method) {
        return isExecutor(clazz.name, method.name, method.desc);
    }

    protected boolean isExecutor(String owner, String name, String desc) {
        if (owner.startsWith("[")) {
            // Arrays are no executors.
            return false;
        }

        var classInfo = getClassInfo(owner);
        var result = classInfo.isExecutor(name + desc);
        logger.debug("{} is {} executor", methodName(owner, name, desc), result ? "an" : "no");

        return result;
    }

    @Override
    public boolean isInterruptible(ClassNode owner, MethodNode method) {
        return isInterruptible(owner.name, method.name, method.desc);
    }

    @Override
    public boolean isInterruptible(MethodInsnNode method) {
        return isInterruptible(method.owner, method.name, method.desc);
    }

    @Override
    public boolean isInterruptible(Handle method) {
        if (method.getTag() < H_INVOKEVIRTUAL) {
            // Field handles (H_GETFIELD, H_GETSTATIC, H_PUTFIELD, H_PUTSTATIC) are not interruptible.
            return false;
        }

        return isInterruptible(method.getOwner(), method.getName(), method.getDesc());
    }

    @Override
    public boolean isInterruptible(String owner, String name, String desc) {
        if (owner.startsWith("[")) {
            // Arrays are not interruptible.
            return false;
        }
        if (isSignaturePolymorphic(owner)) {
            // Signature polymorphic methods are called with arbitrary descriptors and are not interruptible.
            return false;
        }

        var classInfo = getClassInfo(owner);
        var result = classInfo.isInterruptible(name + desc) || classInfo.isInterrupt(name + desc);
        logger.debug("{} is {} interruptible", methodName(owner, name, desc), result ? "" : "not");

        return result;
    }

    @Override
    public boolean isInterrupt(MethodInsnNode method) {
        return isInterrupt(method.owner, method.name, method.desc);
    }

    public boolean isInterrupt(String owner, String name, String desc) {
        if (owner.startsWith("[")) {
            // Arrays are not interruptible.
            return false;
        }
        if (isSignaturePolymorphic(owner)) {
            // Signature polymorphic methods are called with arbitrary descriptors and are not interruptible.
            return false;
        }

        var classInfo = getClassInfo(owner);
        var result = classInfo.isInterrupt(name + desc);
        logger.debug("{} is {} interrupt", methodName(owner, name, desc), result ? "an" : "no");

        return result;
    }

    @Override
    public boolean isInterruptible(Type type) {
        return getClassInfo(type.getInternalName()).interruptible();
    }

    @Override
    public boolean isFinalField(FieldInsnNode field) {
        return getClassInfo(field.owner).isFinalField(field.name + field.desc);
    }

    @Override
    public void addClassInfo(String className, byte[] byteCode) {
        // Scan not yet loaded class with ASM to avoid circular class loading.
        logger.debug("  Direct ASM scan of {}", className);
        var toProcess = new ArrayDeque<String>();
        var classInfo = process(scanClass(read(new ClassReader(byteCode)), toProcess), toProcess);
        classes.putIfAbsent(className, classInfo);
    }

    /**
     * Get class info for a class.
     *
     * @param className
     *         Internal name of class.
     * @return Class info.
     */
    protected ClassInfo getClassInfo(String className) {
        var classInfo = classes.get(className);
        if (classInfo == null) {
            // Concurrent threads may process the same class at once.
            // That just wastes some cycles, but is safe, because the resulting class infos are equivalent.
            // The first one wins.
            classInfo = process(className);
            var existing = classes.putIfAbsent(className, classInfo);
            if (existing != null) {
                classInfo = existing;
            }
        }

        return classInfo;
    }

    /**
     * Parse class and extract methods which are interruptible.
     *
     * @param owner
     *         Class to parse.
     */
    protected ClassInfo process(String owner) {
        logger.debug("Computing interruptible status for class {}", owner);

        try {
            var toProcess = new ArrayDeque<String>();
            return process(scan(owner, toProcess), toProcess);
        } catch (IOException e) {
            throw new MissingClassException("Referenced class " + owner + " not found", e);
        }
    }

    private ClassInfo process(ClassInfo result, Deque<String> toProcess) {
        while (!toProcess.isEmpty()) {
            var className = toProcess.pollFirst();
            if (!result.hasSuperClass(className)) {
                result = result.merge(getClassInfo(className));
            }
        }

        return result;
    }

    /**
     * Scan a given class for interruptible methods.
     * Does NOT do a deep scan!
     *
     * @param className
     *         Name of class to scan.
     * @param toProcess
     *         Further classes to scan, will be filled with super class and interfaces of scanned class.
     */
    protected abstract ClassInfo scan(String className, Deque<String> toProcess) throws IOException;

    /**
     * Read class info.
     *
     * @param reader
     *         Class reader with byte code.
     * @return Class info visitor.
     */
    protected ClassInfoVisitor read(ClassReader reader) {
        var classInfoVisitor = new ClassInfoVisitor();
        reader.accept(classInfoVisitor, SKIP_CODE | SKIP_DEBUG | SKIP_FRAMES);
        return classInfoVisitor;
    }

    /**
     * Scan class file.
     * Does NOT do a deep scan!
     * Uses ASM.
     *
     * @param className
     *         Name of class to scan.
     * @param toProcess
     *         Further classes to scan, will be filled with super class and interfaces of scanned class.
     * @return ClassInfo or {@code null}, if no class file could be found.
     */
    protected @Nullable ClassInfo scanClassFile(String className, Deque<String> toProcess) throws IOException {
        try (var classFile = classLoader.getResourceAsStream(className + ".class")) {
            if (classFile == null) {
                return null;
            }

            logger.debug("  Class file based ASM scan of {}", className);
            return scanClass(read(new ClassReader(classFile)), toProcess);
        }
    }

    /**
     * Scan class byte code.
     * Does NOT do a deep scan!
     * Uses ASM.
     *
     * @param classInfoVisitor
     *         Class info visitor with information about the class.
     * @param toProcess
     *         Classes to process.
     * @return ClassInfo.
     */
    protected ClassInfo scanClass(ClassInfoVisitor classInfoVisitor, Deque<String> toProcess) {
        var result = new ClassInfo(
                classInfoVisitor.isInterface(), classInfoVisitor.getClassName(), classInfoVisitor.getSuperClassName(),
                classInfoVisitor.getMethods(), classInfoVisitor.getFields());
        if (classInfoVisitor.getSuperClassName() != null) {
            // Check super classes always first.
            toProcess.addFirst(classInfoVisitor.getSuperClassName());
        }
        var interfaceNames = classInfoVisitor.getInterfaceNames();
        if (interfaceNames != null) {
            toProcess.addAll(List.of(interfaceNames));
        }

        return result;
    }

    /**
     * Does the class declare signature polymorphic methods?
     * Calls of these methods have descriptors which are not declared by the class.
     *
     * @param owner
     *         Internal name of the class.
     */
    private static boolean isSignaturePolymorphic(String owner) {
        return owner.equals("java/lang/invoke/MethodHandle") ||
               owner.equals("java/lang/invoke/VarHandle");
    }
}
