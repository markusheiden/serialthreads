package org.serialthreads.transformer.code;

import org.objectweb.asm.ConstantDynamic;
import org.objectweb.asm.Handle;
import org.objectweb.asm.Type;
import org.objectweb.asm.tree.FieldInsnNode;
import org.objectweb.asm.tree.FieldNode;
import org.objectweb.asm.tree.InsnList;
import org.objectweb.asm.tree.InsnNode;
import org.objectweb.asm.tree.JumpInsnNode;
import org.objectweb.asm.tree.LabelNode;
import org.objectweb.asm.tree.LdcInsnNode;
import org.objectweb.asm.tree.MethodInsnNode;
import org.objectweb.asm.tree.TypeInsnNode;
import org.objectweb.asm.tree.VarInsnNode;
import org.serialthreads.context.Continuation;
import org.serialthreads.context.SerialThread;
import org.serialthreads.context.SerialThreadManager;
import org.serialthreads.context.Stack;
import org.serialthreads.context.StackFrame;

import java.lang.invoke.MethodHandle;
import java.lang.invoke.MethodHandles;

import static org.objectweb.asm.Opcodes.ACC_FINAL;
import static org.objectweb.asm.Opcodes.ACC_PRIVATE;
import static org.objectweb.asm.Opcodes.ACC_PROTECTED;
import static org.objectweb.asm.Opcodes.ACC_SYNTHETIC;
import static org.objectweb.asm.Opcodes.ALOAD;
import static org.objectweb.asm.Opcodes.ASTORE;
import static org.objectweb.asm.Opcodes.CHECKCAST;
import static org.objectweb.asm.Opcodes.DUP;
import static org.objectweb.asm.Opcodes.GETFIELD;
import static org.objectweb.asm.Opcodes.GOTO;
import static org.objectweb.asm.Opcodes.H_INVOKESTATIC;
import static org.objectweb.asm.Opcodes.ICONST_0;
import static org.objectweb.asm.Opcodes.ICONST_1;
import static org.objectweb.asm.Opcodes.IFEQ;
import static org.objectweb.asm.Opcodes.IF_ACMPEQ;
import static org.objectweb.asm.Opcodes.INVOKESPECIAL;
import static org.objectweb.asm.Opcodes.INVOKESTATIC;
import static org.objectweb.asm.Opcodes.INVOKEVIRTUAL;
import static org.objectweb.asm.Opcodes.NEW;
import static org.objectweb.asm.Opcodes.PUTFIELD;
import static org.objectweb.asm.Opcodes.RETURN;
import static org.objectweb.asm.Opcodes.SWAP;
import static org.serialthreads.transformer.code.IntValueCode.push;

/**
 * Base code that is independent of stack frame storage algorithm.
 */
public abstract class AbstractStackCode implements ThreadCode {
    private static final String CONTINUATION_NAME = Type.getInternalName(Continuation.class);
    private static final String CONTINUATION_DESC = Type.getType(Continuation.class).getDescriptor();

    /**
     * Bootstrap method for continuations: {@link Continuation#bootstrap}.
     */
    private static final Handle CONTINUATION_BOOTSTRAP = new Handle(
            H_INVOKESTATIC,
            CONTINUATION_NAME,
            "bootstrap",
            Type.getMethodDescriptor(
                    Type.getType(Continuation.class),
                    Type.getType(MethodHandles.Lookup.class),
                    Type.getType(String.class),
                    Type.getType(Class.class),
                    Type.getType(MethodHandle.class)),
            false);

    private static final String OBJECT_DESC = Type.getType(Object.class).getDescriptor();
    private static final String MANAGER_NAME = Type.getType(SerialThreadManager.class).getInternalName();
    private static final String THREAD_DESC = Type.getType(SerialThread.class).getDescriptor();
    private static final String THREAD_IMPL_NAME = Type.getType(Stack.class).getInternalName();
    private static final String THREAD_IMPL_DESC = Type.getType(Stack.class).getDescriptor();
    private static final String THREAD = "$$thread$$";
    private static final String FRAME = "$$frame$$";
    private static final String FRAME_IMPL_NAME = Type.getType(StackFrame.class).getInternalName();
    private static final String FRAME_IMPL_DESC = Type.getType(StackFrame.class).getDescriptor();

    //
    // Constructors.
    //

    @Override
    public FieldNode threadField(boolean finalField) {
        int access;
        if (finalField) {
            access = ACC_PRIVATE + ACC_FINAL + ACC_SYNTHETIC;
        } else {
            access = ACC_PROTECTED + ACC_SYNTHETIC;
        }
        return new FieldNode(access, THREAD, THREAD_IMPL_DESC, THREAD_IMPL_DESC, null);
    }

