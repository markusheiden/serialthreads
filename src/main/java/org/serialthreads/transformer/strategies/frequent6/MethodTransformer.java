package org.serialthreads.transformer.strategies.frequent6;

import org.jspecify.annotations.Nullable;
import org.objectweb.asm.Handle;
import org.objectweb.asm.Type;
import org.objectweb.asm.tree.AbstractInsnNode;
import org.objectweb.asm.tree.ClassNode;
import org.objectweb.asm.tree.InsnList;
import org.objectweb.asm.tree.InsnNode;
import org.objectweb.asm.tree.JumpInsnNode;
import org.objectweb.asm.tree.LabelNode;
import org.objectweb.asm.tree.LdcInsnNode;
import org.objectweb.asm.tree.MethodInsnNode;
import org.objectweb.asm.tree.MethodNode;
import org.objectweb.asm.tree.VarInsnNode;
import org.objectweb.asm.tree.analysis.AnalyzerException;
import org.serialthreads.context.Stack;
import org.serialthreads.transformer.analyzer.ExtendedFrame;
import org.serialthreads.transformer.classcache.IClassInfoCache;
import org.serialthreads.transformer.code.LocalVariablesShifter;
import org.serialthreads.transformer.strategies.AbstractMethodTransformer;
import org.serialthreads.transformer.strategies.MetaInfo;

import java.util.ArrayList;
import java.util.HashMap;
import java.util.List;
import java.util.Map;

import static java.util.Objects.requireNonNull;
import static org.objectweb.asm.Opcodes.ACONST_NULL;
import static org.objectweb.asm.Opcodes.ALOAD;
import static org.objectweb.asm.Opcodes.DUP;
import static org.objectweb.asm.Opcodes.H_INVOKESTATIC;
import static org.objectweb.asm.Opcodes.ICONST_0;
import static org.objectweb.asm.Opcodes.ICONST_1;
import static org.objectweb.asm.Opcodes.IFEQ;
import static org.objectweb.asm.Opcodes.IRETURN;
import static org.objectweb.asm.Opcodes.RETURN;
import static org.objectweb.asm.Opcodes.SIPUSH;
import static org.objectweb.asm.Type.BOOLEAN_TYPE;
import static org.objectweb.asm.Type.VOID;
import static org.serialthreads.transformer.code.MethodCode.escapeForMethodName;
import static org.serialthreads.transformer.code.MethodCode.firstLocal;
import static org.serialthreads.transformer.code.MethodCode.isInterface;
import static org.serialthreads.transformer.code.MethodCode.isNotVoid;
import static org.serialthreads.transformer.code.MethodCode.isReturn;
import static org.serialthreads.transformer.code.MethodCode.isRun;
import static org.serialthreads.transformer.code.MethodCode.isStatic;
import static org.serialthreads.transformer.code.MethodCode.isThisAssigned;
import static org.serialthreads.transformer.code.MethodCode.load;
import static org.serialthreads.transformer.code.MethodCode.methodName;
import static org.serialthreads.transformer.code.MethodCode.nextInstruction;
import static org.serialthreads.transformer.code.MethodCode.returnInstructions;
import static org.serialthreads.transformer.code.ValueCodeFactory.code;
import static org.serialthreads.transformer.strategies.MetaInfo.TAG_INTERRUPT;

/**
 * Base class for method transformers of {@link FrequentInterruptsTransformer6}.
 * <p>
 * Each interruptible method call except tail calls and trailing interrupts is a restore point of its method.
 * Each restore point has a copy of its method and a continuation of its own, see {@link CopyMethodTransformer}:
 * The continuation of a frame tells where to continue its method, so there is no restore code dispatcher,
 * except for the run method, which is not continued via a continuation.
 * Tail calls are no restore points:
 * The called method reuses the frame of the calling method, so the calling method is skipped when resuming.
 * Trailing interrupts (interrupts directly followed by the return of a local, a constant or nothing) are no restore points:
 * The method returns its value already when interrupting, so the thread is resumed at the calling method.
 */
