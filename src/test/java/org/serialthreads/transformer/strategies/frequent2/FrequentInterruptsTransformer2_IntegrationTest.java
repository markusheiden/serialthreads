package org.serialthreads.transformer.strategies.frequent2;

import org.serialthreads.agent.Transform;
import org.serialthreads.transformer.strategies.TransformerIntegration_AbstractTest;

/**
 * Integration test for {@link FrequentInterruptsTransformer2}.
 */
@Transform(strategy = FrequentInterruptsTransformer2.STRATEGY)
class FrequentInterruptsTransformer2_IntegrationTest extends TransformerIntegration_AbstractTest {
    @Override
    protected boolean supportsDefaultMethods() {
        // The thread is held in a field, which is not possible for interfaces.
        return false;
    }
}
