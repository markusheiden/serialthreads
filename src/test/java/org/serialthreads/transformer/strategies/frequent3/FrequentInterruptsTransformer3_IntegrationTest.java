package org.serialthreads.transformer.strategies.frequent3;

import org.serialthreads.agent.Transform;
import org.serialthreads.transformer.strategies.TransformerIntegration_AbstractTest;

/**
 * Integration test for {@link FrequentInterruptsTransformer3}.
 */
@Transform(strategy = FrequentInterruptsTransformer3.STRATEGY)
class FrequentInterruptsTransformer3_IntegrationTest extends TransformerIntegration_AbstractTest {}
