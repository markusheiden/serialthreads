package org.serialthreads.transformer.code;

import org.objectweb.asm.Handle;
import org.objectweb.asm.tree.FieldNode;
import org.objectweb.asm.tree.InsnList;
import org.objectweb.asm.tree.MethodInsnNode;
import org.objectweb.asm.tree.MethodNode;
import org.serialthreads.context.Stack;
import org.serialthreads.context.StackFrame;
import org.serialthreads.transformer.strategies.MetaInfo;

/**
 * Capture and restore of stack frames.
 */
public interface ThreadCode {
    //
    // Constructors.
    //

    /**
     * Create field "private (final) $$thread$$" for holding the associated thread.
     *
     * @param finalField
     *         Make field final?.
     */
    FieldNode threadField(boolean finalField);

    /**
     * "thread = new Stack(this, defaultFrameSize); this.$$thread$$ = thread".
     *
     * @param className
     *         Class of this.
     * @param defaultFrameSize
     *         Default size of frames.
     * @param localThread
     *         Number of local containing the thread.
     * @return Generated code.
     */
    InsnList initRunThread(String className, int defaultFrameSize, int localThread);

    /**
     * "this.$$thread$$ = thread".
     *
     * @param className
     *         Class of this.
     * @param localThread
     *         Number of local containing the thread.
     * @return Generated code.
     */
    InsnList initThread(String className, int localThread);

    /**
     * "thread = this.$$thread$$".
     *
     * @param className
     *         Class of this.
     * @param localThread
     *         Number of local to contain the thread.
     * @return Generated code.
     */
    InsnList getRunThread(String className, int localThread);

    /**
     * "thread = SerialThreadManager.getThread()".
     *
     * @param localThread
     *         Number of local to contain the thread.
     * @return Generated code.
     */
    InsnList getThread(int localThread);

    /**
     * "SerialThreadManager.setThread(thread)".
     *
     * @param localThread
     *         Number of local to containing the thread.
     * @return Generated code.
     */
    InsnList setThread(int localThread);

    /**
     * Push "frame.stack" onto stack.
     *
     * @param localFrame
     *         Local with frame.
     * @return Generated code.
     */
    InsnList pushThread(int localFrame);

    /**
     * Create field "$$frame$$" for holding the first frame.
     */
    FieldNode frameField();

    /**
     * Set "this.$$frame$$" to "thread.first".
     *
     * @param localThread
     *         Number of local containing the thread.
     * @param className
     *         Class of this.
     * @return Generated code.
     */
    InsnList initRunFrame(int localThread, String className);

    /**
     * "frame = thread.$$frame$$".
     *
     * @return Generated code.
     */
    InsnList getRunFrame(String className, int localFrame);

    //
    // Capture.
    //

    /**
     * Get the next frame of the current frame and store it in a local.
     * Uses {@link StackFrame#nextFrame()}, if a new frame has to be added when no next frame is present,
     * {@link StackFrame#next} otherwise.
     *
     * @param localPreviousFrame
     *         Number of local containing the previous frame.
     * @param localFrame
     *         Number of local that will hold the current frame.
     * @param addIfNotPresent
     *         Check if next frame is present and add a new one if not?.
     * @return Generated code.
     */
    InsnList getNextFrame(int localPreviousFrame, int localFrame, boolean addIfNotPresent);

    /**
     * Set "this" as {@link StackFrame#owner} into the previous frame.
     *
     * @param localPreviousFrame
     *         Number of local containing the previous frame.
     * @return Generated code.
     */
    InsnList setOwner(int localPreviousFrame);

    /**
     * Save current frameAfter after returning from a method call.
     *
     * @param method
     *         Method containing the method call.
     * @param methodCall
     *         Method call to process.
     * @param metaInfo
     *         Meta information about method call.
     * @param localFrame
     *         Number of local containing the current frame.
     * @return Generated code.
     */
    InsnList captureFrame(MethodNode method, MethodInsnNode methodCall, MetaInfo metaInfo, int localFrame);

    /**
     * Does {@link #captureFrame} save anything into the frame after returning from a method call?
     * If not, the frame is neither needed for capturing nor for restoring.
     *
     * @param method
     *         Method containing the method call.
     * @param methodCall
     *         Method call to process.
     * @param metaInfo
     *         Meta information about method call.
     */
    boolean capturesFrame(MethodNode method, MethodInsnNode methodCall, MetaInfo metaInfo);

    /**
     * Set position as {@link StackFrame#method}.
     *
     * @param localFrame
     *         Number of local containing the current frame.
     * @param position
     *         Position of method call.
     * @return Generated code.
     */
    InsnList setMethod(int localFrame, int position);

