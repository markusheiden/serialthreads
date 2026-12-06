package org.serialthreads.transformer.analyzer;

import org.jspecify.annotations.Nullable;
import org.objectweb.asm.Type;
import org.objectweb.asm.tree.ClassNode;
import org.objectweb.asm.tree.IincInsnNode;
import org.objectweb.asm.tree.MethodNode;
import org.objectweb.asm.tree.analysis.Analyzer;
import org.objectweb.asm.tree.analysis.AnalyzerException;
import org.objectweb.asm.tree.analysis.BasicValue;
import org.objectweb.asm.tree.analysis.Frame;
import org.serialthreads.transformer.classcache.IClassInfoCache;

import java.util.ArrayList;
import java.util.HashMap;
import java.util.Map;
import java.util.NavigableSet;
import java.util.Set;
import java.util.SortedSet;
import java.util.TreeSet;

import static java.util.Objects.requireNonNull;
import static org.serialthreads.transformer.analyzer.ExtendedValue.thisValue;
import static org.serialthreads.transformer.code.MethodCode.isInterface;
import static org.serialthreads.transformer.code.MethodCode.isNotStatic;
import static org.serialthreads.transformer.code.MethodCode.isThisAssigned;
import static org.serialthreads.transformer.code.MethodCode.load;
import static org.serialthreads.transformer.code.MethodCode.store;

/**
 * Extended analyzer.
 * Supports detection of "this" and method parameters in the locals and on the stack.
 * Always uses a verifier as interpreter.
 */
public class ExtendedAnalyzer extends Analyzer<BasicValue> {
    /**
     * Opcodes considered as starting points.
     * Jump instructions have to be considered too, because of methods with an endless loop (-> no return).
     */
    private static final Set<Integer> STARTING_POINT_OPCODES = Set.of(
            IRETURN, LRETURN, FRETURN, DRETURN, ARETURN, RETURN,
            ATHROW,
            GOTO,
            IFEQ, IFNE, IFLT, IFGE, IFGT, IFLE,
            IF_ICMPEQ, IF_ICMPNE, IF_ICMPLT, IF_ICMPGE, IF_ICMPGT, IF_ICMPLE,
            IF_ACMPEQ, IF_ACMPNE
    );

    /**
     * Backward flow of instructions.
     * To instruction index -> From instruction index.
     */
    private final Map<Integer, NavigableSet<Integer>> backflow = new HashMap<>();

    /**
     * Analyze a method to compute its frames.
     *
     * @param clazz
     *         Owner of method.
     * @param method
     *         Method.
     * @param classInfoCache
     *         Class info cache.
     * @return Frames.
     * @throws AnalyzerException
     *         In case of incorrect byte code of the original method.
     */
    public static @Nullable ExtendedFrame[] analyze(ClassNode clazz, MethodNode method, IClassInfoCache classInfoCache)
            throws AnalyzerException {
        return create(clazz, classInfoCache).analyze(clazz.name, method);
    }

    /**
     * Constructs a new {@link ExtendedAnalyzer} to analyze a specific class.
     * This class will not be loaded into the JVM since it may be incorrect.
     *
     * @param clazz
     *         Owner of method.
     * @param classInfoCache
     *         Class info cache.
     */
    public static ExtendedAnalyzer create(ClassNode clazz, IClassInfoCache classInfoCache) {
        var classType = Type.getObjectType(clazz.name);
        var superClassType = Type.getObjectType(clazz.superName);
        var interfaceTypes = new ArrayList<Type>(clazz.interfaces.size());
        for (var interfaceName : clazz.interfaces) {
            interfaceTypes.add(Type.getObjectType(interfaceName));
        }
        var isInterface = isInterface(clazz);

        return new ExtendedAnalyzer(
                new ExtendedVerifier(classInfoCache, classType, superClassType, interfaceTypes, isInterface));
    }

    /**
     * Constructs a new {@link ExtendedAnalyzer}.
     *
     * @param verifier
     *         Verifier.
     */
    public ExtendedAnalyzer(ExtendedVerifier verifier) {
        super(verifier);
    }

