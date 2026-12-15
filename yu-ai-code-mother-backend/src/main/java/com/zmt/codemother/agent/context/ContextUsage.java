package com.zmt.codemother.agent.context;

/**
 * 一次上下文装配的用量估算。
 */
public record ContextUsage(long estimatedInputTokens, long inputBudget, double ratio) {

    public boolean exceeds(double threshold) {
        return ratio > threshold;
    }
}