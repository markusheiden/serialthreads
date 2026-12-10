package org.serialthreads.transformer;

import org.serialthreads.transformer.strategies.frequent.FrequentInterruptsTransformer;
import org.serialthreads.transformer.strategies.frequent2.FrequentInterruptsTransformer2;
import org.serialthreads.transformer.strategies.frequent3.FrequentInterruptsTransformer3;
import org.serialthreads.transformer.strategies.frequent4.FrequentInterruptsTransformer4;
import org.serialthreads.transformer.strategies.frequent5.FrequentInterruptsTransformer5;
import org.serialthreads.transformer.strategies.frequent6.FrequentInterruptsTransformer6;

/**
 * Available transformation strategies.
 */
public class Strategies {
    /**
     * Strategy of {@link FrequentInterruptsTransformer}.
     */
    public static final IStrategy FREQUENT = FrequentInterruptsTransformer::new;

    /**
     * Strategy of {@link FrequentInterruptsTransformer2}.
     */
    public static final IStrategy FREQUENT2 = FrequentInterruptsTransformer2::new;

    /**
     * Strategy of {@link FrequentInterruptsTransformer3}.
     */
    public static final IStrategy FREQUENT3 = FrequentInterruptsTransformer3::new;

    /**
     * Strategy of {@link FrequentInterruptsTransformer4}.
     */
    public static final IStrategy FREQUENT4 = FrequentInterruptsTransformer4::new;

    /**
     * Strategy of {@link FrequentInterruptsTransformer5}.
     */
    public static final IStrategy FREQUENT5 = FrequentInterruptsTransformer5::new;

    /**
     * Strategy of {@link FrequentInterruptsTransformer6}.
     */
    public static final IStrategy FREQUENT6 = FrequentInterruptsTransformer6::new;

    /**
     * System property to select the default strategy by its name, e.g. {@value FrequentInterruptsTransformer5#STRATEGY}.
     */
    public static final String DEFAULT_PROPERTY = "serialthreads.strategy";

    /**
     * Default strategy: {@link #FREQUENT5}, if not overridden by the system property {@link #DEFAULT_PROPERTY}.
     */
    public static final IStrategy DEFAULT = byName(System.getProperty(DEFAULT_PROPERTY, FrequentInterruptsTransformer5.STRATEGY));

    /**
     * Strategy by its name.
     *
     * @param name
     *         Name of the strategy, e.g. {@value FrequentInterruptsTransformer5#STRATEGY}.
     * @throws IllegalArgumentException
     *         If there is no strategy with the given name.
     */
    public static IStrategy byName(String name) {
        return switch (name) {
            case FrequentInterruptsTransformer.STRATEGY -> FREQUENT;
            case FrequentInterruptsTransformer2.STRATEGY -> FREQUENT2;
            case FrequentInterruptsTransformer3.STRATEGY -> FREQUENT3;
            case FrequentInterruptsTransformer4.STRATEGY -> FREQUENT4;
            case FrequentInterruptsTransformer5.STRATEGY -> FREQUENT5;
            case FrequentInterruptsTransformer6.STRATEGY -> FREQUENT6;
            default -> throw new IllegalArgumentException("Unknown strategy " + name);
        };
    }
}
