package org.serialthreads.transformer.analyzer;

import org.junit.jupiter.api.Test;
import org.objectweb.asm.Type;
import org.objectweb.asm.tree.FieldInsnNode;
import org.objectweb.asm.tree.analysis.BasicValue;
import org.serialthreads.transformer.classcache.ClassInfoCacheASM;

import java.util.List;

import static org.assertj.core.api.Assertions.assertThat;
import static org.objectweb.asm.Opcodes.GETFIELD;
import static org.objectweb.asm.Type.INT_TYPE;
import static org.objectweb.asm.tree.analysis.BasicValue.UNINITIALIZED_VALUE;
import static org.serialthreads.transformer.analyzer.ExtendedValue.constantValue;
import static org.serialthreads.transformer.analyzer.ExtendedValue.thisValue;
import static org.serialthreads.transformer.analyzer.ExtendedValue.value;
import static org.serialthreads.transformer.analyzer.ExtendedValue.valueInLocal;
import static org.serialthreads.transformer.analyzer.ExtendedValueTest.assertEqualsValue;

/**
 * Test for ExtendedVerifier.
 */
class ExtendedVerifierTest {
    /**
     * Verifier for the class "Test" without any super class or interface.
     */
    static ExtendedVerifier verifier() {
        return new ExtendedVerifier(
                new ClassInfoCacheASM(ExtendedVerifierTest.class.getClassLoader()),
                Type.getObjectType("Test"), Type.getType(Object.class), List.of(), false);
    }

    @Test
    void testMerge() {
        var verifier = verifier();

        var local1Int = valueInLocal(INT_TYPE, 1);
        var local12Int = valueInLocal(INT_TYPE, 1).addLocal(2);
        var const1Int = constantValue(INT_TYPE, 1);

        // Test handling of uninitialized value.
        assertThat(verifier.merge(UNINITIALIZED_VALUE, UNINITIALIZED_VALUE)).isEqualTo(UNINITIALIZED_VALUE);
        assertThat(verifier.merge(UNINITIALIZED_VALUE, valueInLocal(INT_TYPE, 1))).isEqualTo(UNINITIALIZED_VALUE);
        assertThat(verifier.merge(local1Int, UNINITIALIZED_VALUE)).isEqualTo(UNINITIALIZED_VALUE);

        // Test same values.
        assertThat(verifier.merge(local1Int, valueInLocal(INT_TYPE, 1))).isSameAs(local1Int);
        assertThat(verifier.merge(const1Int, constantValue(INT_TYPE, 1))).isSameAs(const1Int);

        // Test compatible merge locals only.
        assertEqualsValue(local1Int, verifier.merge(local1Int, local12Int));
        assertEqualsValue(local1Int, verifier.merge(local12Int, local1Int));

        // Test compatible merge with constant.
        var const1local1Int = constantValue(INT_TYPE, 1).addLocal(1);
        var const1local12Int = constantValue(INT_TYPE, 1).addLocal(1).addLocal(2);
        assertEqualsValue(const1local1Int, verifier.merge(const1local1Int, const1local12Int));
        assertEqualsValue(const1local1Int, verifier.merge(const1local12Int, const1local1Int));

        // Test nothing in common.
        assertEqualsValue(value(INT_TYPE), verifier.merge(local1Int, const1Int));

        // Only simple test for merging of types, because SimpleVerifier should have been tested too.
        var numberClass = value(Type.getType(Number.class));
        var integerClass = value(Type.getType(Integer.class)); // Integer extends Number.
        assertEqualsValue(numberClass, verifier.merge(numberClass, integerClass));
    }

    /**
     * Test that values of classes implementing the verified interface are assignable to it.
     */
    @Test
    void testIsAssignableFrom_currentInterface() {
        var objectType = Type.getType(Object.class);
        var interfaceType = Type.getType(TestInterface.class);
        var implType = Type.getType(TestImpl.class);
        var subImplType = Type.getType(TestSubImpl.class);
        var verifier = new ExtendedVerifier(
                new ClassInfoCacheASM(getClass().getClassLoader()), interfaceType, objectType, List.of(), true);

        assertThat(verifier.isAssignableFrom(interfaceType, implType)).isTrue();
        assertThat(verifier.isAssignableFrom(interfaceType, subImplType)).isTrue();
        assertThat(verifier.isAssignableFrom(interfaceType, Type.getType(String.class))).isFalse();
        assertThat(verifier.isAssignableFrom(implType, interfaceType)).isFalse();

        // The merge of the interface with an implementation is the interface.
        assertEqualsValue(value(interfaceType), verifier.merge(value(interfaceType), value(implType)));
        assertEqualsValue(value(interfaceType), verifier.merge(value(subImplType), value(interfaceType)));
    }

