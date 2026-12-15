package com.zmt.codemother.agent.context;

/**
 * 工具结果块。resultRef 指向 tool_invocation 表中的完整结果；
 * 折叠后 content 置空、digest 保留首行摘要，模型侧只看到 result_ref 指针。
 */
public record ToolResultBlock(String toolUseId,
                              String toolName,
                              String content,
                              boolean isError,
                              String resultRef,
                              String digest) implements ContentBlock {

    public static ToolResultBlock fresh(String toolUseId, String toolName, String content,
                                        boolean isError, String resultRef) {
        return new ToolResultBlock(toolUseId, toolName, content, isError, resultRef, null);
    }

    /**
     * 是否已被折叠为 result_ref 引用
     */
    public boolean folded() {
        return content == null && resultRef != null;
    }

    public ToolResultBlock fold(String digest) {
        return new ToolResultBlock(toolUseId, toolName, null, isError, resultRef, digest);
    }
}