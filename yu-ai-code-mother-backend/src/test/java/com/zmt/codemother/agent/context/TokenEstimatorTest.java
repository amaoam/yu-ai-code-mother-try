package com.zmt.codemother.agent.context;

import org.junit.jupiter.api.Test;

import java.util.List;

import static org.junit.jupiter.api.Assertions.assertEquals;
import static org.junit.jupiter.api.Assertions.assertTrue;

/**
 * TokenEstimator 单测：启发式估算、单调性与校准系数区间。
 */
class TokenEstimatorTest {

    @Test
    void emptyTextIsZero() {
        TokenEstimator estimator = new TokenEstimator();
        assertEquals(0, estimator.estimate(null));
        assertEquals(0, estimator.estimate(""));
    }

    @Test
    void cjkCostsMoreThanAscii() {
        TokenEstimator estimator = new TokenEstimator();
        long cjk = estimator.estimate("你好世界你好世界");
        long ascii = estimator.estimate("abcdefghijkl");
        assertTrue(cjk > ascii);
    }

    @Test
    void estimateGrowsWithLength() {
        TokenEstimator estimator = new TokenEstimator();
        assertTrue(estimator.estimate("a".repeat(1000)) > estimator.estimate("a".repeat(10)));
    }

    @Test
    void estimateMessagesIncludesOverhead() {
        TokenEstimator estimator = new TokenEstimator();
        AgentMessage message = AgentMessage.draft("run_1", Role.USER, List.of(new TextBlock("你好")));
        assertTrue(estimator.estimateMessages(List.of(message)) >= estimator.estimate("你好"));
    }

    @Test
    void observeChangesFactorWithinBounds() {
        TokenEstimator estimator = new TokenEstimator();
        estimator.observe(100, 150);
        assertTrue(estimator.factor() > 1.0 && estimator.factor() <= 2.0);
        TokenEstimator low = new TokenEstimator();
        low.observe(100, 10);
        assertTrue(low.factor() < 1.0 && low.factor() >= 0.5);
    }

    @Test
    void observeIgnoresInvalidValues() {
        TokenEstimator estimator = new TokenEstimator();
        estimator.observe(0, 100);
        estimator.observe(100, 0);
        assertEquals(1.0, estimator.factor());
    }
}