    /**
     * Test that the values loaded from final fields of "this" are marked and how marked values are merged.
     */
    @Test
    void testFromThis() throws Exception {
        var testType = Type.getType(TestSubFields.class);
        var testName = testType.getInternalName();
        var otherType = Type.getType(TestFields.class);
        var verifier = new ExtendedVerifier(
                new ClassInfoCacheASM(getClass().getClassLoader()),
                testType, Type.getType(TestFields.class), List.of(), false);

        var thisValue = thisValue(testType);

        // Just final fields of "this" are marked.
        var finalField = new FieldInsnNode(GETFIELD, testName, "finalField", "I");
        var fromFinalField = valueOf(verifier.unaryOperation(finalField, thisValue));
        assertThat(fromFinalField.isFromThis()).isTrue();
        assertThat(fromFinalField.getThisFields()).containsExactly(new FinalField(testName, "finalField", "I"));
        var inheritedFinalField = new FieldInsnNode(GETFIELD, testName, "inheritedFinalField", "I");
        assertThat(valueOf(verifier.unaryOperation(inheritedFinalField, thisValue)).getThisFields())
                .containsExactly(new FinalField(testName, "inheritedFinalField", "I"));
        var field = new FieldInsnNode(GETFIELD, testName, "field", "I");
        assertThat(valueOf(verifier.unaryOperation(field, thisValue)).isFromThis()).isFalse();
        assertThat(valueOf(verifier.unaryOperation(finalField, value(testType))).isFromThis()).isFalse();

        // Final fields of values from "this" are marked too, they form a chain.
        var finalOther = new FieldInsnNode(GETFIELD, testName, "finalOther", otherType.getDescriptor());
        var fromFinalOther = valueOf(verifier.unaryOperation(finalOther, thisValue));
        var otherFinalField = new FieldInsnNode(GETFIELD, otherType.getInternalName(), "inheritedFinalField", "I");
        assertThat(valueOf(verifier.unaryOperation(otherFinalField, fromFinalOther)).getThisFields()).containsExactly(
                new FinalField(testName, "finalOther", otherType.getDescriptor()),
                new FinalField(otherType.getInternalName(), "inheritedFinalField", "I"));
        var other = new FieldInsnNode(GETFIELD, testName, "other", otherType.getDescriptor());
        var fromOther = valueOf(verifier.unaryOperation(other, thisValue));
        assertThat(valueOf(verifier.unaryOperation(otherFinalField, fromOther)).isFromThis()).isFalse();

        // The mark survives a merge, if both values have the same origin.
        assertThat(valueOf(verifier.merge(thisValue, thisValue.addLocal(0))).isFromThis()).isTrue();
        assertThat(valueOf(verifier.merge(thisValue, value(testType))).isFromThis()).isFalse();
        assertThat(valueOf(verifier.merge(fromFinalField, fromFinalField.addLocal(1))).getThisFields())
                .containsExactly(new FinalField(testName, "finalField", "I"));
        assertThat(valueOf(verifier.merge(fromFinalOther, thisValue)).isFromThis()).isFalse();
        assertThat(valueOf(verifier.merge(fromFinalField, value(INT_TYPE))).isFromThis()).isFalse();
    }

    /**
     * Convert the value to an extended value like {@link ExtendedFrame} does.
     */
    private static ExtendedValue valueOf(BasicValue value) {
        return value instanceof ExtendedValue extendedValue ? extendedValue : value(value.getType());
    }

    interface TestInterface {
    }

    static class TestImpl implements TestInterface {
    }

    static class TestSubImpl extends TestImpl {
    }

    @SuppressWarnings("unused")
    static class TestFields {
        final int inheritedFinalField = 1;
    }

    @SuppressWarnings("unused")
    static class TestSubFields extends TestFields {
        final int finalField = 2;
        final TestFields finalOther = new TestFields();
        TestFields other = new TestFields();
        int field = 3;
    }
}
