package org.serialthreads.transformer.strategies;

import org.jspecify.annotations.Nullable;
import org.objectweb.asm.Type;
import org.objectweb.asm.tree.AbstractInsnNode;
import org.objectweb.asm.tree.ClassNode;
import org.objectweb.asm.tree.InsnList;
import org.objectweb.asm.tree.InsnNode;
import org.objectweb.asm.tree.JumpInsnNode;
import org.objectweb.asm.tree.LabelNode;
import org.objectweb.asm.tree.LdcInsnNode;
import org.objectweb.asm.tree.LocalVariableNode;
import org.objectweb.asm.tree.MethodInsnNode;
import org.objectweb.asm.tree.MethodNode;
import org.objectweb.asm.tree.TableSwitchInsnNode;
import org.objectweb.asm.tree.TypeInsnNode;
import org.objectweb.asm.tree.VarInsnNode;
import org.objectweb.asm.tree.analysis.AnalyzerException;
import org.serialthreads.context.Stack;
import org.serialthreads.context.StackFrame;
import org.serialthreads.context.ThreadFinishedException;
import org.serialthreads.transformer.NotTransformableException;
import org.serialthreads.transformer.analyzer.ExtendedAnalyzer;
import org.serialthreads.transformer.classcache.IClassInfoCache;
import org.serialthreads.transformer.code.CompactingStackCode;
import org.serialthreads.transformer.code.ThreadCode;
import org.slf4j.Logger;
import org.slf4j.LoggerFactory;

import java.util.ArrayList;
import java.util.LinkedHashMap;
import java.util.LinkedHashSet;
import java.util.List;
import java.util.Map;
import java.util.SequencedSet;
import java.util.function.Function;

import static com.github.cowwoc.requirements10.java.DefaultJavaValidators.requireThat;
import static java.util.Objects.requireNonNull;
import static org.objectweb.asm.Opcodes.ALOAD;
import static org.objectweb.asm.Opcodes.ATHROW;
import static org.objectweb.asm.Opcodes.CHECKCAST;
import static org.objectweb.asm.Opcodes.DUP;
import static org.objectweb.asm.Opcodes.GETFIELD;
import static org.objectweb.asm.Opcodes.GOTO;
import static org.objectweb.asm.Opcodes.IFEQ;
import static org.objectweb.asm.Opcodes.IFLT;
import static org.objectweb.asm.Opcodes.INVOKESPECIAL;
import static org.objectweb.asm.Opcodes.INVOKEVIRTUAL;
import static org.objectweb.asm.Opcodes.NEW;
import static org.objectweb.asm.Opcodes.POP;
import static org.objectweb.asm.tree.AbstractInsnNode.METHOD_INSN;
import static org.serialthreads.transformer.code.MethodCode.firstLocal;
import static org.serialthreads.transformer.code.MethodCode.firstParam;
import static org.serialthreads.transformer.code.MethodCode.isNotStatic;
import static org.serialthreads.transformer.code.MethodCode.isReturn;
import static org.serialthreads.transformer.code.MethodCode.isRun;
import static org.serialthreads.transformer.code.MethodCode.isSelfCall;
import static org.serialthreads.transformer.code.MethodCode.isStatic;
import static org.serialthreads.transformer.code.MethodCode.load;
import static org.serialthreads.transformer.code.MethodCode.methodName;
import static org.serialthreads.transformer.code.MethodCode.nextInstruction;
import static org.serialthreads.transformer.code.MethodCode.returnInstructions;
import static org.serialthreads.transformer.code.MethodCode.store;
import static org.serialthreads.transformer.strategies.MetaInfo.TAG_INTERRUPT;
import static org.serialthreads.transformer.strategies.MetaInfo.TAG_INTERRUPTIBLE;
import static org.serialthreads.transformer.strategies.MetaInfo.TAG_TAIL_CALL;

/**
 * Base class for all method transformers.
 */
public abstract class AbstractMethodTransformer {
    /**
     * Logger.
     */
    protected final Logger logger = LoggerFactory.getLogger(getClass());

    private static final String OBJECT_NAME = Type.getType(Object.class).getInternalName();
    private static final String STRING_DESC = Type.getType(String.class).getDescriptor();
    private static final String THREAD_FINISHED_EXCEPTION_NAME = Type.getType(ThreadFinishedException.class).getInternalName();

