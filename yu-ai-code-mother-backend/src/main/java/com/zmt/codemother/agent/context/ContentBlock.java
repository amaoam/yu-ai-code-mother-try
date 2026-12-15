package com.zmt.codemother.agent.context;

import com.fasterxml.jackson.annotation.JsonSubTypes;
import com.fasterxml.jackson.annotation.JsonTypeInfo;

/**
 * 结构化上下文块：一条 AgentMessage 由若干块组成。
 * tool_use.id 与 tool_result.toolUseId 强配对。
 */
@JsonTypeInfo(use = JsonTypeInfo.Id.NAME, include = JsonTypeInfo.As.PROPERTY, property = "type")
@JsonSubTypes({
        @JsonSubTypes.Type(value = TextBlock.class, name = "text"),
        @JsonSubTypes.Type(value = ToolUseBlock.class, name = "tool_use"),
        @JsonSubTypes.Type(value = ToolResultBlock.class, name = "tool_result"),
        @JsonSubTypes.Type(value = SummaryBlock.class, name = "summary"),
        @JsonSubTypes.Type(value = ImageBlock.class, name = "image")
})
public sealed interface ContentBlock
        permits TextBlock, ToolUseBlock, ToolResultBlock, SummaryBlock, ImageBlock {
}