package org.serialthreads.transformer.strategies.frequent6;

import org.objectweb.asm.tree.ClassNode;
import org.objectweb.asm.tree.InsnList;
import org.objectweb.asm.tree.LabelNode;
import org.objectweb.asm.tree.MethodNode;
import org.objectweb.asm.tree.analysis.AnalyzerException;
import org.serialthreads.context.Stack;
import org.serialthreads.transformer.classcache.IClassInfoCache;
import org.serialthreads.transformer.code.ThreadCode;
import org.serialthreads.transformer.strategies.MetaInfo;

import java.util.List;

import static org.serialthreads.transformer.strategies.MetaInfo.TAG_INTERRUPT;

/**
 * Method transformer for run methods.
 * <p>
 * The run method resumes the innermost captured frame ({@link Stack#frame}), see {@link ThreadCode#resume}.
 * It continues itself not until all methods called by it have exited.
 * <p>
 * If the run method contains no interruptible method calls but interrupts, there are no other captured frames:
 * The frame to resume at is always the frame of the run method, as initialized by the stack.
 * So the run method neither resumes nor sets the frame to resume at, it just continues itself.
 */
class RunMethodTransformer extends MethodTransformer {
    /**
     * Local holding the frame which is continued, when resuming.
     */
    private final int localResumedFrame;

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
    protected RunMethodTransformer(ClassNode clazz, MethodNode method, IClassInfoCache classInfoCache) {
        super(clazz, method, classInfoCache);

        // The run method has no previous frame, so its local is free.
        this.localResumedFrame = localPreviousFrame;
    }

    /**
     * Transform method.
     *
     * @return Transformed method.
     * @throws AnalyzerException
     *         In case of incorrect byte code of the original method.
     */
    public MethodNode transform() throws AnalyzerException {
        shiftLocals();
        analyze();

        replaceRunReturns();
        var restores = insertRestorePoints();
        createRestoreHandler(restores);
        addFrame();
        fixMaxs();
        nameLocals();

        return method;
    }

    @Override
    protected void nameLocals() {
        nameLocal(localResumedFrame, FRAME_IMPL_DESC, "resumedFrame");
        nameLocal(localFrame, FRAME_IMPL_DESC, "frame");
    }

    @Override
    protected InsnList pushPreviousFrame() {
        throw new IllegalStateException("The run method has no previous frame and no tail calls");
    }

    @Override
    protected boolean isRestored(int position) {
        // The run method continues itself at all of its restore points.
        return true;
    }

    @Override
    protected InsnList captureContinuation(MetaInfo metaInfo, int position) {
        // The run method is not continued via a continuation, it continues itself:
        // Its restore code dispatcher needs the position of the restore point.
        var instructions = new InsnList();
        if (restorePoints() > 1) {
            // frame.method = position;
            instructions.add(threadCode.setMethod(localFrame, position));
        }
        return instructions;
    }

    @Override
    protected InsnList setInnermostFrame() {
        return callsMethods() ? super.setInnermostFrame() : new InsnList();
    }

    /**
     * Insert frame restoring code at the begin of the run() method.
     *
     * @param restores
     *         Labels pointing to the generated restore codes for method calls.
     */
    private void createRestoreHandler(List<LabelNode> restores) {
        if (restores.isEmpty()) {
            logger.debug("    No restore handler needed for run");
            return;
        }

        logger.debug("    Creating restore handler for run");

        var instructions = new InsnList();

        // frame = this.$$frame$$;
        instructions.add(threadCode.getRunFrame(clazz.name, localFrame));

        if (callsMethods()) {
            // Continue the methods called by run, starting at the innermost captured frame.
            // Returns, if the thread has been interrupted again.
            instructions.add(threadCode.resume(localFrame, localResumedFrame));
        }

        // All methods called by run have exited -> continue run itself.

        // Add label for first call of run() at index -1, see "startIndex" below.
        // Empty frames are expected to have method == -1.
        var startRun = new LabelNode();
        restores.add(0, startRun);

        instructions.add(restoreCodeDispatcher(localFrame, restores, -1));

        // Dummy startup code.
        instructions.add(startRun);

        // Reset method to 0 for the case that there is just one normal restore code (except startRun),
        // because if there is just one normal restore code, the method index will not be captured.
        // So we set the correct one (0) for this case.
        if (restores.size() == 2) {
            instructions.add(threadCode.setMethod(localFrame, 0));
        }
        // Continue with normal code.

        method.instructions.insertBefore(method.instructions.getFirst(), instructions);
    }

    /**
     * Does the run method call interruptible methods other than interrupts?
     * These are the methods which have frames of their own.
     */
    private boolean callsMethods() {
        return interruptibleMethodCalls.stream()
                .anyMatch(methodCall -> !metaInfo(methodCall).tags.contains(TAG_INTERRUPT));
    }
}