    protected static final String THREAD_IMPL_DESC = Type.getType(Stack.class).getDescriptor();
    protected static final String FRAME_IMPL_DESC = Type.getType(StackFrame.class).getDescriptor();

    protected final ClassNode clazz;
    protected final MethodNode method;
    protected final IClassInfoCache classInfoCache;

    protected final ThreadCode threadCode = new CompactingStackCode();

    /**
     * Meta information about instructions.
     */
    protected final Map<AbstractInsnNode, MetaInfo> metaInfos = new LinkedHashMap<>();

    /**
     * Interruptible method calls.
     */
    protected final SequencedSet<MethodInsnNode> interruptibleMethodCalls = new LinkedHashSet<>();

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
    protected AbstractMethodTransformer(ClassNode clazz, MethodNode method, IClassInfoCache classInfoCache) {
        this.clazz = clazz;
        this.method = method;
        this.classInfoCache = classInfoCache;
    }

    /**
     * Parameter p used by this transformer.
     */
    protected final int param(int p) {
        return firstParam(method) + p;
    }

    /**
     * Local l used by this transformer.
     */
    protected final int local(int l) {
        return firstLocal(method) + l;
    }

    /**
     * Name local in the whole method.
     *
     * @param local
     *         Number of local.
     * @param desc
     *         Type descriptor.
     * @param variableName
     *         Name for local.
     */
    protected void nameLocal(int local, String desc, String variableName) {
        method.localVariables.add(
                new LocalVariableNode(variableName, desc, null, insertLabelAtStart(), insertLabelAtEnd(), local));
    }

    /**
     * Analyze a method to compute frames.
     * Extract all interruptible method calls.
     *
     * @throws AnalyzerException
     *         On invalid byte code.
     * @throws NotTransformableException
     *         If the method calls run() or contains an unreachable interruptible call.
     */
    protected void analyze() throws AnalyzerException {
        // Init meta information.
        var frames = ExtendedAnalyzer.analyze(clazz, method, classInfoCache);
        var instructions = method.instructions;
        for (int i = 0, e = instructions.size(), last = e - 1; i < e; i++) {
            metaInfos.put(instructions.get(i), new MetaInfo(frames[i], i < last ? frames[i + 1] : null));
        }

        // Tag special instructions.
        for (var instruction : instructions) {
            if (instruction.getType() == METHOD_INSN && instruction instanceof MethodInsnNode methodCall &&
                classInfoCache.isInterruptible(methodCall)) {
                checkTransformable(methodCall, instruction);
                interruptibleMethodCalls.add(methodCall);
                tag(instruction, TAG_INTERRUPTIBLE);
                if (classInfoCache.isInterrupt(methodCall)) {
                    tag(instruction, TAG_INTERRUPT);
                } else if (isFollowedByReturn(methodCall)) {
                    // Tag (tail) method call.
                    tag(instruction, TAG_TAIL_CALL);
                }
            }
        }
    }

    /**
     * Check if the given instruction is a tail call.
     * Ignores run() methods, because they have a special return value handling.
     *
     * @param metaInfo
     *         Meta information about method call.
     */
    protected final boolean isTailCall(MetaInfo metaInfo) {
        return metaInfo.tags.contains(TAG_TAIL_CALL) &&
               !isRun(clazz, method, classInfoCache);
    }

    /**
     * Is the return value of a method call returned as it is?
     * Either the return directly follows the method call,
     * or the return value is just stored into a local and loaded again for the return,
     * e.g. {@code var result = call(); return result;}.
     * The local is not needed in the latter case, because it cannot be read after the return.
     *
     * @param methodCall
     *         Method call.
     */
    private static boolean isFollowedByReturn(MethodInsnNode methodCall) {
        var next = nextInstruction(methodCall);
        if (isReturn(next)) {
            return true;
        }

        var store = store(next);
        if (store == null) {
            return false;
        }

        next = nextInstruction(store);
        var load = load(next);
        if (load == null || load.var != store.var) {
            return false;
        }

        next = nextInstruction(load);
        return isReturn(next);
    }