    @Override
    public InsnList initRunThread(String className, int defaultFrameSize, int localThread) {
        var instructions = new InsnList();

        // thread = new Stack(this, defaultFrameSize);
        instructions.add(new TypeInsnNode(NEW, THREAD_IMPL_NAME));
        instructions.add(new InsnNode(DUP));
        instructions.add(new VarInsnNode(ALOAD, 0));
        instructions.add(push(defaultFrameSize));
        instructions.add(new MethodInsnNode(INVOKESPECIAL, THREAD_IMPL_NAME, "<init>", "(" + OBJECT_DESC + "I)V", false));
        instructions.add(new VarInsnNode(ASTORE, localThread));

        // this.$$thread$$ = thread;
        instructions.add(initThread(className, localThread));

        return instructions;
    }

    @Override
    public InsnList initThread(String className, int localThread) {
        var instructions = new InsnList();
        // this.$$thread$$ = stack;
        instructions.add(new VarInsnNode(ALOAD, 0));
        instructions.add(new VarInsnNode(ALOAD, localThread));
        instructions.add(new FieldInsnNode(PUTFIELD, className, THREAD, THREAD_IMPL_DESC));
        return instructions;
    }

    @Override
    public InsnList getRunThread(String className, int localThread) {
        var instructions = new InsnList();
        // stack = this.$$thread$$;
        instructions.add(new VarInsnNode(ALOAD, 0));
        instructions.add(new FieldInsnNode(GETFIELD, className, THREAD, THREAD_IMPL_DESC));
        instructions.add(new VarInsnNode(ASTORE, localThread));
        return instructions;
    }

    @Override
    public InsnList getThread(int localThread) {
        var instructions = new InsnList();
        // thread = SerialThreadManager.getThread();
        instructions.add(new MethodInsnNode(INVOKESTATIC, MANAGER_NAME, "getThread", "()" + THREAD_DESC, false));
        instructions.add(new TypeInsnNode(CHECKCAST, THREAD_IMPL_NAME));
        instructions.add(new VarInsnNode(ASTORE, localThread));
        return instructions;
    }

    @Override
    public InsnList setThread(int localThread) {
        var instructions = new InsnList();
        // SerialThreadManager.setThread(thread);
        instructions.add(new VarInsnNode(ALOAD, localThread));
        instructions.add(new MethodInsnNode(INVOKESTATIC, MANAGER_NAME, "setThread", "(" + THREAD_DESC + ")V", false));
        return instructions;
    }

    @Override
    public InsnList pushThread(int localFrame) {
        var instructions = new InsnList();
        // stack = frame.stack;
        instructions.add(new VarInsnNode(ALOAD, localFrame));
        instructions.add(new FieldInsnNode(GETFIELD, FRAME_IMPL_NAME, "stack", THREAD_IMPL_DESC));
        return instructions;
    }

    @Override
    public FieldNode frameField() {
        return new FieldNode(ACC_PRIVATE + ACC_FINAL + ACC_SYNTHETIC, FRAME, FRAME_IMPL_DESC, FRAME_IMPL_DESC, null);
    }

    @Override
    public InsnList initRunFrame(int localThread, String className) {
        var instructions = new InsnList();
        // this.$$frame$$ = thread.first;
        instructions.add(new VarInsnNode(ALOAD, 0));
        instructions.add(new VarInsnNode(ALOAD, localThread));
        instructions.add(new FieldInsnNode(GETFIELD, THREAD_IMPL_NAME, "first", FRAME_IMPL_DESC));
        instructions.add(new FieldInsnNode(PUTFIELD, className, FRAME, FRAME_IMPL_DESC));
        return instructions;
    }

    @Override
    public InsnList getRunFrame(String className, int localFrame) {
        var instructions = new InsnList();
        // frame = this.$$frame$$;
        instructions.add(new VarInsnNode(ALOAD, 0));
        instructions.add(new FieldInsnNode(GETFIELD, className, FRAME, FRAME_IMPL_DESC));
        instructions.add(new VarInsnNode(ASTORE, localFrame));
        return instructions;
    }

    //
    // Capture.
    //

