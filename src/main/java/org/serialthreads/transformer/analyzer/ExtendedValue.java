package org.serialthreads.transformer.analyzer;

import org.jspecify.annotations.Nullable;
import org.objectweb.asm.Type;
import org.objectweb.asm.tree.analysis.BasicValue;

import java.util.HashSet;
import java.util.Objects;
import java.util.Set;
import java.util.SortedSet;
import java.util.TreeSet;

import static com.github.cowwoc.requirements10.java.DefaultJavaValidators.requireThat;
import static java.util.Collections.unmodifiableSortedSet;
import static java.util.Objects.hash;

/**
 * Extended value.
 * A basic value which - besides the type - can additionally hold,
 * whether the value is constant, which locals hold the value too and
 * whether the value is "this" or has been loaded from a final field of "this".
 */
public final class ExtendedValue extends BasicValue {
    /**
     * Constant for not constant values.
     */
    private static final Object NOT_CONSTANT = new Object() {
        @Override
        public String toString() {
            return "NOT_CONSTANT";
        }
    };

    /**
     * Constant value.
     */
    private final @Nullable Object constant;

    /**
     * The locals this value is held in too.
     */
    private final SortedSet<Integer> locals;

    /**
     * Is the value "this" or has it been loaded from a final field of "this"?
     * These values cannot change, so they can be loaded again instead of being saved.
     */
    private final boolean fromThis;

    /**
     * The final field of "this" the value has been loaded from, null otherwise.
     */
    private final @Nullable FinalField thisField;

    /**
     * Factory method for a value which is currently not held in a local.
     *
     * @param type
     *         Type of value.
     */
    public static ExtendedValue value(Type type) {
        return new ExtendedValue(type, NOT_CONSTANT, Set.of(), false, null);
    }

    /**
     * Factory method for a value which is held in a local too.
     *
     * @param type
     *         Type of value.
     * @param local
     *         Number of local.
     */
    public static ExtendedValue valueInLocal(Type type, int local) {
        requireThat(local, "local").isNotNegative();

        return new ExtendedValue(type, NOT_CONSTANT, Set.of(local), false, null);
    }

    /**
     * Factory method for a value which is held in locals too.
     *
     * @param type
     *         Type of value.
     * @param locals
     *         Number of locals.
     */
    public static ExtendedValue valueInLocals(Type type, Set<Integer> locals) {
        return new ExtendedValue(type, NOT_CONSTANT, locals, false, null);
    }

    /**
     * Factory method for a constant value which is currently not held in a local.
     *
     * @param type
     *         Type of value.
     * @param constant
     *         Constant value.
     */
    public static ExtendedValue constantValue(Type type, @Nullable Object constant) {
        return new ExtendedValue(type, constant, Set.of(), false, null);
    }

    /**
     * Factory method for a constant value which is held in locals too.
     *
     * @param type
     *         Type of value.
     * @param constant
     *         Constant value.
     * @param locals
     *         Number of locals.
     */
    public static ExtendedValue constantInLocals(Type type, @Nullable Object constant, Set<Integer> locals) {
        return new ExtendedValue(type, constant, locals, false, null);
    }

    /**
     * Factory method for "this" of a method which never assigns "this".
     *
     * @param type
     *         Type of "this".
     */
    public static ExtendedValue thisValue(Type type) {
        return new ExtendedValue(type, NOT_CONSTANT, Set.of(), true, null);
    }

    /**
     * Factory method for a value which has been loaded from a final field of "this".
     *
     * @param type
     *         Type of value.
     * @param field
     *         Final field of "this".
     */
    public static ExtendedValue fieldOfThis(Type type, FinalField field) {
        return new ExtendedValue(type, NOT_CONSTANT, Set.of(), true, field);
    }