abstract class MethodTransformer extends AbstractMethodTransformer {
    /**
     * Descriptor of copied methods: {@code boolean (StackFrame)}.
     */
    protected static final String COPY_DESC = "(" + FRAME_IMPL_DESC + ")" + BOOLEAN_TYPE;

    /**
     * Local holding the previous frame.
     */
    protected final int localPreviousFrame;

    /**
     * Local holding the current frame.
     */
    protected final int localFrame;

    /**
     * Number of restore points of the method.
     */
    private int restorePoints;

    /**
     * Is "this" assigned by the method? Never the case for compiled Java code.
     */
    private boolean thisIsAssigned;

    /**
     * Trailing interrupts with the instruction pushing the return value. No instruction for void methods.
     */
    private final Map<MethodInsnNode, InsnList> trailingInterrupts = new HashMap<>();

    /**
     * Constructor.
     *
     * @param clazz
     *         Class to transform.
     * @param method
     *         Method to transform.
     * @param classInfoCache
     *         Class cache to use.
     */
    protected MethodTransformer(ClassNode clazz, MethodNode method, IClassInfoCache classInfoCache) {
        super(clazz, method, classInfoCache);

        this.localPreviousFrame = local(0);
        this.localFrame = local(1);
    }

    /**
     * Name of the copy of the method for a restore point.
     *
     * @param position
     *         Position of the restore point in method.
     */
    protected final String copyName(int position) {
        return method.name + "$$" + escapeForMethodName(method.desc) + "$$" + position;
    }

    /**
     * Number of restore points of the method.
     */
    protected final int restorePoints() {
        return restorePoints;
    }

    /**
     * Shift index of the locals to get place for the two needed new locals.
     * Local 0: previous frame, local 1: frame.
     */
    protected void shiftLocals() {
        LocalVariablesShifter.shift(firstLocal(method), 2, method);
    }

    /**
     * Add names for added locals.
     */
    protected void nameLocals() {
        nameLocal(localPreviousFrame, FRAME_IMPL_DESC, "previousFrame");
        nameLocal(localFrame, FRAME_IMPL_DESC, "frame");
    }

    @Override
    protected void analyze() throws AnalyzerException {
        super.analyze();

        thisIsAssigned = isThisAssigned(method);

        restorePoints = 0;
        trailingInterrupts.clear();
        for (var methodCall : interruptibleMethodCalls) {
            var metaInfo = metaInfo(methodCall);
            if (isTailCall(metaInfo)) {
                continue;
            }

            var returnValue = metaInfo.tags.contains(TAG_INTERRUPT) ? trailingReturnValue(methodCall, metaInfo) : null;
            if (returnValue != null) {
                trailingInterrupts.put(methodCall, returnValue);
            } else {
                restorePoints++;
            }
        }
    }

    /**
     * Check for a trailing interrupt:
     * An interrupt directly followed by a return, or by the push of a local or a constant and its return.
     * Pushing the return value has no side effects and its result cannot change while being interrupted,
     * so the method may already return its value when interrupting.
     * <p>
     * The run method has no trailing interrupts, because it has no caller which could be resumed instead.
     *
     * @param interrupt
     *         Interrupt.
     * @param metaInfo
     *         Meta information about the interrupt.
     * @return The instruction pushing the return value (none for void methods), or null, if the interrupt is not trailing.
     */
    private @Nullable InsnList trailingReturnValue(MethodInsnNode interrupt, MetaInfo metaInfo) {
        if (isRun(clazz, method, classInfoCache)) {
            return null;
        }
        if (requireNonNull(metaInfo.frameBefore).getStackSize() != (isStatic(interrupt) ? 0 : 1)) {
            // There is more on the stack than the owner of the interrupt.
            return null;
        }

        var returnValue = new InsnList();
        var next = nextInstruction(interrupt);
        if (next != null && isPushOfLocalOrConstant(next)) {
            returnValue.add(next.clone(Map.of()));
            next = nextInstruction(next);
        }
        if (next == null || !isReturn(next) || (next.getOpcode() == RETURN) != (returnValue.size() == 0)) {
            return null;
        }

        return returnValue;
    }

