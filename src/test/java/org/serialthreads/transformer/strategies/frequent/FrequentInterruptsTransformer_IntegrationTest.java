package org.serialthreads.transformer.strategies.frequent;

import org.serialthreads.agent.Transform;
import org.serialthreads.transformer.strategies.TransformerIntegration_AbstractTest;

/**
 * Integration test for {@link FrequentInterruptsTransformer}.
 */
@Transform(strategy = FrequentInterruptsTransformer.STRATEGY)
class FrequentInterruptsTransformer_IntegrationTest extends TransformerIntegration_AbstractTest {
    @Override
    protected boolean supportsDefaultMethods() {
        // The thread is held in a field, which is not possible for interfaces.
        return false;
    }
}