    /**
     * Set {@link Stack#serializing}.
     *
     * @param localThread
     *         Number of local containing the thread.
     * @param serializing
     *         Start serializing at interrupt (true) or
     *         stop de-serializing when interrupt location has been reached (false).
     * @return Generated code.
     */
    InsnList setSerializing(int localThread, boolean serializing);

    //
    // Restore.
    //

    /**
     * Push {@link Stack#serializing} onto stack.
     *
     * @param localThread
     *         Number of local containing the thread.
     * @return Generated code.
     */
    InsnList pushSerializing(int localThread);

    /**
     * Get (previous) frame from {@link Stack#frame} and store it to local #localPreviousFrame.
     * <p>
     * Needed just for transformers not passing a {@link StackFrame} as parameter.
     *
     * @param localThread
     *         Number of local containing the thread.
     * @param localPreviousFrame
     *         Number of local containing the previous frame.
     * @return Generated code.
     */
    InsnList getPreviousFrame(int localThread, int localPreviousFrame);

    /**
     * Set frame to {@link Stack#frame}.
     * <p>
     * Needed just for transformers not passing a {@link StackFrame} as parameter.
     *
     * @param localThread
     *         Number of local containing the thread.
     * @param localFrame
     *         Number of local containing the frame.
     * @return Generated code.
     */
    InsnList setFrame(int localThread, int localFrame);

    /**
     * Push {@link StackFrame#owner} onto stack.
     *
     * @param localFrame
     *         Number of local containing the frame.
     * @return Generated code.
     */
    InsnList pushOwner(int localFrame);

    /**
     * Push {@link StackFrame#method} onto stack.
     *
     * @param localFrame
     *         Number of local containing the current frame.
     * @return Generated code.
     */
    InsnList pushMethod(int localFrame);

    /**
     * Restore current frame before resuming the method call.
     *
     * @param method
     *         Method containing the method call.
     * @param methodCall
     *         Method call to process.
     * @param metaInfo
     *         Meta information about method call.
     * @param localFrame
     *         Number of local containing the frame.
     * @return Generated code.
     */
    InsnList restoreFrame(MethodNode method, MethodInsnNode methodCall, MetaInfo metaInfo, int localFrame);

    //
    // Lazy restore: Resume just the innermost captured frame.
    //

    /**
     * Set the method continuing the frame as {@link StackFrame#continuation}.
     * The continuation is just stored, if it has changed:
     * If the same method is captured again and again at the same depth, the frame already contains its continuation.
     * Avoiding these stores makes such call chains up to 16 % faster, the comparison costs nothing measurable otherwise.
     *
     * @param localFrame
     *         Number of local containing the current frame.
     * @param method
     *         Handle of the static method continuing the frame: {@code boolean (StackFrame)}.
     * @return Generated capture code.
     */
    InsnList setContinuation(int localFrame, Handle method);

    /**
     * Set {@link StackFrame#continuation} to a continuation which is known to differ from the current one:
     * "frame.continuation = method".
     *
     * @param localFrame
     *         Number of local containing the current frame.
     * @param method
     *         Static method continuing the frame: {@code boolean (StackFrame)}.
     * @return Generated capture code.
     */
    InsnList setChangedContinuation(int localFrame, Handle method);

    /**
     * Set frame as the innermost captured frame: "frame.stack.frame = frame".
     *
     * @param localFrame
     *         Number of local containing the current frame.
     * @return Generated capture code.
     */
    InsnList setInnermostFrame(int localFrame);

    /**
     * Set frame as the innermost captured frame: "frame.stack.frame = frame".
     * Expects the frame on the stack.
     *
     * @return Generated capture code.
     */
    InsnList setInnermostFrame();

    /**
     * Push {@link StackFrame#previous} onto stack.
     *
     * @param localFrame
     *         Number of local containing the current frame.
     * @return Generated code.
     */
    InsnList pushPreviousFrame(int localFrame);

    /**
     * Resume the execution at the innermost captured frame ({@link Stack#frame}) for a (void) run method.
     * <p>
     * Instead of restoring the whole call stack, just the method of the innermost captured frame is continued.
     * The method of the previous frame is continued not until this method exits, and so on.
     * If the thread is interrupted again, the generated code returns from the run method.
     * Otherwise, the code following the generated code has to continue the run method, to which the first frame belongs.
     * <p>
     * This loop is part of each run method instead of being a method of {@link Stack},
     * because the JIT compilers profile the types of the continuations per call:
     * A call shared by all threads sees the continuations of all threads, so it cannot be inlined,
     * whereas the call of a run method sees just the few continuations of its own thread.
     *
     * @param localFirstFrame
     *         Number of local containing the first frame, the one of the run method.
     * @param localResumedFrame
     *         Number of local for the frame which is continued.
     * @return Generated restore code.
     */
    InsnList resume(int localFirstFrame, int localResumedFrame);
}
