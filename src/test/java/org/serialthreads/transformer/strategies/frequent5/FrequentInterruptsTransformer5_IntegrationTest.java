package org.serialthreads.transformer.strategies.frequent5;

import org.serialthreads.agent.Transform;
import org.serialthreads.transformer.strategies.TransformerIntegration_AbstractTest;

/**
 * Integration test for {@link FrequentInterruptsTransformer5}.
 */
@Transform(strategy = FrequentInterruptsTransformer5.STRATEGY)
class FrequentInterruptsTransformer5_IntegrationTest extends TransformerIntegration_AbstractTest {}