    @Override
    public InsnList getNextFrame(int localPreviousFrame, int localFrame, boolean addIfNotPresent) {
        var instructions = new InsnList();

        instructions.add(new VarInsnNode(ALOAD, localPreviousFrame));
        if (addIfNotPresent) {
            // frame = previousFrame.nextFrame();
            instructions.add(new MethodInsnNode(INVOKEVIRTUAL, FRAME_IMPL_NAME, "nextFrame", "()" + FRAME_IMPL_DESC, false));
        } else {
            // frame = previousFrame.next;
            instructions.add(new FieldInsnNode(GETFIELD, FRAME_IMPL_NAME, "next", FRAME_IMPL_DESC));
        }
        instructions.add(new VarInsnNode(ASTORE, localFrame));

        return instructions;
    }

    @Override
    public InsnList setOwner(int localPreviousFrame) {
        var instructions = new InsnList();
        // previousFrame.owner = this;
        instructions.add(new VarInsnNode(ALOAD, localPreviousFrame));
        instructions.add(new VarInsnNode(ALOAD, 0));
        instructions.add(new FieldInsnNode(PUTFIELD, FRAME_IMPL_NAME, "owner", OBJECT_DESC));
        return instructions;
    }

    @Override
    public InsnList setMethod(int localFrame, int position) {
        var instructions = new InsnList();
        // frame.method = position;
        instructions.add(new VarInsnNode(ALOAD, localFrame));
        instructions.add(push(position));
        instructions.add(new FieldInsnNode(PUTFIELD, FRAME_IMPL_NAME, "method", "I"));
        return instructions;
    }

    @Override
    public InsnList setSerializing(int localThread, boolean serializing) {
        var instructions = new InsnList();
        // thread.serializing = serializing;
        instructions.add(new VarInsnNode(ALOAD, localThread));
        instructions.add(new InsnNode(serializing ? ICONST_1 : ICONST_0));
        instructions.add(new FieldInsnNode(PUTFIELD, THREAD_IMPL_NAME, "serializing", "Z"));
        return instructions;
    }

    //
    // Restore.
    //

    @Override
    public InsnList pushSerializing(int localThread) {
        var instructions = new InsnList();
        // stack = thread.serializing;
        instructions.add(new VarInsnNode(ALOAD, localThread));
        instructions.add(new FieldInsnNode(GETFIELD, THREAD_IMPL_NAME, "serializing", "Z"));
        return instructions;
    }

    @Override
    public InsnList getPreviousFrame(int localThread, int localPreviousFrame) {
        var instructions = new InsnList();
        // previousFrame = thread.frame;
        instructions.add(new VarInsnNode(ALOAD, localThread));
        instructions.add(new FieldInsnNode(GETFIELD, THREAD_IMPL_NAME, "frame", FRAME_IMPL_DESC));
        instructions.add(new VarInsnNode(ASTORE, localPreviousFrame));
        return instructions;
    }

    @Override
    public InsnList setFrame(int localThread, int localFrame) {
        var instructions = new InsnList();
        // thread.frame = frame;
        instructions.add(new VarInsnNode(ALOAD, localThread));
        instructions.add(new VarInsnNode(ALOAD, localFrame));
        instructions.add(new FieldInsnNode(PUTFIELD, THREAD_IMPL_NAME, "frame", FRAME_IMPL_DESC));
        return instructions;
    }

    @Override
    public InsnList pushOwner(int localFrame) {
        var instructions = new InsnList();
        // stack = frame.owner;
        instructions.add(new VarInsnNode(ALOAD, localFrame));
        instructions.add(new FieldInsnNode(GETFIELD, FRAME_IMPL_NAME, "owner", OBJECT_DESC));
        return instructions;
    }

    @Override
    public InsnList pushMethod(int localFrame) {
        var instructions = new InsnList();
        // stack = frame.method;
        instructions.add(new VarInsnNode(ALOAD, localFrame));
        instructions.add(new FieldInsnNode(GETFIELD, FRAME_IMPL_NAME, "method", "I"));
        return instructions;
    }

    //
    // Lazy restore: Resume just the innermost captured frame.
    //

    @Override
    public InsnList setContinuation(int localFrame, Handle method) {
        var instructions = new InsnList();
        var unchanged = new LabelNode();

        // The continuation is a dynamic constant, which is resolved once to an object calling the method.
        // So it may be loaded twice without allocating, and both loads result in the same object.
        var continuation = continuation(method);

        // if (frame.continuation == continuation) "GOTO" unchanged.
        instructions.add(new VarInsnNode(ALOAD, localFrame));
        instructions.add(new FieldInsnNode(GETFIELD, FRAME_IMPL_NAME, "continuation", CONTINUATION_DESC));
        instructions.add(new LdcInsnNode(continuation));
        instructions.add(new JumpInsnNode(IF_ACMPEQ, unchanged));
        // frame.continuation = continuation;
        instructions.add(new VarInsnNode(ALOAD, localFrame));
        instructions.add(new LdcInsnNode(continuation));
        instructions.add(new FieldInsnNode(PUTFIELD, FRAME_IMPL_NAME, "continuation", CONTINUATION_DESC));
        instructions.add(unchanged);

        return instructions;
    }

