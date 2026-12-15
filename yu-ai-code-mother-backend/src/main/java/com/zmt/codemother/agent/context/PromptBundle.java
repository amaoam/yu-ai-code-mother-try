package com.zmt.codemother.agent.context;

import dev.langchain4j.data.message.ChatMessage;

import java.util.List;

/**
 * 装配好的模型输入：System 提示词、历史消息、用量估算。
 */
public record PromptBundle(String systemPrompt, List<ChatMessage> messages, ContextUsage usage) {
}