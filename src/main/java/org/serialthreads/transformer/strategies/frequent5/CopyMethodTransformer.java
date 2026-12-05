package org.serialthreads.transformer.strategies.frequent5;

import org.jspecify.annotations.Nullable;
import org.objectweb.asm.tree.ClassNode;
import org.objectweb.asm.tree.InsnList;
import org.objectweb.asm.tree.InsnNode;
import org.objectweb.asm.tree.LabelNode;
import org.objectweb.asm.tree.MethodNode;
import org.objectweb.asm.tree.TypeInsnNode;
import org.objectweb.asm.tree.VarInsnNode;
import org.objectweb.asm.tree.analysis.AnalyzerException;
import org.serialthreads.context.IContinuation;
import org.serialthreads.context.Stack;
import org.serialthreads.transformer.classcache.IClassInfoCache;
import org.serialthreads.transformer.code.MethodNodeCopier;
import org.serialthreads.transformer.strategies.MetaInfo;

import java.util.List;

import static org.objectweb.asm.Opcodes.ACC_BRIDGE;
import static org.objectweb.asm.Opcodes.ACC_FINAL;
import static org.objectweb.asm.Opcodes.ACC_PRIVATE;
import static org.objectweb.asm.Opcodes.ACC_PROTECTED;
import static org.objectweb.asm.Opcodes.ACC_PUBLIC;
import static org.objectweb.asm.Opcodes.ACC_STATIC;
import static org.objectweb.asm.Opcodes.ACC_SYNTHETIC;
import static org.objectweb.asm.Opcodes.ACC_VARARGS;
import static org.objectweb.asm.Opcodes.ACONST_NULL;
import static org.objectweb.asm.Opcodes.ALOAD;
import static org.objectweb.asm.Opcodes.ASTORE;
import static org.objectweb.asm.Opcodes.CHECKCAST;
import static org.serialthreads.transformer.code.MethodCode.methodName;

/**
 * Method transformer for copied methods.
 * <p>
 * Copied methods continue the execution of a captured frame, they are called only by {@link Stack#resume()}.
 * To be callable as {@link IContinuation}, all copied methods are static and get just their frame.
 * The owner of the original method is restored from the frame.
 */
class CopyMethodTransformer extends MethodTransformer {
    /**
     * Parameter holding the frame in copied methods.
     */
    private static final int PARAM_FRAME = 0;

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
    protected CopyMethodTransformer(ClassNode clazz, MethodNode method, IClassInfoCache classInfoCache) {
        super(clazz, MethodNodeCopier.copy(method), classInfoCache);
    }

    /**
     * Transform method.
     *
     * @return Transformed method, or null, if the method needs no copy, because it has no restore points.
     * @throws AnalyzerException
     *         In case of incorrect byte code of the original method.
     */
    public @Nullable MethodNode transform() throws AnalyzerException {
        shiftLocals();
        analyze();

        if (!needsFrame()) {
            // Copied method not needed, because the method never captures a frame.
            return null;
        }

        replaceReturns();
        var restores = insertCaptureCode(true);
        createRestoreHandler(restores);
        addFrame();
        fixMaxs();
        nameLocals();

        // Up to here the method has been handled like the original method to get the same layout of the frame.
        // Now make it static with the frame as its only parameter.
        method.access &= ~(ACC_PUBLIC | ACC_PROTECTED | ACC_FINAL | ACC_BRIDGE | ACC_VARARGS);
        method.access |= ACC_PRIVATE | ACC_STATIC | ACC_SYNTHETIC;
        method.name = copyName;
        method.desc = COPY_DESC;
        method.signature = null;
        method.parameters = null;
        method.visibleParameterAnnotations = null;
        method.invisibleParameterAnnotations = null;
        clazz.methods.add(method);

        logger.debug("      Copied method {}", methodName(clazz, method));

        return method;
    }

    @Override
    protected InsnList pushPreviousFrame() {
        return threadCode.pushPreviousFrame(localFrame);
    }

    @Override
    protected InsnList captureContinuation(MetaInfo metaInfo) {
        // The frame still contains the owner and the continuation from the capture by the original method.
        return new InsnList();
    }

    @Override
    protected InsnList restoreOwner(MetaInfo metaInfo) {
        var instructions = new InsnList();
        if (needsOwner(metaInfo)) {
            // this = (Owner) frame.owner;
            instructions.add(threadCode.pushOwner(localFrame));
            instructions.add(new TypeInsnNode(CHECKCAST, clazz.name));
            instructions.add(new VarInsnNode(ASTORE, 0));
        } else if (requiresOwner()) {
            // The owner has not been captured, because it is not used anymore.
            // Local 0 still contains the frame, so clear it to keep its type consistent.
            // this = null;
            instructions.add(new InsnNode(ACONST_NULL));
            instructions.add(new VarInsnNode(ASTORE, 0));
        }
        return instructions;
    }

    /**
     * Insert frame restoring code at the beginning of a copied method.
     *
     * @param restores
     *         Labels pointing to the generated restore codes for method calls.
     */
    private void createRestoreHandler(List<LabelNode> restores) {
        logger.debug("    Creating restore handler for copied method");

        var instructions = new InsnList();

        // Move the frame out of the way of the locals of the original method.
        // frame = param;
        instructions.add(new VarInsnNode(ALOAD, PARAM_FRAME));
        instructions.add(new VarInsnNode(ASTORE, localFrame));

        // The owner is restored at the restore points, if needed.

        // Restore code dispatcher.
        instructions.add(restoreCodeDispatcher(localFrame, restores, 0));

        method.instructions.insertBefore(method.instructions.getFirst(), instructions);
    }
}
