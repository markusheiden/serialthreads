package org.serialthreads.transformer.analyzer;

import org.jspecify.annotations.Nullable;
import org.objectweb.asm.Type;
import org.objectweb.asm.tree.analysis.BasicValue;

import java.util.ArrayList;
import java.util.HashSet;
import java.util.List;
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
 * whether the value is "this" or has been loaded from "this" via a chain of final fields.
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
     * Is the value "this" or has it been loaded from "this" via a chain of final fields?
     * These values cannot change, so they can be loaded again instead of being saved.
     */
    private final boolean fromThis;

    /**
     * The chain of final fields the value has been loaded from "this" with, e.g. this.outer.state.
     * Empty for "this" itself and for values which are not from "this".
     */
    private final List<FinalField> thisFields;

    /**
     * Factory method for a value which is currently not held in a local.
     *
     * @param type
     *         Type of value.
     */
    public static ExtendedValue value(Type type) {
        return new ExtendedValue(type, NOT_CONSTANT, Set.of());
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

        return new ExtendedValue(type, NOT_CONSTANT, Set.of(local));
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
        return new ExtendedValue(type, NOT_CONSTANT, locals);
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
        return new ExtendedValue(type, constant, Set.of());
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
        return new ExtendedValue(type, constant, locals);
    }

    /**
     * Factory method for "this" of a method which never assigns "this".
     *
     * @param type
     *         Type of "this".
     */
    public static ExtendedValue thisValue(Type type) {
        return new ExtendedValue(type, NOT_CONSTANT, Set.of(), true, List.of());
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
     */
    private ExtendedValue(
            Type type, @Nullable Object constant, Set<Integer> locals) {
        this(type, constant, locals, false, List.of());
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
     *         Is the value "this" or has it been loaded from "this" via a chain of final fields?
     * @param thisFields
     *         The chain of final fields the value has been loaded from "this" with, if any.
     */
    private ExtendedValue(
            Type type, @Nullable Object constant, Set<Integer> locals,
            boolean fromThis, List<FinalField> thisFields) {
        super(type);

        this.constant = constant;
        this.locals = unmodifiableSortedSet(new TreeSet<>(locals));
        this.fromThis = fromThis;
        this.thisFields = List.copyOf(thisFields);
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
        return new ExtendedValue(getType(), constant, modifiedLocals, fromThis, thisFields);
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
        return new ExtendedValue(getType(), constant, modifiedLocals, fromThis, thisFields);
    }

    /**
     * Is the value "this" or has it been loaded from "this" via a chain of final fields?
     * If so, the value can be loaded again from "this" instead of being saved.
     */
    public boolean isFromThis() {
        return fromThis;
    }

    /**
     * The chain of final fields the value has been loaded from "this" with, e.g. this.outer.state.
     * Empty, if the value is "this" itself or {@link #isFromThis() not from "this"} at all.
     */
    public List<FinalField> getThisFields() {
        return thisFields;
    }

    /**
     * The value which is loaded from a final field of this value.
     * This value has to be {@link #isFromThis() from "this"}.
     *
     * @param type
     *         Type of the loaded value.
     * @param field
     *         Final field of this value.
     */
    public ExtendedValue finalField(Type type, FinalField field) {
        requireThat(fromThis, "fromThis").isTrue();

        var fields = new ArrayList<>(thisFields);
        fields.add(field);
        return new ExtendedValue(type, NOT_CONSTANT, Set.of(), true, fields);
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
        var sameOrigin = fromThis == other.fromThis && thisFields.equals(other.thisFields);

        return new ExtendedValue(
                type,
                mergedConstant,
                mergedLocals,
                sameOrigin && fromThis,
                sameOrigin ? thisFields : List.of());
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
               thisFields.equals(other.thisFields);
    }

    @Override
    public int hashCode() {
        return hash(getType(), constant, locals, fromThis, thisFields);
    }
}
