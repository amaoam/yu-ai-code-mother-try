package com.zmt.codemother.agent.context;

/**
 * 图片块：媒体类型 + base64 内容。本轮只保留结构，不参与模型消息拼装。
 */
public record ImageBlock(String mediaType, String base64) implements ContentBlock {
}