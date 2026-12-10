package org.serialthreads.transformer.strategies.frequent6;

import org.jspecify.annotations.Nullable;
import org.objectweb.asm.tree.ClassNode;
import org.objectweb.asm.tree.InsnList;
import org.objectweb.asm.tree.InsnNode;
import org.objectweb.asm.tree.JumpInsnNode;
import org.objectweb.asm.tree.LabelNode;
import org.objectweb.asm.tree.MethodNode;
import org.objectweb.asm.tree.TypeInsnNode;
import org.objectweb.asm.tree.VarInsnNode;
import org.objectweb.asm.tree.analysis.AnalyzerException;
import org.serialthreads.context.Continuation;
import org.serialthreads.transformer.classcache.IClassInfoCache;
import org.serialthreads.transformer.code.MethodNodeCopier;
import org.serialthreads.transformer.strategies.MetaInfo;

import java.util.ArrayList;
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
import static org.objectweb.asm.Opcodes.GOTO;
import static org.serialthreads.transformer.code.MethodCode.methodName;

/**
 * Method transformer for copied methods.
 * <p>
 * Copied methods continue the execution of a captured frame, they are called only by their {@link Continuation}.
 * To be callable this way, all copied methods are static and get just their frame.
 * The owner of the original method is restored from the frame.
 * <p>
 * Each restore point of a method has a copy of its own, which continues the method at this restore point.
 * So the continuation of a frame tells where to continue, and the copies need no restore code dispatcher.
 * The code which cannot be reached from the restore point of a copy is removed as dead code.
 */
class CopyMethodTransformer extends MethodTransformer {
    /**
     * Parameter holding the frame in copied methods.
     */
    private static final int PARAM_FRAME = 0;

    /**
     * Position of the restore point, at which this copy continues the method.
     */
    private final int restorePoint;

    /**
     * Constructor.
     *
     * @param clazz
     *         Class to transform.
     * @param method
     *         Method to transform.
     * @param classInfoCache
     *         Class cache to use.
     * @param restorePoint
     *         Position of the restore point, at which the copy continues the method.
     */
    protected CopyMethodTransformer(ClassNode clazz, MethodNode method, IClassInfoCache classInfoCache, int restorePoint) {
        super(clazz, MethodNodeCopier.copy(method), classInfoCache);

        this.restorePoint = restorePoint;
    }

    /**
     * Create the copies of a method, one per restore point.
     *
     * @param clazz
     *         Class to transform.
     * @param method
     *         Method to copy. It is not changed.
     * @param classInfoCache
     *         Class cache to use.
     * @return Copies of the method. Empty, if the method needs no copies, because it has no restore points.
     * @throws AnalyzerException
     *         In case of incorrect byte code of the original method.
     */
    static List<MethodNode> copies(ClassNode clazz, MethodNode method, IClassInfoCache classInfoCache) throws AnalyzerException {
        var result = new ArrayList<MethodNode>();
        var restorePoints = 1;
        for (var restorePoint = 0; restorePoint < restorePoints; restorePoint++) {
            var transformer = new CopyMethodTransformer(clazz, method, classInfoCache, restorePoint);
            var copy = transformer.transform();
            if (copy == null) {
                break;
            }
            result.add(copy);
            restorePoints = transformer.restorePoints();
        }

        return result;
    }

    /**
     * Transform method.
     *
     * @return Transformed method, or null, if the method needs no copies, because it has no restore points.
     * @throws AnalyzerException
     *         In case of incorrect byte code of the original method.
     */
    private @Nullable MethodNode transform() throws AnalyzerException {
        shiftLocals();
        analyze();

        if (!needsFrame()) {
            // Copied method not needed, because the method never captures a frame.
            return null;
        }

        replaceReturns();
        var restores = insertRestorePoints();
        createRestoreHandler(restores.get(restorePoint));
        addFrame();
        fixMaxs();
        nameLocals();

        // Up to here the method has been handled like the original method to get the same layout of the frame.
        // Now make it static with the frame as its only parameter.
        method.access &= ~(ACC_PUBLIC | ACC_PROTECTED | ACC_FINAL | ACC_BRIDGE | ACC_VARARGS);
        method.access |= ACC_PRIVATE | ACC_STATIC | ACC_SYNTHETIC;
        method.name = copyName(restorePoint);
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
    protected boolean isRestored(int position) {
        return position == restorePoint;
    }

    @Override
    protected InsnList captureContinuation(MetaInfo metaInfo, int position) {
        // The frame still contains the owner from the capture by the original method.
        // It contains the continuation of this copy too, because this copy has been called by it,
        // and all methods called by this copy use other frames.
        var instructions = new InsnList();
        if (position != restorePoint) {
            // So the continuation is known to change.
            // frame.continuation = Owner::copy;
            instructions.add(threadCode.setChangedContinuation(localFrame, continuation(position)));
        }
        return instructions;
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
     * @param restore
     *         Label pointing to the generated restore code for the restore point of this copy.
     */
    private void createRestoreHandler(LabelNode restore) {
        logger.debug("    Creating restore handler for copied method");

        var instructions = new InsnList();

        // Move the frame out of the way of the locals of the original method.
        // frame = param;
        instructions.add(new VarInsnNode(ALOAD, PARAM_FRAME));
        instructions.add(new VarInsnNode(ASTORE, localFrame));

        // The owner is restored at the restore points, if needed.

        // No restore code dispatcher: Continue at the restore point of this copy.
        instructions.add(new JumpInsnNode(GOTO, restore));

        method.instructions.insertBefore(method.instructions.getFirst(), instructions);
    }
}