    @Override
    public InsnList setChangedContinuation(int localFrame, Handle method) {
        var instructions = new InsnList();
        // frame.continuation = continuation;
        instructions.add(new VarInsnNode(ALOAD, localFrame));
        instructions.add(new LdcInsnNode(continuation(method)));
        instructions.add(new FieldInsnNode(PUTFIELD, FRAME_IMPL_NAME, "continuation", CONTINUATION_DESC));
        return instructions;
    }

    /**
     * Continuation calling a method.
     * <p>
     * The continuation is a dynamic constant, which is resolved once to an object calling the method.
     * So it may be loaded several times without allocating, and all loads result in the same object.
     *
     * @param method
     *         Static method continuing a frame: {@code boolean (StackFrame)}.
     */
    private static ConstantDynamic continuation(Handle method) {
        return new ConstantDynamic("continuation", CONTINUATION_DESC, CONTINUATION_BOOTSTRAP, method);
    }

    @Override
    public InsnList setInnermostFrame(int localFrame) {
        var instructions = new InsnList();
        // frame.stack.frame = frame;
        instructions.add(pushThread(localFrame));
        instructions.add(new VarInsnNode(ALOAD, localFrame));
        instructions.add(new FieldInsnNode(PUTFIELD, THREAD_IMPL_NAME, "frame", FRAME_IMPL_DESC));
        return instructions;
    }

    @Override
    public InsnList setInnermostFrame() {
        var instructions = new InsnList();
        // frame.stack.frame = frame;
        instructions.add(new InsnNode(DUP));
        instructions.add(new FieldInsnNode(GETFIELD, FRAME_IMPL_NAME, "stack", THREAD_IMPL_DESC));
        instructions.add(new InsnNode(SWAP));
        instructions.add(new FieldInsnNode(PUTFIELD, THREAD_IMPL_NAME, "frame", FRAME_IMPL_DESC));
        return instructions;
    }

    @Override
    public InsnList pushPreviousFrame(int localFrame) {
        var instructions = new InsnList();
        // stack = frame.previous;
        instructions.add(new VarInsnNode(ALOAD, localFrame));
        instructions.add(new FieldInsnNode(GETFIELD, FRAME_IMPL_NAME, "previous", FRAME_IMPL_DESC));
        return instructions;
    }

    @Override
    public InsnList resume(int localFirstFrame, int localResumedFrame) {
        var instructions = new InsnList();
        var loop = new LabelNode();
        var exited = new LabelNode();
        var done = new LabelNode();

        // resumedFrame = firstFrame.stack.frame;
        instructions.add(pushThread(localFirstFrame));
        instructions.add(new FieldInsnNode(GETFIELD, THREAD_IMPL_NAME, "frame", FRAME_IMPL_DESC));
        instructions.add(new VarInsnNode(ASTORE, localResumedFrame));

        // while (resumedFrame != firstFrame) {
        instructions.add(loop);
        instructions.add(new VarInsnNode(ALOAD, localResumedFrame));
        instructions.add(new VarInsnNode(ALOAD, localFirstFrame));
        instructions.add(new JumpInsnNode(IF_ACMPEQ, done));

        // Interrupted again: All not yet continued frames are still captured.
        // if (resumedFrame.continuation.resume(resumedFrame)) return;
        instructions.add(new VarInsnNode(ALOAD, localResumedFrame));
        instructions.add(new FieldInsnNode(GETFIELD, FRAME_IMPL_NAME, "continuation", CONTINUATION_DESC));
        instructions.add(new VarInsnNode(ALOAD, localResumedFrame));
        instructions.add(new MethodInsnNode(INVOKEVIRTUAL, CONTINUATION_NAME, "resume", "(" + FRAME_IMPL_DESC + ")Z", false));
        instructions.add(new JumpInsnNode(IFEQ, exited));
        instructions.add(new InsnNode(RETURN));

        // The method exited normally -> continue its caller.
        // resumedFrame = resumedFrame.previous; }
        instructions.add(exited);
        instructions.add(pushPreviousFrame(localResumedFrame));
        instructions.add(new VarInsnNode(ASTORE, localResumedFrame));
        instructions.add(new JumpInsnNode(GOTO, loop));

        instructions.add(done);
        return instructions;
    }
}
