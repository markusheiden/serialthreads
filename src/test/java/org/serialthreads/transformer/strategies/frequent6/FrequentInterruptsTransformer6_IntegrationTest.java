package org.serialthreads.transformer.strategies.frequent6;

import org.serialthreads.agent.Transform;
import org.serialthreads.transformer.strategies.TransformerIntegration_AbstractTest;
import org.serialthreads.transformer.strategies.frequent6.FrequentInterruptsTransformer6;

/**
 * Integration test for {@link FrequentInterruptsTransformer6}.
 */
@Transform(strategy = FrequentInterruptsTransformer6.STRATEGY)
class FrequentInterruptsTransformer6_IntegrationTest extends TransformerIntegration_AbstractTest {}