    /**
     * Constructor for values which are held in a local too.
     *
     * @param type
     *         Type of value.
     * @param constant
     *         Constant value this value represents.
     * @param locals
     *         Number of locals.
     * @param fromThis
     *         Is the value "this" or has it been loaded from a final field of "this"?
     * @param thisField
     *         The final field of "this" the value has been loaded from, if any.
     */
    private ExtendedValue(
            Type type, @Nullable Object constant, Set<Integer> locals,
            boolean fromThis, @Nullable FinalField thisField) {
        super(type);

        this.constant = constant;
        this.locals = unmodifiableSortedSet(new TreeSet<>(locals));
        this.fromThis = fromThis;
        this.thisField = thisField;
    }

    /**
     * Is the value constant?.
     */
    public boolean isConstant() {
        return constant != NOT_CONSTANT;
    }

    /**
     * Get constant value.
     */
    public @Nullable Object getConstant() {
        requireThat(isConstant(), "isConstant()").isTrue();

        requireThat(constant, "constant").isNotEqualTo(NOT_CONSTANT);
        return constant;
    }

    /**
     * All locals this value is held in too, if any.
     */
    public SortedSet<Integer> getLocals() {
        return locals;
    }

    /**
     * Notifies this value, that a local has been modified.
     *
     * @param local
     *         Local to add.
     */
    public ExtendedValue addLocal(int local) {
        requireThat(local, "local").isNotNegative();

        if (locals.contains(local)) {
            return this;
        }

        var modifiedLocals = new HashSet<>(locals);
        modifiedLocals.add(local);
        return new ExtendedValue(getType(), constant, modifiedLocals, fromThis, thisField);
    }

    /**
     * Notifies this value, that a local has been modified.
     *
     * @param modifiedLocal
     *         The local that has been modified.
     */
    public ExtendedValue removeLocal(int modifiedLocal) {
        requireThat(modifiedLocal, "modifiedLocal").isNotNegative();

        if (!locals.contains(modifiedLocal)) {
            return this;
        }

        var modifiedLocals = new HashSet<>(locals);
        modifiedLocals.remove(modifiedLocal);
        return new ExtendedValue(getType(), constant, modifiedLocals, fromThis, thisField);
    }

    /**
     * Is the value "this" or has it been loaded from a final field of "this"?
     * If so, the value can be loaded again from "this" instead of being saved.
     */
    public boolean isFromThis() {
        return fromThis;
    }

    /**
     * Is the value "this" itself?
     */
    public boolean isThis() {
        return fromThis && thisField == null;
    }

    /**
     * The final field of "this" the value has been loaded from.
     * {@code null}, if the value is "this" itself or {@link #isFromThis() not from "this"} at all.
     */
    public @Nullable FinalField getThisField() {
        return thisField;
    }

    /**
     * Merge this value with another value:
     * Just the attributes both values have in common are kept.
     *
     * @param type
     *         Merged type.
     * @param other
     *         Value to merge with.
     */
    ExtendedValue merge(Type type, ExtendedValue other) {
        var mergedConstant = Objects.equals(constant, other.constant) ? constant : NOT_CONSTANT;
        var mergedLocals = new HashSet<>(locals);
        mergedLocals.retainAll(other.locals);
        var sameOrigin = fromThis == other.fromThis && Objects.equals(thisField, other.thisField);

        return new ExtendedValue(
                type,
                mergedConstant,
                mergedLocals,
                sameOrigin && fromThis,
                sameOrigin ? thisField : null);
    }

    /**
     * {@inheritDoc}
     * <p>
     * Additionally checks, that the extended attributes are equal too.
     * This is needed, because the analyzer detects changes of merged values via equals().
     * So an extended value never equals a basic value, though a basic value equals an extended value of the same type.
     */
    @Override
    public boolean equals(Object value) {
        return value == this ||
               value instanceof ExtendedValue other &&
               super.equals(other) &&
               Objects.equals(constant, other.constant) &&
               locals.equals(other.locals) &&
               fromThis == other.fromThis &&
               Objects.equals(thisField, other.thisField);
    }

    @Override
    public int hashCode() {
        return hash(getType(), constant, locals, fromThis, thisField);
    }
}