    /**
     * Abort if method call is not transformable.
     */
    private void checkTransformable(MethodInsnNode methodCall, AbstractInsnNode instruction) {
        if (isRun(methodCall, classInfoCache)) {
            // run() is the entry point of a serial thread, it never returns normally.
            throw new NotTransformableException(
                    "Interruptible method %s may not call run, just executors may do that"
                            .formatted(methodName(clazz, method)));
        }
        if (metaInfo(instruction).frameBefore == null) {
            // The analyzer computes no frames for unreachable code, so there is nothing to capture and restore.
            throw new NotTransformableException(
                    "Interruptible method %s contains an unreachable call of the interruptible method %s"
                            .formatted(methodName(clazz, method), methodName(methodCall)));
        }
    }

    /**
     * Meta information of an instruction of the method.
     *
     * @param instruction
     *         Instruction.
     */
    protected MetaInfo metaInfo(AbstractInsnNode instruction) {
        return requireNonNull(metaInfos.get(instruction), "Meta information of instruction");
    }

    /**
     * Tag an instruction.
     *
     * @param instruction
     *         Instruction.
     * @param tag
     *         Tag.
     */
    private void tag(AbstractInsnNode instruction, String tag) {
        metaInfo(instruction).tags.add(tag);
    }

    /**
     * Create restore code dispatcher.
     *
     * @param localFrame
     *         Number of local containing the current frame.
     * @param restores
     *         Restore codes for each interruptible method call.
     * @param startIndex
     *         First method index, should be -1 for run(), 0 otherwise.
     * @return Generated restore code.
     */
    protected InsnList restoreCodeDispatcher(int localFrame, List<LabelNode> restores, int startIndex) {
        requireThat(restores, "restores").isNotEmpty();

        var instructions = new InsnList();

        if (restores.size() == 1) {
            // Just one method call -> nothing to dispatch -> execute directly.
            instructions.add(new JumpInsnNode(GOTO, restores.get(0)));
            return instructions;
        }

        if (restores.size() == 2) {
            // Two restore codes -> a conditional jump is shorter than a switch.
            // if (currentFrame.method == startIndex) "GOTO" first restore code, else "GOTO" second restore code.
            instructions.add(threadCode.pushMethod(localFrame));
            instructions.add(new JumpInsnNode(startIndex == 0 ? IFEQ : IFLT, restores.get(0)));
            instructions.add(new JumpInsnNode(GOTO, restores.get(1)));
            return instructions;
        }

        var defaultLabel = new LabelNode();
        restores.replaceAll(label -> label != null ? label : defaultLabel);

        // switch(currentFrame.method) // Branch to specific restore code.
        instructions.add(threadCode.pushMethod(localFrame));
        instructions.add(new TableSwitchInsnNode(startIndex, startIndex + restores.size() - 1, defaultLabel, restores.toArray(LabelNode[]::new)));

        // Default case -> may not happen -> throw IllegalThreadStateException.
        instructions.add(defaultLabel);
        instructions.add(new TypeInsnNode(NEW, "java/lang/IllegalThreadStateException"));
        instructions.add(new InsnNode(DUP));
        instructions.add(new LdcInsnNode("Invalid method pointer"));
        instructions.add(new MethodInsnNode(INVOKESPECIAL, "java/lang/IllegalThreadStateException", "<init>", "(" + STRING_DESC + ")V", false));
        instructions.add(new InsnNode(ATHROW));

        return instructions;
    }

    //
    // Capture code insertion.
    //

    /**
     * Inserts capture code after method calls.
     * Mainly used for concrete methods.
     */
    protected void insertCaptureCode() {
        var methodCallIndex = 0;
        for (var methodCall : interruptibleMethodCalls) {
            var metaInfo = metaInfo(methodCall);
            createCaptureAndRestoreCode(methodCall, metaInfo, methodCallIndex++, false);
        }
    }

    /**
     * Inserts capture and restore code after method calls.
     * Mainly used for copied concrete methods.
     *
     * @return Labels pointing to the generated restore codes for method calls.
     */
    protected List<LabelNode> insertCaptureAndRestoreCode() {
        var restores = new ArrayList<LabelNode>(interruptibleMethodCalls.size());
        var methodCallIndex = 0;
        for (var methodCall : interruptibleMethodCalls) {
            var metaInfo = metaInfo(methodCall);
            restores.add(createCaptureAndRestoreCode(methodCall, metaInfo, methodCallIndex++, true));
        }

        return restores;
    }

