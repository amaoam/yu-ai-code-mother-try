package com.zmt.codemother.agent.prompt;

/**
 * 一个带版本号与内容 hash 的提示词模板
 */
public record PromptTemplate(String id, String version, String path, String content, String hash) {
}
