package org.serialthreads.transformer.strategies;

import org.jspecify.annotations.Nullable;
import org.junit.jupiter.api.AfterEach;
import org.junit.jupiter.api.Disabled;
import org.junit.jupiter.api.Test;
import org.serialthreads.context.IRunnable;
import org.serialthreads.context.SerialThreadManager;
import org.serialthreads.context.SimpleSerialThreadManager;

import java.util.function.Function;

import static org.assertj.core.api.Assertions.assertThat;
import static org.assertj.core.api.Assumptions.assumeThat;

/**
 * Integration test for transformer.
 */
public abstract class TransformerIntegration_AbstractTest {
    private @Nullable SerialThreadManager manager;

    @AfterEach
    void tearDown() {
        if (manager != null) {
            manager.close();
        }
    }

    /**
     * Check that transformation does not alter behaviour.
     */
    @Test
    void testTransform() {
        TestInterruptible.setCheckTransformation(true);
        var test = new TestInterruptible();

        manager = new SimpleSerialThreadManager(test);
        manager.execute();

        test.assertExpectedResult();
    }

    /**
     * Check that transformation does not alter behaviour.
     * Tests, that {@link IRunnable#run()} is transformed correctly,
     * if not containing any interruptible method call.
     */
    @Test
    void testRunNo() {
        var test = new TestRunNoInterruptible();

        manager = new SimpleSerialThreadManager(test);
        manager.execute();

        test.assertExpectedResult();
    }

    /**
     * Check that transformation does not alter behaviour.
     * Tests, that {@link IRunnable#run()} is transformed correctly,
     * if just containing one interruptible method call.
     */
    @Test
    void testRunSingle() {
        var test = new TestRunSingleInterruptible();

        manager = new SimpleSerialThreadManager(test);
        manager.execute();

        test.assertExpectedResult();
    }

    /**
     * Check that transformation does not alter behaviour.
     * Tests, that {@link IRunnable#run()} is transformed correctly,
     * if just containing multiple interruptible method calls.
     */
    @Test
    void testRunMulti() {
        var test = new TestRunMultiInterruptible();

        manager = new SimpleSerialThreadManager(test);
        manager.execute();

        test.assertExpectedResult();
    }

    /**
     * Test capture and restore of locals of type {@code int}.
     */
    @Test
    void testLocalStorage_int() throws Exception {
        testLocalStorage(new TestInt(0), Integer::parseInt);
    }

    /**
     * Test capture and restore of locals of type {@code long}.
     */
    @Test
    void testLocalStorage_long() throws Exception {
        testLocalStorage(new TestLong(0), Long::parseLong);
    }

    /**
     * Test capture and restore of locals of type {@code float}.
     */
    @Test
    void testLocalStorage_float() throws Exception {
        testLocalStorage(new TestFloat(0), Float::parseFloat);
    }

    /**
     * Test capture and restore of locals of type {@code double}.
     */
    @Test
    void testLocalStorage_double() throws Exception {
        testLocalStorage(new TestDouble(0), Double::parseDouble);
    }

    /**
     * Test that locals are stored and restored correctly.
     *
     * @param test
     *         Test object.
     * @param parser
     *         Parser for the primitive type which is tested.
     */
    private void testLocalStorage(IRunnable test, Function<String, Number> parser) throws Exception {
        manager = new SimpleSerialThreadManager(test);
        manager.execute(1);
        for (var i = 0; i < 9; i++) {
            assertThat(field(test, "value" + i)).isEqualTo(parser.apply("-1"));
        }
        manager.execute(1);
        for (var i = 0; i < 9; i++) {
            assertThat(field(test, "value" + i)).isEqualTo(parser.apply("" + i));
        }
    }

    /**
     * Test that a finished serial thread is reset, so that it can be restarted.
     */
    @Test
    void testRestart() {
        var test = new TestRestart();

        manager = new SimpleSerialThreadManager(test);
        // Run until the interrupt.
        manager.execute(1);
        assertThat(test.runs).isEqualTo(1);
        assertThat(test.value).isEqualTo(1);
        // Finish the thread: it gets reset to be able to run again.
        manager.execute(1);
        assertThat(test.runs).isEqualTo(1);
        assertThat(test.value).isEqualTo(2);
        // Restart the thread: it runs from the beginning until the interrupt again.
        manager.execute(1);
        assertThat(test.runs).isEqualTo(2);
        assertThat(test.value).isEqualTo(1);
    }

