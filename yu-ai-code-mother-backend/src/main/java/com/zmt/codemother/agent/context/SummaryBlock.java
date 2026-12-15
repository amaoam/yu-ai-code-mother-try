package com.zmt.codemother.agent.context;

/**
 * 压缩摘要块：覆盖 [fromSeq, toSeq] 区间的对话。
 */
public record SummaryBlock(String summary, long fromSeq, long toSeq) implements ContentBlock {
}