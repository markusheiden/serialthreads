package org.serialthreads.transformer.code;

import org.jspecify.annotations.Nullable;
import org.objectweb.asm.Type;
import org.objectweb.asm.tree.AbstractInsnNode;
import org.objectweb.asm.tree.InsnNode;
import org.objectweb.asm.tree.IntInsnNode;
import org.objectweb.asm.tree.LdcInsnNode;

import static java.util.Objects.requireNonNull;
import static org.objectweb.asm.Opcodes.BIPUSH;
import static org.objectweb.asm.Opcodes.IALOAD;
import static org.objectweb.asm.Opcodes.IASTORE;
import static org.objectweb.asm.Opcodes.ICONST_0;
import static org.objectweb.asm.Opcodes.ICONST_1;
import static org.objectweb.asm.Opcodes.ICONST_2;
import static org.objectweb.asm.Opcodes.ICONST_3;
import static org.objectweb.asm.Opcodes.ICONST_4;
import static org.objectweb.asm.Opcodes.ICONST_5;
import static org.objectweb.asm.Opcodes.ICONST_M1;
import static org.objectweb.asm.Opcodes.ILOAD;
import static org.objectweb.asm.Opcodes.IRETURN;
import static org.objectweb.asm.Opcodes.ISTORE;
import static org.objectweb.asm.Opcodes.SIPUSH;
import static org.objectweb.asm.Type.BOOLEAN;
import static org.objectweb.asm.Type.BYTE;
import static org.objectweb.asm.Type.CHAR;
import static org.objectweb.asm.Type.INT;
import static org.objectweb.asm.Type.INT_TYPE;
import static org.objectweb.asm.Type.SHORT;

/**
 * Code for int values (and boolean, byte, char and short).
 */
public class IntValueCode extends AbstractValueCode {
    public IntValueCode() {
        super(INT_TYPE, "Int", ILOAD, ISTORE, IALOAD, IASTORE, ICONST_0, IRETURN);
    }

    @Override
    public boolean isResponsibleFor(@Nullable Type type) {
        if (type == null) {
            return false;
        }
        return switch (type.getSort()) {
            case BOOLEAN, CHAR, BYTE, SHORT, INT -> true;
            default -> false;
        };
    }

    @Override
    public AbstractInsnNode push(@Nullable Object value) {
        int i = (Integer) requireNonNull(value);

        return push(i);
    }

    public static AbstractInsnNode push(int i) {
        return switch (i) {
            case -1 -> new InsnNode(ICONST_M1);
            case 0 -> new InsnNode(ICONST_0);
            case 1 -> new InsnNode(ICONST_1);
            case 2 -> new InsnNode(ICONST_2);
            case 3 -> new InsnNode(ICONST_3);
            case 4 -> new InsnNode(ICONST_4);
            case 5 -> new InsnNode(ICONST_5);
            default -> {
                if (i >= Byte.MIN_VALUE && i <= Byte.MAX_VALUE) {
                    yield new IntInsnNode(BIPUSH, i);
                } else if (i >= Short.MIN_VALUE && i <= Short.MAX_VALUE) {
                    yield new IntInsnNode(SIPUSH, i);
                } else {
                    yield new LdcInsnNode(i);
                }
            }
        };
    }
}
