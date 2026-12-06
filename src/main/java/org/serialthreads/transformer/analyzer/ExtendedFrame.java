package org.serialthreads.transformer.analyzer;

import org.objectweb.asm.tree.AbstractInsnNode;
import org.objectweb.asm.tree.IincInsnNode;
import org.objectweb.asm.tree.IntInsnNode;
import org.objectweb.asm.tree.LdcInsnNode;
import org.objectweb.asm.tree.VarInsnNode;
import org.objectweb.asm.tree.analysis.AnalyzerException;
import org.objectweb.asm.tree.analysis.BasicValue;
import org.objectweb.asm.tree.analysis.Frame;
import org.objectweb.asm.tree.analysis.Interpreter;

import java.util.HashSet;
import java.util.Set;

import static com.github.cowwoc.requirements10.java.DefaultJavaValidators.requireThat;
import static org.objectweb.asm.Opcodes.ACONST_NULL;
import static org.objectweb.asm.Opcodes.ASTORE;
import static org.objectweb.asm.Opcodes.BIPUSH;
import static org.objectweb.asm.Opcodes.DCONST_0;
import static org.objectweb.asm.Opcodes.DCONST_1;
import static org.objectweb.asm.Opcodes.DSTORE;
import static org.objectweb.asm.Opcodes.FCONST_0;
import static org.objectweb.asm.Opcodes.FCONST_1;
import static org.objectweb.asm.Opcodes.FCONST_2;
import static org.objectweb.asm.Opcodes.FSTORE;
import static org.objectweb.asm.Opcodes.ICONST_0;
import static org.objectweb.asm.Opcodes.ICONST_1;
import static org.objectweb.asm.Opcodes.ICONST_2;
import static org.objectweb.asm.Opcodes.ICONST_3;
import static org.objectweb.asm.Opcodes.ICONST_4;
import static org.objectweb.asm.Opcodes.ICONST_5;
import static org.objectweb.asm.Opcodes.ICONST_M1;
import static org.objectweb.asm.Opcodes.IINC;
import static org.objectweb.asm.Opcodes.ISTORE;
import static org.objectweb.asm.Opcodes.LCONST_0;
import static org.objectweb.asm.Opcodes.LCONST_1;
import static org.objectweb.asm.Opcodes.LDC;
import static org.objectweb.asm.Opcodes.LSTORE;
import static org.objectweb.asm.Opcodes.SIPUSH;
import static org.objectweb.asm.tree.analysis.BasicValue.UNINITIALIZED_VALUE;
import static org.serialthreads.transformer.analyzer.ExtendedValue.constantValue;
import static org.serialthreads.transformer.analyzer.ExtendedValue.value;
import static org.serialthreads.transformer.analyzer.ExtendedValue.valueInLocal;

/**
 * Frame for extended analyzer.
 * Supports detection of stack elements that have the same value as a local.
 */
public final class ExtendedFrame extends Frame<BasicValue> {
    /**
     * Need locals.
     */
    public final Set<Integer> neededLocals = new HashSet<>();

    /**
     * Constructs a new frame with the given size.
     *
     * @param nLocals
     *         The maximum number of local variables of the frame.
     * @param nStack
     *         The maximum stack size of the frame.
     */
    public ExtendedFrame(int nLocals, int nStack) {
        super(nLocals, nStack);
    }

    /**
     * Constructs a new frame that is identical to the given frame.
     *
     * @param src
     *         A frame.
     */
    public ExtendedFrame(Frame<? extends BasicValue> src) {
        super(src);
    }