    /**
     * Test that classes whose frames need the computation of a common super class transform correctly.
     */
    @Test
    void testTypeMerge() {
        var test = new TestTypeMerge();

        manager = new SimpleSerialThreadManager(test);
        manager.execute(1);
        assertThat(test.value).isEmpty();
        manager.execute(1);
        assertThat(test.value).isEqualTo("a");
    }

    /**
     * Test capture and restore of operand stack values of type {@code long}.
     */
    @Test
    void testStackStorage_long() {
        var test = new TestStackLong();

        manager = new SimpleSerialThreadManager(test);
        manager.execute(1);
        assertThat(test.value).isEqualTo(-1);
        assertThat(test.valueDeep).isEqualTo(-1);
        manager.execute(1);
        assertThat(test.value).isEqualTo(42);
        assertThat(test.valueDeep).isEqualTo(-1);
        manager.execute(1);
        assertThat(test.valueDeep).isEqualTo(122);
    }

    /**
     * Test capture and restore of operand stack values of type {@code double}.
     */
    @Test
    void testStackStorage_double() {
        var test = new TestStackDouble();

        manager = new SimpleSerialThreadManager(test);
        manager.execute(1);
        assertThat(test.value).isEqualTo(-1);
        assertThat(test.valueDeep).isEqualTo(-1);
        manager.execute(1);
        assertThat(test.value).isEqualTo(42.25);
        assertThat(test.valueDeep).isEqualTo(-1);
        manager.execute(1);
        assertThat(test.valueDeep).isEqualTo(126.25);
    }

    /**
     * Test that tail calls return the correct value.
     */
    @Test
    void testTailCall() {
        var test = new TestTailCall();
        manager = new SimpleSerialThreadManager(test);
        manager.execute(1);
        assertThat(test.value).isEqualTo(-1);
        manager.execute(1);
        assertThat(test.value).isEqualTo(1);

        // Tail calls of different instances: The frames have to be restored for the correct instance.
        manager.execute(2);
        assertThat(test.valueOwner).isEqualTo(-1);
        manager.execute(1);
        assertThat(test.valueOwner).isEqualTo(213);
    }

    /**
     * Test that a return shared by a tail call and another interruptible method call returns the correct value.
     */
    @Test
    void testMergedReturn() {
        var test = new TestMergedReturn();
        manager = new SimpleSerialThreadManager(test);
        manager.execute(1);
        assertThat(test.valueFirst).isEmpty();
        assertThat(test.valueSecond).isEmpty();
        manager.execute(1);
        assertThat(test.valueFirst).isEqualTo("first");
        assertThat(test.valueSecond).isEmpty();
        manager.execute(1);
        assertThat(test.valueSecond).isEqualTo("second");
    }

    /**
     * Test that the operand stack below the owner of a non-static interrupt method is captured and restored correctly.
     */
    @Test
    void testInterruptStack() {
        var test = new TestInterruptStack();
        manager = new SimpleSerialThreadManager(test);
        manager.execute(1);
        assertThat(test.value).isEqualTo(-1);
        manager.execute(1);
        assertThat(test.value).isEqualTo(42);
    }

    /**
     * Test that static interruptible methods calling interruptible instance methods keep their local 0.
     */
    @Test
    void testStaticCaller() {
        var test = new TestStaticCaller();
        manager = new SimpleSerialThreadManager(test);
        manager.execute(1);
        assertThat(test.valueLocal).isEqualTo(-1);
        assertThat(test.valueOwner).isEqualTo(-1);
        manager.execute(1);
        assertThat(test.valueLocal).isEqualTo(44);
        assertThat(test.valueOwner).isEqualTo(-1);
        manager.execute(1);
        assertThat(test.valueOwner).isEqualTo(15);
    }

