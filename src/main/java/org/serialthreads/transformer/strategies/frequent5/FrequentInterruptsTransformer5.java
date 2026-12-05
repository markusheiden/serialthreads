package org.serialthreads.transformer.strategies.frequent5;

import org.jspecify.annotations.Nullable;
import org.objectweb.asm.tree.ClassNode;
import org.objectweb.asm.tree.MethodNode;
import org.objectweb.asm.tree.analysis.AnalyzerException;
import org.serialthreads.context.SerialThreadExecutor;
import org.serialthreads.context.Stack;
import org.serialthreads.context.StackFrame;
import org.serialthreads.transformer.NotTransformableException;
import org.serialthreads.transformer.classcache.IClassInfoCache;
import org.serialthreads.transformer.strategies.AbstractTransformer;

import java.util.ArrayList;
import java.util.List;

import static org.objectweb.asm.Opcodes.V1_7;
import static org.objectweb.asm.Opcodes.V9;
import static org.serialthreads.transformer.code.MethodCode.isAbstract;
import static org.serialthreads.transformer.code.MethodCode.isInterface;
import static org.serialthreads.transformer.code.MethodCode.isRun;

/**
 * Strategy {@value #STRATEGY}:
 * Passes the frame as additional parameter to the interruptible methods,
 * the thread is fetched from the frame when needed.
 * The methods return, whether they have been interrupted, their return values are passed via the frame of the caller.
 * The call stack is restored lazily:
 * Each captured frame holds a continuation (a lambda) calling a static copy of its method,
 * which gets the frame as its only parameter.
 * To resume a thread just the method of the innermost captured frame is continued, see {@link Stack#resume()}.
 * Its callers stay captured, each of them is continued not until its callee exits.
 * A method interrupted directly before returning a local, a constant or nothing is not continued at all,
 * it returns its value already when interrupting.
 * <p>
 * This transformation needs no static thread holder, {@link SerialThreadExecutor} can be used.
 */
public class FrequentInterruptsTransformer5 extends AbstractTransformer {
    /**
     * Strategy name.
     */
    public static final String STRATEGY = "FREQUENT5";

    /**
     * Constructor.
     *
     * @param classInfoCache
     *         Class cache to use.
     */
    public FrequentInterruptsTransformer5(IClassInfoCache classInfoCache) {
        super(classInfoCache, StackFrame.DEFAULT_FRAME_SIZE);
    }

    @Override
    protected @Nullable List<MethodNode> doTransformMethod(ClassNode clazz, MethodNode method) throws AnalyzerException {
        if (isRun(clazz, method, classInfoCache)) {
            return doTransformRun(clazz, method);
        }

        if (isAbstract(method)) {
            // Abstract methods need no copy, because copies are never called by their name.
            return List.of(
                    new OriginalMethodTransformer(clazz, method, classInfoCache).transform());
        }

        var result = new ArrayList<MethodNode>(2);
        // The copy has to be created from the original method before the original method is transformed.
        var copy = new CopyMethodTransformer(clazz, method, classInfoCache).transform();
        if (copy != null) {
            checkVersion(clazz);
            result.add(copy);
        }
        result.add(new OriginalMethodTransformer(clazz, method, classInfoCache).transform());

        return result;
    }

    /**
     * Check that the class file version supports invokedynamic (for lambdas) and private static methods.
     *
     * @param clazz
     *         Class to transform.
     */
    private void checkVersion(ClassNode clazz) {
        var version = clazz.version & 0xFFFF;
        if (version < (isInterface(clazz) ? V9 : V1_7)) {
            throw new NotTransformableException(
                    "Class file version " + version + " of " + clazz.name + " is too old for " + this);
        }
    }

    /**
     * Execute byte code transformation on run method.
     *
     * @param clazz
     *         Class to transform.
     * @param method
     *         Method node to transform.
     * @return Transformed methods.
     */
    private @Nullable List<MethodNode> doTransformRun(ClassNode clazz, MethodNode method) throws AnalyzerException {
        if (isInterface(clazz) || isAbstract(method)) {
            // Do not transform IRunnable.run() itself.
            return null;
        }

        // Take special care of run method.
        return List.of(
                new RunMethodTransformer(clazz, method, classInfoCache).transform());
    }

    @Override
    public String toString() {
        return "Transformer " + STRATEGY;
    }
}