    /**
     * Insert frame capturing and restore code after the given method call.
     *
     * @param methodCall
     *         Method call to generate capturing code for.
     * @param metaInfo
     *         Meta information about method call.
     * @param position
     *         Position of method call in method.
     * @param restore
     *         Generate restore code too?.
     * @return Label to restore code, or null, if no restore code has been generated.
     */
    protected abstract LabelNode createCaptureAndRestoreCode(MethodInsnNode methodCall, MetaInfo metaInfo, int position, boolean restore);

    /**
     * Replace all return instructions by ThreadFinishedException.
     * Needed for transformation of IRunnable.run().
     */
    protected void replaceRunReturns() {
        // TODO 2013-11-24 mh: Implement as method -> call method?

        var exception = new LabelNode();
        for (var returnInstruction : returnInstructions(method)) {
            method.instructions.set(returnInstruction, new JumpInsnNode(GOTO, exception));
        }

        var instructions = new InsnList();
        instructions.add(exception);
        // throw new ThreadFinishedException(this.toString());
        instructions.add(new TypeInsnNode(NEW, THREAD_FINISHED_EXCEPTION_NAME));
        instructions.add(new InsnNode(DUP));
        // TODO 2010-02-02 mh: Use thread name instead of runnable.toString().
        instructions.add(new VarInsnNode(ALOAD, 0));
        instructions.add(new MethodInsnNode(INVOKEVIRTUAL, OBJECT_NAME, "toString", "()" + STRING_DESC, false));
        instructions.add(new MethodInsnNode(INVOKESPECIAL, THREAD_FINISHED_EXCEPTION_NAME, "<init>", "(" + STRING_DESC + ")V", false));
        instructions.add(new InsnNode(ATHROW));
        method.instructions.insert(method.instructions.getLast(), instructions);
    }

    //
    // Stack frame code.
    //

    /**
     * Push method onto frame.
     *
     * @param localFrame
     *         Number of local containing the current frame.
     * @param position
     *         Position of method call.
     * @return Generated capture code.
     */
    protected InsnList setMethod(int localFrame, int position) {
        if (interruptibleMethodCalls.size() <= 1) {
            return new InsnList();
        }

        return threadCode.setMethod(localFrame, position);
    }

    /**
     * Suppress capturing of owner?.
     */
    protected boolean suppressOwner() {
        return false;
    }

    /**
     * Does the method require an owner?
     */
    protected boolean requiresOwner() {
        // Static methods have no owner.
        return !suppressOwner() && isNotStatic(method);
    }

    /**
     * Push owner (this) of the transformed method onto the frame of its caller.
     * The caller needs it to call the transformed method again when restoring.
     *
     * @param localPreviousFrame
     *         Number of local containing the previous frame.
     * @return Generated capture code.
     */
    protected InsnList setOwner(int localPreviousFrame) {
        if (!requiresOwner()) {
            return new InsnList();
        }

        return threadCode.setOwner(localPreviousFrame);
    }

    /**
     * Remove the owner of a replaced interrupt method call from the stack.
     * Interrupt methods have no parameters, so the owner is the only remainder of the call.
     * <p>
     * If the owner has been loaded directly before the call without any side effects,
     * the loading instructions are removed instead of popping the owner.
     *
     * @param methodCall
     *         Interrupt method call, which will be replaced.
     * @return Generated code.
     */
    protected InsnList popOwner(MethodInsnNode methodCall) {
        var instructions = new InsnList();
        if (isStatic(methodCall)) {
            // No owner.
            return instructions;
        }
        if (removeOwnerLoad(methodCall)) {
            // Loading the owner could be removed.
            return instructions;
        }
        // Remove the owner.
        instructions.add(new InsnNode(POP));
        return instructions;
    }

