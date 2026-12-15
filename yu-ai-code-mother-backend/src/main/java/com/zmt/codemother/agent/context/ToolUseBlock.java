package com.zmt.codemother.agent.context;

/**
 * 模型发起的工具调用块，id 由模型生成，用于与结果块配对。
 */
public record ToolUseBlock(String id, String name, String arguments) implements ContentBlock {
}