    /**
     * Does the instruction just push a local or a constant?
     * These instructions have no side effects and do not depend on anything but the locals.
     *
     * @param instruction
     *         Instruction.
     */
    private static boolean isPushOfLocalOrConstant(AbstractInsnNode instruction) {
        var opcode = instruction.getOpcode();
        if (instruction instanceof LdcInsnNode constant) {
            // Other constants (e.g. classes) may fail to resolve.
            return constant.cst instanceof Number || constant.cst instanceof String;
        }

        return load(instruction) != null || opcode >= ACONST_NULL && opcode <= SIPUSH;
    }

    /**
     * Change parameters of a method.
     * Inserts the previous frame as additional parameter at the end.
     *
     * @param desc
     *         Parameters.
     * @return Changed parameters.
     */
    protected String changeDesc(String desc) {
        var index = desc.indexOf(")");
        return desc.substring(0, index) + FRAME_IMPL_DESC + ")" + BOOLEAN_TYPE;
    }

    /**
     * Additionally push the frame argument onto the stack for all interruptible method calls.
     * Alters the method descriptor to reflect these changes.
     * <p>
     * Tail calls get the previous frame, so the called method reuses the frame of this method.
     */
    protected void addFrame() {
        var instructions = method.instructions;

        for (var methodCall : interruptibleMethodCalls) {
            var metaInfo = metaInfo(methodCall);
            if (!metaInfo.tags.contains(TAG_INTERRUPT)) {
                instructions.insertBefore(methodCall, isTailCall(metaInfo) ? pushPreviousFrame() : pushFrame());
                methodCall.desc = changeDesc(methodCall.desc);
            }
        }
    }

    /**
     * Push the current frame onto the stack.
     */
    private InsnList pushFrame() {
        var instructions = new InsnList();
        instructions.add(new VarInsnNode(ALOAD, localFrame));
        return instructions;
    }

    /**
     * Push the previous frame onto the stack.
     */
    protected abstract InsnList pushPreviousFrame();

    /**
     * Replace returns with returns of the serializing flag.
     * The return value will be captured in the previous frame.
     */
    protected void replaceReturns() {
        logger.debug("      Replacing returns");

        var returnType = Type.getReturnType(method.desc);
        for (var returnInstruction : returnInstructions(method)) {
            // A return after a tail call needs no special handling:
            // The capture code of the tail call returns on its own, the return value has already been saved into the previous frame by the called method.
            // So this return will only be reached by other method calls or instructions, if at all.
            var replacement = new InsnList();
            if (returnType.getSort() != VOID) {
                // Save return value into the previous frame.
                // previousFrame.returnXXX = stack;
                replacement.add(pushPreviousFrame());
                replacement.add(code(returnType).pushFrameReturnValue());
            }
            replacement.add(methodReturn(false));

            replace(returnInstruction, replacement);
        }
    }

    //
    // Capture and restore code inserted after method calls.
    //

    /**
     * Inserts capture code after method calls, and restore code for the restore points to restore,
     * see {@link #isRestored(int)}.
     *
     * @return Labels pointing to the generated restore codes of the restore points.
     * The labels of restore points without restore code are not part of the method.
     */
    protected List<LabelNode> insertRestorePoints() {
        var restores = new ArrayList<LabelNode>(restorePoints);
        var position = 0;
        for (var methodCall : interruptibleMethodCalls) {
            var metaInfo = metaInfo(methodCall);
            var trailingReturnValue = trailingInterrupts.get(methodCall);
            if (isTailCall(metaInfo)) {
                createCaptureCodeForMethodTail(methodCall);
            } else if (trailingReturnValue != null) {
                createCaptureCodeForTrailingInterrupt(methodCall, trailingReturnValue);
            } else {
                restores.add(createCaptureAndRestoreCode(methodCall, metaInfo, position, isRestored(position)));
                position++;
            }
        }

        return restores;
    }

