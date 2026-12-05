
package org.serialthreads.transformer.strategies.frequent4;

import org.jspecify.annotations.Nullable;
import org.objectweb.asm.tree.ClassNode;
import org.objectweb.asm.tree.MethodNode;
import org.objectweb.asm.tree.analysis.AnalyzerException;
import org.serialthreads.context.SerialThreadExecutor;
import org.serialthreads.context.StackFrame;
import org.serialthreads.transformer.classcache.IClassInfoCache;
import org.serialthreads.transformer.strategies.AbstractTransformer;

import java.util.List;

import static org.serialthreads.transformer.code.MethodCode.isAbstract;
import static org.serialthreads.transformer.code.MethodCode.isInterface;
import static org.serialthreads.transformer.code.MethodCode.isRun;

/**
 * Strategy {@value #STRATEGY}:
 * Passes the frame as additional parameter to the interruptible methods,
 * the thread is fetched from the frame when needed.
 * The methods return, whether they have been interrupted, their return values are passed via the thread.
 * To resume a thread the whole call stack is restored by calling copies of the interrupted methods,
 * which get the frame as their only parameter.
 * <p>
 * This transformation needs no static thread holder, {@link SerialThreadExecutor} can be used.
 */
public class FrequentInterruptsTransformer4 extends AbstractTransformer {
    /**
     * Strategy name.
     */
    public static final String STRATEGY = "FREQUENT4";

    /**
     * Constructor.
     *
     * @param classInfoCache
     *         Class cache to use.
     */
    public FrequentInterruptsTransformer4(IClassInfoCache classInfoCache) {
        super(classInfoCache, StackFrame.DEFAULT_FRAME_SIZE);
    }

    @Override
    protected @Nullable List<MethodNode> doTransformMethod(ClassNode clazz, MethodNode method) throws AnalyzerException {
        if (isRun(clazz, method, classInfoCache)) {
            return doTransformRun(clazz, method);
        }

        if (!isAbstract(method) && hasNoInterruptibleMethodCalls(method)) {
            // Copied method not needed, because it will never be called.
            // Original method needs to be transformed though, because callers don't know about this fact.
            return List.of(
                    new OriginalMethodTransformer(clazz, method, classInfoCache).transform());
        }

        // "Standard" transformation of interruptible methods.
        return List.of(
                new CopyMethodTransformer(clazz, method, classInfoCache).transform(),
                new OriginalMethodTransformer(clazz, method, classInfoCache).transform());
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
