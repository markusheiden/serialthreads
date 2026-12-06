package org.serialthreads.transformer.analyzer;

import org.jspecify.annotations.Nullable;
import org.objectweb.asm.Type;
import org.objectweb.asm.tree.AbstractInsnNode;
import org.objectweb.asm.tree.FieldInsnNode;
import org.objectweb.asm.tree.analysis.AnalyzerException;
import org.objectweb.asm.tree.analysis.BasicValue;
import org.objectweb.asm.tree.analysis.SimpleVerifier;
import org.serialthreads.transformer.classcache.IClassInfoCache;

import java.util.List;

import static com.github.cowwoc.requirements10.java.DefaultJavaValidators.requireThat;
import static org.objectweb.asm.tree.analysis.BasicValue.UNINITIALIZED_VALUE;
import static org.serialthreads.transformer.analyzer.ExtendedValue.fieldOfThis;

/**
 * Verifier which can merge extended values.
 */
public class ExtendedVerifier extends SimpleVerifier {
    /**
     * The class that is verified.
     */
    private final Type currentClass;

    /**
     * The super class of the class that is verified.
     */
    private final Type currentSuperClass;

    /**
     * The interfaces implemented by the class that is verified.
     */
    private final List<Type> currentClassInterfaces;

    /**
     * If the class that is verified is an interface.
     */
    private final boolean isInterface;

    /**
     * Class info cache to look up references.
     */
    private final IClassInfoCache classInfoCache;

    /**
     * Constructs a new {@link ExtendedVerifier} to verify a specific class. This
     * class will not be loaded into the JVM since it may be incorrect.
     *
     * @param classInfoCache
     *         Class info cache.
     * @param currentClass
     *         The class that is verified.
     * @param currentSuperClass
     *         The super class of the class that is verified.
     * @param currentClassInterfaces
     *         The interfaces implemented by the class that is verified.
     * @param isInterface
     *         If the class that is verified is an interface.
     */
    public ExtendedVerifier(
            IClassInfoCache classInfoCache,
            Type currentClass,
            Type currentSuperClass,
            List<Type> currentClassInterfaces,
            boolean isInterface) {
        super(ASM9, currentClass, currentSuperClass, currentClassInterfaces, isInterface);

        this.currentClass = currentClass;
        this.currentSuperClass = currentSuperClass;
        this.currentClassInterfaces = currentClassInterfaces;
        this.isInterface = isInterface;
        this.classInfoCache = classInfoCache;
    }

    @Override
    public BasicValue unaryOperation(AbstractInsnNode insn, BasicValue value) throws AnalyzerException {
        var result = super.unaryOperation(insn, value);
        if (insn.getOpcode() == GETFIELD && insn instanceof FieldInsnNode field && isFinalFieldOfThis(field, value)) {
            // A final field of "this" cannot change, so its value can be loaded again instead of being saved.
            return fieldOfThis(result.getType(), new FinalField(field.owner, field.name, field.desc));
        }

        return result;
    }

    private boolean isFinalFieldOfThis(FieldInsnNode field, BasicValue owner) {
        return owner instanceof ExtendedValue extendedOwner && extendedOwner.isThis() &&
               classInfoCache.isFinalField(field.owner, field.name, field.desc);
    }

    @Override
    public BasicValue merge(BasicValue v, BasicValue w) {
        var result = super.merge(v, w);
        if (result.equals(UNINITIALIZED_VALUE)) {
            // Return uninitialized value.
            return result;
        }

        requireThat(v, "v").isNotEqualTo(UNINITIALIZED_VALUE);
        requireThat(w, "w").isNotEqualTo(UNINITIALIZED_VALUE);

        var ev = (ExtendedValue) v;
        var ew = (ExtendedValue) w;
        if (!ev.equals(ew)) {
            // The types or the extended attributes differ -> create new value with the merged type and attributes.
            return ev.merge(result.getType(), ew);
        }

        // The value and its locals have not been changed.
        return result;
    }

    @Override
    protected boolean isInterface(Type t) {
        if (t.equals(currentClass)) {
            return isInterface;
        }
        return classInfoCache.isInterface(t.getInternalName());
    }

    @Override
    protected @Nullable Type getSuperClass(Type t) {
        if (t.equals(currentClass)) {
            return currentSuperClass;
        }

        return classInfoCache.getSuperClass(t.getInternalName());
    }

    @Override
    protected boolean isAssignableFrom(Type t, Type u) {
        if (t.equals(u)) {
            return true;
        }
        if (u.equals(currentClass)) {
            if (isAssignableFrom(t, currentSuperClass)) {
                return true;
            }
            for (var v : currentClassInterfaces) {
                if (isAssignableFrom(t, v)) {
                    return true;
                }
            }
            return false;
        }
        return classInfoCache.hasSuperClass(u.getInternalName(), t.getInternalName());
    }

    @Override
    protected Class<?> getClass(Type t) {
        throw new UnsupportedOperationException("Classes should be loaded via the class info cache");
    }
}