    /**
     * Does the method contain the restore code of a restore point?
     *
     * @param position
     *         Position of the restore point in method.
     */
    protected abstract boolean isRestored(int position);

    @Override
    protected LabelNode createCaptureAndRestoreCode(MethodInsnNode methodCall, MetaInfo metaInfo, int position, boolean restore) {
        if (metaInfo.tags.contains(TAG_INTERRUPT)) {
            return createCaptureAndRestoreCodeForInterrupt(methodCall, metaInfo, position, restore);
        } else {
            return createCaptureAndRestoreCodeForMethod(methodCall, metaInfo, position, restore);
        }
    }

    /**
     * Insert frame capturing and restore code for interrupts.
     *
     * @param methodCall
     *         Method call to generate capturing code for.
     * @param metaInfo
     *         Meta information about method call.
     * @param position
     *         Position of the restore point in method.
     * @param restore
     *         Generate restore code too?.
     * @return Label to restore code.
     */
    private LabelNode createCaptureAndRestoreCodeForInterrupt(MethodInsnNode methodCall, MetaInfo metaInfo, int position, boolean restore) {
        logger.debug("      Creating capture code for interrupt");

        var instructions = new InsnList();

        // Remove the owner of the replaced interrupt method call, if any.
        instructions.add(popOwner(methodCall));
        // Get the frame, if that has not already been done at the start of the method.
        instructions.add(getFrameForInterrupt());
        // Capture frame and return early.
        instructions.add(captureFrame(methodCall, metaInfo, position));
        // This is the frame to resume at.
        instructions.add(setInnermostFrame());
        // We are serializing.
        instructions.add(methodReturn(true));

        // Restore code to continue.
        var restoreLabel = new LabelNode();
        if (restore) {
            instructions.add(restoreLabel);

            // Restore owner and frame.
            instructions.add(restoreOwner(metaInfo));
            instructions.add(threadCode.restoreFrame(method, methodCall, metaInfo, localFrame));
            // Continue.
        }

        // Replace dummy call of interrupt method by capture and restore code.
        replace(methodCall, instructions);

        return restoreLabel;
    }

    /**
     * Get the frame of the method right before capturing it at an interrupt.
     * Just needed by methods which do not get their frame at their start.
     */
    protected InsnList getFrameForInterrupt() {
        return new InsnList();
    }

    /**
     * Is the frame of the method used by its interrupts only?
     * That is the case, if all interruptible method calls are interrupts or tail calls:
     * Tail calls and trailing interrupts use the previous frame,
     * all other method calls get the frame of the method to find their own frame.
     */
    protected final boolean isFrameUsedByInterruptsOnly() {
        for (var methodCall : interruptibleMethodCalls) {
            var metaInfo = metaInfo(methodCall);
            if (!metaInfo.tags.contains(TAG_INTERRUPT) && !isTailCall(metaInfo)) {
                return false;
            }
        }
        return true;
    }

    /**
     * Set the frame of the method as the frame to resume at ({@link Stack#frame}).
     */
    protected InsnList setInnermostFrame() {
        // frame.stack.frame = frame;
        return threadCode.setInnermostFrame(localFrame);
    }

