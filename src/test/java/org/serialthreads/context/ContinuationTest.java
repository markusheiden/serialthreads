package org.serialthreads.context;

import org.junit.jupiter.api.Test;

import java.lang.invoke.MethodHandles;

import static java.lang.invoke.MethodType.methodType;
import static org.assertj.core.api.Assertions.assertThat;

/**
 * Test for {@link Continuation}.
 */
class ContinuationTest {
    /**
     * A continuation calls the private static method of a class and returns its result.
     */
    @Test
    void testBootstrap_class() throws Throwable {
        var continuation = bootstrap(MethodHandles.lookup(), ContinuationTest.class);

        var frame = new StackFrame(new Stack("", 8), null, 8);
        frame.method = 0;
        assertThat(continuation.resume(frame)).isTrue();
        assertThat(frame.method).isEqualTo(1);
        assertThat(continuation.resume(frame)).isFalse();
        assertThat(frame.method).isEqualTo(2);
    }

    /**
     * A continuation calls the private static method of an interface.
     * Transformers copy interruptible default methods to such methods.
     */
    @Test
    void testBootstrap_interface() throws Throwable {
        var lookup = MethodHandles.privateLookupIn(Defaults.class, MethodHandles.lookup());
        var continuation = bootstrap(lookup, Defaults.class);

        var frame = new StackFrame(new Stack("", 8), null, 8);
        assertThat(continuation.resume(frame)).isTrue();
        assertThat(frame.method).isEqualTo(10);
    }

    /**
     * Each method has a continuation class of its own, so that the JIT compilers can tell them apart by their type.
     */
    @Test
    void testBootstrap_classPerMethod() throws Throwable {
        var continuation = bootstrap(MethodHandles.lookup(), ContinuationTest.class);
        var other = bootstrap(MethodHandles.privateLookupIn(Defaults.class, MethodHandles.lookup()), Defaults.class);

        assertThat(continuation.getClass()).isNotEqualTo(other.getClass());
        assertThat(continuation.getClass().isHidden()).isTrue();
        assertThat(continuation.getClass().getSuperclass()).isEqualTo(Continuation.class);
    }

    //
    // Helper.
    //

    /**
     * Create the continuation for the method "copy" of the class, as the JVM does for the dynamic constant.
     */
    private Continuation bootstrap(MethodHandles.Lookup lookup, Class<?> clazz) throws Throwable {
        var method = lookup.findStatic(clazz, "copy", methodType(boolean.class, StackFrame.class));
        return Continuation.bootstrap(lookup, "continuation", Continuation.class, method);
    }

    private static boolean copy(StackFrame frame) {
        frame.method++;
        return frame.method == 1;
    }

    interface Defaults {
        void method();

        private static boolean copy(StackFrame frame) {
            frame.method = 10;
            return true;
        }
    }
}
