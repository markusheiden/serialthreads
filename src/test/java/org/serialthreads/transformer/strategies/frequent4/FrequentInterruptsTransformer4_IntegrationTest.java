package org.serialthreads.transformer.strategies.frequent4;

import org.serialthreads.agent.Transform;
import org.serialthreads.transformer.strategies.TransformerIntegration_AbstractTest;

/**
 * Integration test for {@link FrequentInterruptsTransformer4}.
 */
@Transform(strategy = FrequentInterruptsTransformer4.STRATEGY)
class FrequentInterruptsTransformer4_IntegrationTest extends TransformerIntegration_AbstractTest {}