    /**
     * Insert capturing code for trailing interrupts.
     * <p>
     * Nothing has to be captured nor restored:
     * The method returns its value right now, so the thread will be resumed at the calling method.
     *
     * @param interrupt
     *         Interrupt to generate capturing code for.
     * @param returnValue
     *         Instruction pushing the return value. No instruction for void methods.
     */
    private void createCaptureCodeForTrailingInterrupt(MethodInsnNode interrupt, InsnList returnValue) {
        logger.debug("      Creating capture code for trailing interrupt");

        var instructions = new InsnList();

        // Remove the owner of the replaced interrupt method call, if any.
        instructions.add(popOwner(interrupt));
        instructions.add(pushPreviousFrame());
        var returnType = Type.getReturnType(method.desc);
        if (returnType.getSort() != VOID) {
            // Save return value into the previous frame.
            // previousFrame.returnXXX = returnValue;
            instructions.add(new InsnNode(DUP));
            instructions.add(returnValue);
            instructions.add(code(returnType).setFrameReturnValue());
        }
        // This method is done, so the previous frame is the frame to resume at.
        // previousFrame.stack.frame = previousFrame;
        instructions.add(threadCode.setInnermostFrame());
        // We are serializing.
        instructions.add(methodReturn(true));

        // Replace dummy call of interrupt method by capture code.
        replace(interrupt, instructions);
    }

    /**
     * Insert frame capturing and restore code after method calls.
     *
     * @param methodCall
     *         Method call to generate capturing code for.
     * @param metaInfo
     *         Meta information about method call.
     * @param position
     *         Position of the restore point in method.
     * @param restore
     *         Generate restore code too?.
     * @return Label to restore code.
     */
    private LabelNode createCaptureAndRestoreCodeForMethod(MethodInsnNode methodCall, MetaInfo metaInfo, int position, boolean restore) {
        logger.debug("      Creating capture code for method call to {}", methodName(methodCall));

        var normal = new LabelNode();

        var instructions = new InsnList();

        // If not serializing "GOTO" normal.
        instructions.add(new JumpInsnNode(IFEQ, normal));

        // Capture frame and return early.
        instructions.add(captureFrame(methodCall, metaInfo, position));
        // We are serializing.
        instructions.add(methodReturn(true));

        // Restore code to continue.
        var restoreLabel = new LabelNode();
        if (restore) {
            instructions.add(restoreLabel);

            // The called method has not to be called again, because it has already been continued and exited normally.
            // Restore owner and stack "under" the returned value, if any.
            instructions.add(restoreOwner(metaInfo));
            instructions.add(threadCode.restoreFrame(method, methodCall, metaInfo, localFrame));
            // Continue.
        }

        // Normal execution.
        instructions.add(normal);
        // Restore return value of call, if any.
        if (isNotVoid(methodCall)) {
            // stack = frame.returnXXX;
            instructions.add(code(Type.getReturnType(methodCall.desc)).popFrameReturnValue(localFrame));
        }

        // Insert capture code.
        method.instructions.insert(methodCall, instructions);

        return restoreLabel;
    }

    /**
     * Insert capturing code after method tail calls.
     * <p>
     * Nothing has to be captured nor restored:
     * The called method reuses the frame of this method, so this method is skipped when resuming.
     * The return value has already been stored into the previous frame by the called method.
     *
     * @param methodCall
     *         Method call to generate capturing code for.
     */
    private void createCaptureCodeForMethodTail(MethodInsnNode methodCall) {
        logger.debug("      Creating capture code for method tail call to {}", methodName(methodCall));

        // The serializing flag is already on the stack from the method call.
        // return serializing;
        method.instructions.insert(methodCall, methodReturn(null));
    }

    /**
     * Capture the frame for a restore point.
     *
     * @param methodCall
     *         Method call to generate capturing code for.
     * @param metaInfo
     *         Meta information about method call.
     * @param position
     *         Position of the restore point in method.
     */
    private InsnList captureFrame(MethodInsnNode methodCall, MetaInfo metaInfo, int position) {
        var instructions = new InsnList();

        instructions.add(threadCode.captureFrame(method, methodCall, metaInfo, localFrame));
        instructions.add(captureContinuation(metaInfo, position));

        return instructions;
    }