    @Override
    public void execute(AbstractInsnNode insn, Interpreter<BasicValue> interpreter) throws AnalyzerException {
        // Remove references to local, if required.
        switch (insn.getOpcode()) {
            case ACONST_NULL -> push(constantValue(interpreter.newOperation(insn).getType(), null));
            case ICONST_M1 -> push(constantValue(interpreter.newOperation(insn).getType(), -1));
            case ICONST_0 -> push(constantValue(interpreter.newOperation(insn).getType(), 0));
            case ICONST_1 -> push(constantValue(interpreter.newOperation(insn).getType(), 1));
            case ICONST_2 -> push(constantValue(interpreter.newOperation(insn).getType(), 2));
            case ICONST_3 -> push(constantValue(interpreter.newOperation(insn).getType(), 3));
            case ICONST_4 -> push(constantValue(interpreter.newOperation(insn).getType(), 4));
            case ICONST_5 -> push(constantValue(interpreter.newOperation(insn).getType(), 5));
            case LCONST_0 -> push(constantValue(interpreter.newOperation(insn).getType(), 0L));
            case LCONST_1 -> push(constantValue(interpreter.newOperation(insn).getType(), 1L));
            case FCONST_0 -> push(constantValue(interpreter.newOperation(insn).getType(), 0F));
            case FCONST_1 -> push(constantValue(interpreter.newOperation(insn).getType(), 1F));
            case FCONST_2 -> push(constantValue(interpreter.newOperation(insn).getType(), 2F));
            case DCONST_0 -> push(constantValue(interpreter.newOperation(insn).getType(), 0D));
            case DCONST_1 -> push(constantValue(interpreter.newOperation(insn).getType(), 1D));
            case BIPUSH, SIPUSH ->
                    push(constantValue(interpreter.newOperation(insn).getType(), ((IntInsnNode) insn).operand));
            case LDC -> push(constantValue(interpreter.newOperation(insn).getType(), ((LdcInsnNode) insn).cst));
            case ISTORE, LSTORE, FSTORE, DSTORE, ASTORE -> {
                removeLocalFromStack(((VarInsnNode) insn).var);
                super.execute(insn, interpreter);
            }
            case IINC -> {
                removeLocalFromStack(((IincInsnNode) insn).var);
                super.execute(insn, interpreter);
            }
            default -> super.execute(insn, interpreter);
        }
    }

    /**
     * Removes reference to a modified local from all locals and stack elements.
     * Because the value of the local changed, the elements "loaded" from the old value of that local
     * no longer have the same value as the local.
     *
     * @param modifiedLocal
     *         Modified local.
     */
    private void removeLocalFromStack(int modifiedLocal) {
        requireThat(modifiedLocal, "modifiedLocal").isBetween(0, getLocals());

        var copy = new ExtendedFrame(this);
        for (var i = 0; i < copy.getLocals(); i++) {
            var local = copy.getLocal(i);
            if (local instanceof ExtendedValue l) {
                super.setLocal(i, l.removeLocal(modifiedLocal));
            }
        }
        clearStack();
        for (var i = 0; i < copy.getStackSize(); i++) {
            var stack = copy.getStack(i);
            super.push(((ExtendedValue) stack).removeLocal(modifiedLocal));
        }
    }

    /**
     * {@inheritDoc}
     * <p>
     * Always uses extended values.
     */
    @Override
    public void setLocal(int i, BasicValue value) throws IndexOutOfBoundsException {
        if (value.equals(UNINITIALIZED_VALUE)) {
            // It is the uninitialized value -> no annotation needed, because there is no value.
            super.setLocal(i, value);
        } else if (value instanceof ExtendedValue v) {
            // Annotate the value, that it belongs to the local too.
            super.setLocal(i, v.addLocal(i));
        } else {
            // Annotate the value, that it belongs to the local -> new annotated value.
            super.setLocal(i, valueInLocal(value.getType(), i));
        }
    }

    /**
     * {@inheritDoc}
     * <p>
     * Always uses extended values.
     */
    @Override
    public void push(BasicValue value) throws IndexOutOfBoundsException {
        if (value.equals(UNINITIALIZED_VALUE)) {
            // No uninitialized values on the stack are allowed.
            throw new IllegalArgumentException("Stack values have to be initialized");
        } else if (value instanceof ExtendedValue v) {
            // The value already has been converted to an extended value -> copy value.
            super.push(v);
        } else {
            // Convert the value to an extended value -> new value.
            super.push(value(value.getType()));
        }
    }

    //
    // Backflow analysis related stuff.
    //

    /**
     * Is "this" needed to restore this frame?
     * That is the case, if a value on the stack or in a needed local is "this" or
     * has been loaded from a final field of "this",
     * because these values are not saved, but loaded again from "this".
     * <p>
     * Needed locals are checked too,
     * so "this" is available whenever such a value may be loaded onto the stack later on.
     */
    public boolean isThisNeeded() {
        for (var i = 0; i < getStackSize(); i++) {
            if (getStack(i) instanceof ExtendedValue value && value.isFromThis()) {
                return true;
            }
        }
        for (int local : neededLocals) {
            if (getLocal(local) instanceof ExtendedValue value && value.isFromThis()) {
                return true;
            }
        }

        return false;
    }

    /**
     * Get the lowest needed local holding the given value.
     *
     * @param value
     *         Value.
     * @return Local or -1.
     */
    public int getLowestNeededLocal(ExtendedValue value) {
        for (int lowerLocal : value.getLocals()) {
            if (neededLocals.contains(lowerLocal)) {
                return lowerLocal;
            }
        }

        return -1;
    }
}
