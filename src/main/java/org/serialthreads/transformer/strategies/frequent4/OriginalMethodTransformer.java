package org.serialthreads.transformer.strategies.frequent4;

import org.objectweb.asm.tree.ClassNode;
import org.objectweb.asm.tree.InsnList;
import org.objectweb.asm.tree.MethodNode;
import org.objectweb.asm.tree.VarInsnNode;
import org.objectweb.asm.tree.analysis.AnalyzerException;
import org.serialthreads.transformer.classcache.IClassInfoCache;

import static org.objectweb.asm.Opcodes.ALOAD;
import static org.objectweb.asm.Opcodes.ASTORE;
import static org.serialthreads.transformer.code.MethodCode.isAbstract;

/**
 * Method transformer for original methods.
 * <p>
 * A method gets its frame at its start, if it passes the frame to called methods.
 * If the frame is used by interrupts only, the method gets it not until capturing it:
 * Interrupts are rare compared to calls of the method, and the capture code always returns.
 */
class OriginalMethodTransformer extends MethodTransformer {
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
    protected OriginalMethodTransformer(ClassNode clazz, MethodNode method, IClassInfoCache classInfoCache) {
        super(clazz, method, classInfoCache);
    }

    /**
     * Transform method.
     *
     * @return Transformed method.
     * @throws AnalyzerException
     *         In case of incorrect byte code of the original method.
     */
    public MethodNode transform() throws AnalyzerException {
        var concrete = !isAbstract(method);
        if (concrete) {
            shiftLocals();
            analyze();

            replaceReturns();
            insertCaptureCode();
            createRestoreHandlerMethod();
            addFrame();
            fixMaxs();
            nameLocals();
        }

        method.desc = changeDesc(method.desc);

        return method;
    }

    /**
     * Insert frame restoring code at the begin of an interruptible method.
     */
    private void createRestoreHandlerMethod() {
        logger.debug("    Creating restore handler for method");

        var instructions = new InsnList();

        // The caller needs the owner to call this method again when restoring.
        // if (requiresOwner()) previousFrame.owner = this;
        instructions.add(setOwner(localPreviousFrame));

        // A lazy frame is fetched right before capturing it, see getFrameForInterrupt().
        if (!needsFrame()) {
            // Reuse previousFrame for return value.
            // frame = previousFrame;
            instructions.add(new VarInsnNode(ALOAD, localPreviousFrame));
            instructions.add(new VarInsnNode(ASTORE, localFrame));
        } else if (!isFrameLazy()) {
            // frame = previousFrame.next; // etc.
            instructions.add(threadCode.getNextFrame(localPreviousFrame, localFrame, true));
        }

        method.instructions.insertBefore(method.instructions.getFirst(), instructions);
    }

    @Override
    protected InsnList getFrameForInterrupt() {
        if (!isFrameLazy()) {
            return new InsnList();
        }

        // frame = previousFrame.next; // etc.
        return threadCode.getNextFrame(localPreviousFrame, localFrame, true);
    }

    @Override
    protected int localFrameForReturn() {
        // A lazy frame is not available at returns, but the previous frame belongs to the same thread.
        return localPreviousFrame;
    }

    /**
     * Does the method get its frame not until capturing it?
     */
    private boolean isFrameLazy() {
        return needsFrame() && isFrameUsedByInterruptsOnly();
    }
}