    /**
     * Capture the owner and the continuation, which calls the copy of the method for the restore point, into the frame.
     * These are needed by the run method to continue the method at the restore point.
     * <p>
     * The owner is just captured, if it is needed after the restore point, see {@link #needsOwner(MetaInfo)}.
     *
     * @param metaInfo
     *         Meta information about the method call of the restore point.
     * @param position
     *         Position of the restore point in method.
     */
    protected InsnList captureContinuation(MetaInfo metaInfo, int position) {
        var instructions = new InsnList();
        if (needsOwner(metaInfo)) {
            // The owner is stored unconditionally:
            // Frames are shared by all methods called at the same depth, so they mostly contain another owner.
            // frame.owner = this;
            instructions.add(setOwner(localFrame));
        }
        // The continuation is stored conditionally:
        // Stable call chains capture the same restore point again and again at the same depth.
        // if (frame.continuation != Owner::copy) frame.continuation = Owner::copy;
        instructions.add(threadCode.setContinuation(localFrame, continuation(position)));
        return instructions;
    }

    /**
     * Handle of the copy of the method for a restore point, to load its continuation.
     *
     * @param position
     *         Position of the restore point in method.
     */
    protected final Handle continuation(int position) {
        return new Handle(H_INVOKESTATIC, clazz.name, copyName(position), COPY_DESC, isInterface(clazz));
    }

    /**
     * Is the owner ("this") of the method needed after a restore point?
     * If the method does not use "this" after the restore point anymore,
     * the owner needs neither to be captured nor to be restored.
     * <p>
     * "this" is needed too, if a value on the stack or in a needed local stems from "this",
     * because these values are loaded again from "this" instead of being saved,
     * see {@link ExtendedFrame#isThisNeeded()}.
     * <p>
     * If "this" is not needed after a restore point, it is not needed after any later restore point too.
     * So a copied method may rely on the owner having been captured by the original method,
     * whenever it needs the owner.
     *
     * @param metaInfo
     *         Meta information about the method call of the restore point.
     */
    protected final boolean needsOwner(MetaInfo metaInfo) {
        if (!requiresOwner()) {
            return false;
        }

        // An interruptible call is always followed by a reachable instruction.
        var frameAfter = requireNonNull(metaInfo.frameAfter);
        return thisIsAssigned ||
               frameAfter.neededLocals.contains(0) ||
               frameAfter.isThisNeeded();
    }

    /**
     * Restore the owner ("this") of the method at a restore point.
     * Just needed for copied methods, because all other methods are called with their owner.
     *
     * @param metaInfo
     *         Meta information about the method call of the restore point.
     * @return Generated restore code.
     */
    protected InsnList restoreOwner(MetaInfo metaInfo) {
        return new InsnList();
    }

    /**
     * Does the method need a frame for storing its state?.
     * A frame is needed, if the method has at least one restore point.
     */
    protected final boolean needsFrame() {
        return restorePoints > 0;
    }

    //
    //
    //

    /**
     * Create return instruction for method.
     *
     * @param serializing
     *         Serializing flag. Null means the serializing flag is already on the stack.
     */
    protected InsnList methodReturn(@Nullable Boolean serializing) {
        var instructions = new InsnList();
        if (isRun(clazz, method, classInfoCache)) {
            instructions.add(new InsnNode(RETURN));
        } else if (serializing != null) {
            instructions.add(new InsnNode(serializing ? ICONST_1 : ICONST_0));
            instructions.add(new InsnNode(IRETURN));
        } else {
            // Serializing flag is already on the stack.
            instructions.add(new InsnNode(IRETURN));
        }
        return instructions;
    }

    /**
     * Fix maxs of method.
     * These do not have to be exact (but may not be too small!), because it is just for debugging purposes.
     */
    protected void fixMaxs() {
        method.maxLocals += 1;
        method.maxStack = Math.max(method.maxStack + 2, 5);
    }
}