    /**
     * Remove the instructions loading the owner of a method call,
     * if they directly precede the call (that means, there are even no labels in between)
     * and have no side effects: Either a local is loaded or a field of this.
     * Other fields are not supported, because loading them may throw a {@link NullPointerException}.
     *
     * @param methodCall
     *         Method call.
     * @return Whether the instructions have been removed.
     */
    private boolean removeOwnerLoad(MethodInsnNode methodCall) {
        var load = methodCall.getPrevious();
        if (load == null) {
            return false;
        }

        if (load.getOpcode() == ALOAD) {
            // Remove the load of the owner from a local.
            method.instructions.remove(load);
            return true;
        }

        var loadThis = load.getPrevious();
        if (load.getOpcode() == GETFIELD &&
            !isStatic(method) &&
            loadThis instanceof VarInsnNode loadLocal && loadLocal.getOpcode() == ALOAD && loadLocal.var == 0) {
            // Remove the load of the owner from a field of "this".
            method.instructions.remove(load);
            method.instructions.remove(loadThis);
            return true;
        }

        return false;
    }

    /**
     * Restore owner.
     *
     * @param methodCall
     *         Method call to process.
     * @param metaInfo
     *         Meta information about method call.
     * @param localFrame
     *         Number of local containing the current frame.
     * @return Generated restore code.
     */
    protected InsnList pushOwner(MethodInsnNode methodCall, MetaInfo metaInfo, int localFrame) {
        var instructions = new InsnList();

        if (isSelfCall(method, methodCall, metaInfo)) {
            // Self call: owner == this.
            instructions.add(new VarInsnNode(ALOAD, 0));
        } else if (isNotStatic(methodCall)) {
            // Get owner.
            instructions.add(threadCode.pushOwner(localFrame));
            instructions.add(new TypeInsnNode(CHECKCAST, methodCall.owner));
        }

        return instructions;
    }

    //
    // Instructions helper.
    //

    /**
     * Replace instruction.
     *
     * @param instruction
     *         Instruction to replace.
     * @param replacement
     *         Replacement.
     */
    protected void replace(AbstractInsnNode instruction, InsnList replacement) {
        method.instructions.insert(instruction, replacement);
        method.instructions.remove(instruction);
    }

    /**
     * Insert label before all instructions.
     *
     * @return Existing label, if there is already a label at the start of the method, new label otherwise.
     */
    protected LabelNode insertLabelAtStart() {
        var first = method.instructions.getFirst();
        var label = searchLabel(first, AbstractInsnNode::getNext);
        if (label == null) {
            label = new LabelNode();
            method.instructions.insertBefore(first, label);
        }

        return label;
    }

    /**
     * Insert label before instruction.
     *
     * @param instruction
     *         Instruction to insert label before.
     * @return Existing label, if there is already a label before the instruction, new label otherwise.
     */
    protected LabelNode insertLabelBefore(AbstractInsnNode instruction) {
        var label = searchLabel(instruction, AbstractInsnNode::getPrevious);
        if (label == null) {
            label = new LabelNode();
            method.instructions.insertBefore(instruction, label);
        }

        return label;
    }

    /**
     * Insert label after instruction.
     *
     * @param instruction
     *         Instruction to insert label after.
     * @return Existing label, if there is already a label after the instruction, new label otherwise.
     */
    protected LabelNode insertLabelAfter(AbstractInsnNode instruction) {
        var label = searchLabel(instruction, AbstractInsnNode::getNext);
        if (label == null) {
            label = new LabelNode();
            method.instructions.insert(instruction, label);
        }

        return label;
    }

    /**
     * Insert label after all instructions.
     *
     * @return Existing label, if there is already a label at the end of the method, new label otherwise.
     */
    protected LabelNode insertLabelAtEnd() {
        var last = method.instructions.getLast();
        var label = searchLabel(last, AbstractInsnNode::getPrevious);
        if (label == null) {
            label = new LabelNode();
            method.instructions.insert(last, label);
        }

        return label;
    }

    /**
     * Search label node. Stops at first real instruction.
     *
     * @param start
     *         Instruction to start search at.
     * @param direction
     *         Direction of search.
     * @return Label, if there is a label before any real instruction, null otherwise.
     */
    private @Nullable LabelNode searchLabel(AbstractInsnNode start, Function<AbstractInsnNode, AbstractInsnNode> direction) {
        for (var l = start; l != null && l.getOpcode() < 0; l = direction.apply(l)) {
            if (l instanceof LabelNode labelNode) {
                return labelNode;
            }
        }

        return null;
    }
}
