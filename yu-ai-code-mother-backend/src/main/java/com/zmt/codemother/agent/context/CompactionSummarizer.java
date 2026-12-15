package com.zmt.codemother.agent.context;

/**
 * 摘要生成器：把待压缩的对话文本压成七段结构化摘要。
 */
public interface CompactionSummarizer {

    String summarize(String systemPrompt, String transcriptText);
}