    /**
     * Test interrupts at different levels of the call stack, in overridden and static methods.
     */
    @Test
    void testDeepStack() {
        var test = new TestDeepStack();
        manager = new SimpleSerialThreadManager(test);
        for (var i = 0; i < TestDeepStack.INTERRUPTS; i++) {
            manager.execute(1);
            assertThat(test.finished).as("finished after %d interrupts", i + 1).isFalse();
        }
        assertThat(test.valuePassedOnLong).isEqualTo(12);
        assertThat(test.valuePassedOnObject).isEqualTo("a!!");
        assertThat(test.valueLevels).isEqualTo(281);
        assertThat(test.valueSuper).isEqualTo(1101);
        assertThat(test.valueStoredTail).isEqualTo(27);
        assertThat(test.valueTail).isEqualTo(-1);

        manager.execute(1);
        assertThat(test.finished).isTrue();
        assertThat(test.valueTail).isEqualTo(9);
    }

    /**
     * Test trailing interrupts: Interrupts directly followed by a return.
     */
    @Test
    void testTrailingInterrupt() {
        var test = new TestTrailingInterrupt();
        manager = new SimpleSerialThreadManager(test);
        for (var i = 0; i < TestTrailingInterrupt.INTERRUPTS; i++) {
            manager.execute(1);
            assertThat(test.finished).as("finished after %d interrupts", i + 1).isFalse();
        }
        assertThat(test.valueLocal).isEqualTo(2);
        assertThat(test.valueVoid).isEqualTo(1);
        assertThat(test.valueNested).isEqualTo(18);
        assertThat(test.valueTail).isEqualTo(4);
        assertThat(test.valueLong).isEqualTo(15);
        assertThat(test.valueObject).isEqualTo("a!");
        assertThat(test.valueResumed).isEqualTo(4);
        assertThat(test.valueStatic).isEqualTo(11);
        assertThat(test.valueBoolean).isFalse();

        manager.execute(1);
        assertThat(test.finished).isTrue();
        assertThat(test.valueBoolean).isTrue();
    }

    /**
     * Test values on the stack which stem from "this": They are loaded again instead of being saved.
     */
    @Test
    void testThisOnStack() {
        var test = new TestThisOnStack();
        manager = new SimpleSerialThreadManager(test);
        for (var i = 0; i < TestThisOnStack.INTERRUPTS; i++) {
            manager.execute(1);
            assertThat(test.finished).as("finished after %d interrupts", i + 1).isFalse();
        }

        manager.execute(1);
        assertThat(test.finished).isTrue();
        assertThat(test.valueThis).isEqualTo(8);
        assertThat(test.valueField).isEqualTo(231);
        assertThat(test.valueAlias).isEqualTo(16);
        assertThat(test.valueInner).isEqualTo(1020);
        assertThat(test.valueChain).isEqualTo(20);
    }

    /**
     * Test interrupts in default methods of interfaces.
     */
    @Test
    void testDefaultMethod() {
        assumeThat(supportsDefaultMethods()).as("strategy supports default methods").isTrue();

        var test = new TestDefaultMethod();
        manager = new SimpleSerialThreadManager(test);
        manager.execute(2);
        assertThat(test.value).isEqualTo(-1);
        manager.execute(1);
        assertThat(test.value).isEqualTo(12);
    }

    /**
     * Does the strategy support interruptible default methods of interfaces?
     */
    protected boolean supportsDefaultMethods() {
        return true;
    }

    /**
     * Test exception handling.
     */
    @Disabled // TODO markus 2018-01-04: Implement exception handling.
    @Test
    void testException() {
        var test = new TestException();
        manager = new SimpleSerialThreadManager(test);
        manager.execute(1);
        assertThat(test.value).isEqualTo(-1);
        manager.execute(1);
        assertThat(test.value).isEqualTo(1);
    }

    //
    // Reflection test support.
    //

    /**
     * Get value of a field of the test object.
     *
     * @param test
     *         Test object.
     * @param name
     *         Name of the field.
     * @return Value of the field.
     */
    private Object field(IRunnable test, String name) throws Exception {
        return test.getClass().getField(name).get(test);
    }
}
