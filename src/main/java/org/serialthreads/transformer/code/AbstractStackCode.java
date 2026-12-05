package org.serialthreads.transformer.code;

import org.objectweb.asm.Handle;
import org.objectweb.asm.Type;
import org.objectweb.asm.tree.FieldInsnNode;
import org.objectweb.asm.tree.FieldNode;
import org.objectweb.asm.tree.InsnList;
import org.objectweb.asm.tree.InsnNode;
import org.objectweb.asm.tree.InvokeDynamicInsnNode;
import org.objectweb.asm.tree.JumpInsnNode;
import org.objectweb.asm.tree.LabelNode;
import org.objectweb.asm.tree.MethodInsnNode;
import org.objectweb.asm.tree.TypeInsnNode;
import org.objectweb.asm.tree.VarInsnNode;
import org.serialthreads.context.IContinuation;
import org.serialthreads.context.SerialThread;
import org.serialthreads.context.SerialThreadManager;
import org.serialthreads.context.Stack;
import org.serialthreads.context.StackFrame;

import java.lang.invoke.CallSite;
import java.lang.invoke.LambdaMetafactory;
import java.lang.invoke.MethodHandle;
import java.lang.invoke.MethodHandles;
import java.lang.invoke.MethodType;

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
import static org.objectweb.asm.Opcodes.IF_ACMPNE;
import static org.objectweb.asm.Opcodes.ICONST_0;
import static org.objectweb.asm.Opcodes.ICONST_1;
import static org.objectweb.asm.Opcodes.IFNONNULL;
import static org.objectweb.asm.Opcodes.INVOKESPECIAL;
import static org.objectweb.asm.Opcodes.INVOKESTATIC;
import static org.objectweb.asm.Opcodes.INVOKEVIRTUAL;
import static org.objectweb.asm.Opcodes.NEW;
import static org.objectweb.asm.Opcodes.POP;
import static org.objectweb.asm.Opcodes.PUTFIELD;
import static org.objectweb.asm.Opcodes.SWAP;
import static org.objectweb.asm.Type.BOOLEAN_TYPE;
import static org.serialthreads.transformer.code.IntValueCode.push;

/**
 * Base code that is independent of stack frame storage algorithm.
 */
public abstract class AbstractStackCode implements ThreadCode {
    private static final String CONTINUATION_DESC = Type.getType(IContinuation.class).getDescriptor();

    /**
     * Type of {@link IContinuation#resume(StackFrame)}.
     */
    private static final Type CONTINUATION_TYPE = Type.getMethodType(BOOLEAN_TYPE, Type.getType(StackFrame.class));

    /**
     * Bootstrap method for lambdas.
     */
    private static final Handle LAMBDA_METAFACTORY = new Handle(
            H_INVOKESTATIC,
            Type.getInternalName(LambdaMetafactory.class),
            "metafactory",
            Type.getMethodDescriptor(
                    Type.getType(CallSite.class),
                    Type.getType(MethodHandles.Lookup.class),
                    Type.getType(String.class),
                    Type.getType(MethodType.class),
                    Type.getType(MethodType.class),
                    Type.getType(MethodHandle.class),
                    Type.getType(MethodType.class)),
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

        // frame = previousFrame.next;
        instructions.add(new VarInsnNode(ALOAD, localPreviousFrame));
        instructions.add(new FieldInsnNode(GETFIELD, FRAME_IMPL_NAME, "next", FRAME_IMPL_DESC));
        if (addIfNotPresent) {
            var normal = new LabelNode();

            instructions.add(new InsnNode(DUP));
            instructions.add(new JumpInsnNode(IFNONNULL, normal));
            instructions.add(new InsnNode(POP));
            // frame = previousFrame.addFrame();
            instructions.add(new VarInsnNode(ALOAD, localPreviousFrame));
            instructions.add(new MethodInsnNode(INVOKEVIRTUAL, FRAME_IMPL_NAME, "addFrame", "()" + FRAME_IMPL_DESC, false));
            instructions.add(normal);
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
        var changed = new LabelNode();
        var done = new LabelNode();
        // continuation = Owner::method;
        // The call site is linked once to a constant lambda, so this does not allocate.
        // Other than a method handle, the lambda can be inlined by the JIT compiler at the call of the continuation.
        instructions.add(new InvokeDynamicInsnNode(
                "resume",
                "()" + CONTINUATION_DESC,
                LAMBDA_METAFACTORY,
                CONTINUATION_TYPE,
                method,
                CONTINUATION_TYPE));
        // if (frame.continuation != continuation) "GOTO" changed.
        instructions.add(new InsnNode(DUP));
        instructions.add(new VarInsnNode(ALOAD, localFrame));
        instructions.add(new FieldInsnNode(GETFIELD, FRAME_IMPL_NAME, "continuation", CONTINUATION_DESC));
        instructions.add(new JumpInsnNode(IF_ACMPNE, changed));
        // Unchanged: Avoid the store of the reference and its GC barrier.
        instructions.add(new InsnNode(POP));
        instructions.add(new JumpInsnNode(GOTO, done));
        // frame.continuation = continuation;
        instructions.add(changed);
        instructions.add(new VarInsnNode(ALOAD, localFrame));
        instructions.add(new InsnNode(SWAP));
        instructions.add(new FieldInsnNode(PUTFIELD, FRAME_IMPL_NAME, "continuation", CONTINUATION_DESC));
        instructions.add(done);
        return instructions;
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
    public InsnList pushResume(int localFrame) {
        var instructions = new InsnList();
        // stack = frame.stack.resume();
        instructions.add(pushThread(localFrame));
        instructions.add(new MethodInsnNode(INVOKEVIRTUAL, THREAD_IMPL_NAME, "resume", "()Z", false));
        return instructions;
    }
}
