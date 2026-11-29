package org.serialthreads.transformer.classcache;

import org.junit.jupiter.api.Test;
import org.objectweb.asm.Type;

import java.util.HashSet;
import java.util.Set;

import static org.assertj.core.api.Assertions.assertThat;
import static org.assertj.core.api.Assertions.assertThatExceptionOfType;
import static org.objectweb.asm.Opcodes.ACC_PRIVATE;
import static org.objectweb.asm.Type.INT_TYPE;

/**
 * Test for {@link MethodInfo}.
 */
class MethodInfoTest {
    @Test
    void testDefault() {
        var info = new MethodInfo(ACC_PRIVATE, "name", "desc", Set.of(INT_TYPE));

        assertThat(info.id()).isEqualTo("namedesc");
        assertThat(info.name()).isEqualTo("name");
        assertThat(info.desc()).isEqualTo("desc");
        assertThat(info.annotations()).containsOnly(INT_TYPE);
        assertThat(info.isPrivate()).isTrue();
        assertThat(info.isStatic()).isFalse();
        assertThat(info.isInitializer()).isFalse();
    }

    @Test
    void testToString() {
        var info = new MethodInfo(ACC_PRIVATE, "name", "desc", Set.of(INT_TYPE));

        assertThat(info).hasToString("Method info namedesc");
    }

    @Test
    void testHasAnnotation() {
        var info = new MethodInfo(ACC_PRIVATE, "name", "desc", Set.of(INT_TYPE));

        assertThat(info.hasAnnotation(INT_TYPE)).isTrue();
    }

    @Test
    void testAnnotations_immutable() {
        var info = new MethodInfo(ACC_PRIVATE, "name", "desc", new HashSet<>(Set.of(INT_TYPE)));

        assertThatExceptionOfType(UnsupportedOperationException.class)
                .isThrownBy(() -> info.annotations().add(Type.getType(getClass())));
    }
}
