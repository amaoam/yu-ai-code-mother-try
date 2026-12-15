package com.zmt.codemother.agent.context;

/**
 * 一次自动压缩的结果。
 */
public record CompactionOutcome(AgentMessage summaryMessage, String summary,
                                long fromSeq, long toSeq, long tokensBefore, long tokensAfter) {
}