    @Override
    public @Nullable ExtendedFrame[] getFrames() {
        var frames = super.getFrames();
        var result = new @Nullable ExtendedFrame[frames.length];
        System.arraycopy(frames, 0, result, 0, frames.length);
        return result;
    }

    @Override
    public @Nullable ExtendedFrame[] analyze(String owner, MethodNode m) throws AnalyzerException {
        var frames = super.analyze(owner, m);
        var result = new @Nullable ExtendedFrame[frames.length];
        System.arraycopy(frames, 0, result, 0, frames.length);

        var instructions = m.instructions;

        var startingPoints = new TreeSet<Integer>();
        for (var i = 0; i < instructions.size(); i++) {
            var instruction = instructions.get(i);
            if (STARTING_POINT_OPCODES.contains(instruction.getOpcode())) {
                startingPoints.add(i);
            }
        }

        while (!startingPoints.isEmpty()) {
            traceBack(m, startingPoints, result);
        }

        return result;
    }

    /**
     * {@inheritDoc}
     * <p>
     * Marks "this" in the first frame, if it always holds the object the method has been called for.
     * Constructors are excluded, because the final fields of their "this" are not yet initialized.
     */
    @Override
    protected void init(String owner, MethodNode method) {
        if (isNotStatic(method) && !method.name.equals("<init>") && !isThisAssigned(method)) {
            // The first frame always exists, because the first instruction is always reachable.
            var firstFrame = requireNonNull(getFrames()[0]);
            firstFrame.setLocal(0, thisValue(firstFrame.getLocal(0).getType()));
        }
    }

    /**
     * Traces from the last starting point to one of its predecessors, until there is no more predecessor.
     * Updates the needed locals on its way.
     *
     * @param method
     *         Method.
     * @param startingPoints
     *         Starting points.
     * @param frames
     *         Frames.
     */
    private void traceBack(MethodNode method, SortedSet<Integer> startingPoints, @Nullable ExtendedFrame[] frames) {
        // Use last starting point.
        var index = startingPoints.last();
        startingPoints.remove(index);
        var firstFrame = frames[index];
        if (firstFrame == null) {
            // No frame -> unreachable code -> no need to compute.
            return;
        }

        var instructions = method.instructions;
        while (true) {
            var instruction = instructions.get(index);
            // The instruction is the starting point or one of its predecessors, so it is reachable and has a frame.
            var frameBefore = requireNonNull(frames[index]);

            var load = load(instruction);
            if (load != null) {
                frameBefore.neededLocals.add(load.var);
            }
            var store = store(instruction);
            if (store != null) {
                frameBefore.neededLocals.remove(store.var);
            }
            if (instruction instanceof IincInsnNode increment) {
                // An increment reads its local before writing it.
                frameBefore.neededLocals.add(increment.var);
            }

            var froms = backflow.get(index);
            if (froms == null || froms.isEmpty()) {
                // No predecessors at all -> we are finished with the current starting point.
                return;
            }

            // Update needed locals of all other predecessors.
            for (var from : froms) {
                // Control flow edges start at reachable instructions only.
                var fromFrame = requireNonNull(frames[from]);
                var modified = fromFrame.neededLocals.addAll(frameBefore.neededLocals);
                if (modified) {
                    startingPoints.add(from);
                }
            }

            // Move backwards to nearest predecessor.
            index = froms.lower(index);
            if (index == null) {
                // No direct predecessor -> we are finished with the current starting point.
                return;
            }
            startingPoints.remove(index);
        }
    }

    @Override
    protected void newControlFlowEdge(int from, int to) {
        backflow
                .computeIfAbsent(to, k -> new TreeSet<>())
                .add(from);
    }

    @Override
    protected boolean newControlFlowExceptionEdge(int from, int to) {
        newControlFlowEdge(from, to);
        return true;
    }

    @Override
    protected ExtendedFrame newFrame(int nLocals, int nStack) {
        return new ExtendedFrame(nLocals, nStack);
    }

    @Override
    protected ExtendedFrame newFrame(Frame<? extends BasicValue> src) {
        return new ExtendedFrame(src);
    }
}
