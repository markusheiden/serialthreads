package org.serialthreads.transformer.classcache;

import org.junit.jupiter.api.BeforeEach;
import org.junit.jupiter.api.Test;
import org.objectweb.asm.Type;
import org.objectweb.asm.tree.FieldInsnNode;
import org.serialthreads.Interruptible;
import org.serialthreads.transformer.NotTransformableException;

import java.util.Map;
import java.util.SortedMap;

import static org.assertj.core.api.Assertions.assertThat;
import static org.assertj.core.api.Assertions.assertThatThrownBy;
import static org.objectweb.asm.Opcodes.GETFIELD;

/**
 * Test for ClassInfoCache.
 */
abstract class ClassInfoCacheAbstractTest {
    protected IClassInfoCache cache;

    @BeforeEach
    void setUp() {
        cache = createCache(getClass().getClassLoader());
    }

    /**
     * Create the cache to test.
     *
     * @param classLoader
     *         Class loader to load class files with.
     */
    protected abstract IClassInfoCache createCache(ClassLoader classLoader);

    @Test
    void testIsInterruptible() {
        var mapName = Type.getType(Map.class).getInternalName();
        var sortedMapName = Type.getType(SortedMap.class).getInternalName();
        var objectDesc = Type.getType(Object.class).getDescriptor();
        assertThat(cache.isInterruptible(sortedMapName, "put", "(" + objectDesc + objectDesc + ")" + objectDesc)).isFalse();
        assertThat(cache.isInterruptible(mapName, "put", "(" + objectDesc + objectDesc + ")" + objectDesc)).isFalse();
        assertThat(cache.isInterruptible(sortedMapName, "put", "(" + objectDesc + objectDesc + ")" + objectDesc)).isFalse();
    }

    /**
     * Private methods are not inherited, so a method with the same signature in a subclass is unrelated.
     */
    @Test
    void testIsInterruptible_private() {
        assertThat(cache.isInterruptible(name(Base.class), "privateMethod", "()V")).isTrue();
        assertThat(cache.isInterruptible(name(Sub.class), "privateMethod", "()V")).isFalse();
    }

    /**
     * Static methods are inherited, but a static method with the same signature in a subclass just hides them.
     */
    @Test
    void testIsInterruptible_static() {
        assertThat(cache.isInterruptible(name(Base.class), "staticMethod", "()V")).isTrue();
        assertThat(cache.isInterruptible(name(Sub.class), "staticMethod", "()V")).isFalse();
        assertThat(cache.isInterruptible(name(SubInheriting.class), "staticMethod", "()V")).isTrue();
    }

    /**
     * Overriding methods have to be interruptible, if the overridden method is interruptible.
     */
    @Test
    void testIsInterruptible_override() {
        assertThat(cache.isInterruptible(name(Base.class), "method", "()V")).isTrue();
        assertThat(cache.isInterruptible(name(SubInheriting.class), "method", "()V")).isTrue();
        assertThatThrownBy(() -> cache.isInterruptible(name(SubMismatching.class), "method", "()V"))
                .isInstanceOf(NotTransformableException.class);
    }

    /**
     * Just final instance fields are final fields. They are inherited, if they are not private or hidden.
     */
    @Test
    void testIsFinalField() {
        assertThat(cache.isFinalField(field(Base.class, "finalField"))).isTrue();
        assertThat(cache.isFinalField(field(Base.class, "privateFinalField"))).isTrue();
        assertThat(cache.isFinalField(field(Base.class, "hiddenFinalField"))).isTrue();
        assertThat(cache.isFinalField(field(Base.class, "field"))).isFalse();
        assertThat(cache.isFinalField(field(Base.class, "STATIC_FINAL_FIELD"))).isFalse();
        assertThat(cache.isFinalField(field(Base.class, "unknownField"))).isFalse();

        assertThat(cache.isFinalField(field(Sub.class, "finalField"))).isTrue();
        assertThat(cache.isFinalField(field(Sub.class, "privateFinalField"))).isFalse();
        assertThat(cache.isFinalField(field(Sub.class, "hiddenFinalField"))).isFalse();
        assertThat(cache.isFinalField(field(Sub.class, "field"))).isFalse();
    }

    /**
     * Access to an int field.
     */
    private static FieldInsnNode field(Class<?> owner, String name) {
        return new FieldInsnNode(GETFIELD, name(owner), name, "I");
    }

    private static String name(Class<?> clazz) {
        return Type.getType(clazz).getInternalName();
    }

    @SuppressWarnings("unused")
    static class Base {
        static final int STATIC_FINAL_FIELD = 1;
        final int finalField = 2;
        private final int privateFinalField;
        final int hiddenFinalField = 4;
        int field = 5;

        Base() {
            // Not initialized at its declaration, because otherwise the field could be static.
            privateFinalField = 3;
        }

        @Interruptible
        private void privateMethod() {
        }

        @Interruptible
        static void staticMethod() {
        }

        @Interruptible
        void method() {
        }
    }

    @SuppressWarnings({"unused", "HidingField"})
    static class Sub extends Base {
        int hiddenFinalField = 6;

        private void privateMethod() {
        }

        static void staticMethod() {
        }
    }

    static class SubInheriting extends Base {
    }

    static class SubMismatching extends Base {
        @Override
        void method() {
        }
    }
}
