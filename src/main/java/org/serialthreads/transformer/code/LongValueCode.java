package org.serialthreads.transformer.code;

import org.jspecify.annotations.Nullable;
import org.objectweb.asm.Type;
import org.objectweb.asm.tree.AbstractInsnNode;
import org.objectweb.asm.tree.InsnNode;
import org.objectweb.asm.tree.LdcInsnNode;

import static java.util.Objects.requireNonNull;
import static org.objectweb.asm.Opcodes.LALOAD;
import static org.objectweb.asm.Opcodes.LASTORE;
import static org.objectweb.asm.Opcodes.LCONST_0;
import static org.objectweb.asm.Opcodes.LCONST_1;
import static org.objectweb.asm.Opcodes.LLOAD;
import static org.objectweb.asm.Opcodes.LRETURN;
import static org.objectweb.asm.Opcodes.LSTORE;
import static org.objectweb.asm.Type.LONG;
import static org.objectweb.asm.Type.LONG_TYPE;

/**
 * Code for long values.
 */
public class LongValueCode extends AbstractValueCode {
    public LongValueCode() {
        super(LONG_TYPE, "Long", LLOAD, LSTORE, LALOAD, LASTORE, LCONST_0, LRETURN);
    }

    @Override
    public boolean isResponsibleFor(@Nullable Type type) {
        return type != null && type.getSort() == LONG;
    }

    @Override
    public AbstractInsnNode push(@Nullable Object value) {
        long l = (Long) requireNonNull(value);

        if (l == 0L) {
            return new InsnNode(LCONST_0);
        } else if (l == 1L) {
            return new InsnNode(LCONST_1);
        }

        return new LdcInsnNode(l);
    }
}
