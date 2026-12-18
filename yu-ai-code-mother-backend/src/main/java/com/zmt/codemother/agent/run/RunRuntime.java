package com.zmt.codemother.agent.run;

/**
 * Agent 执行期可见的运行时句柄，用于取消检查与工具调用序号分配。
 */
public interface RunRuntime {

    String runId();

    long appId();

    CancelToken cancelToken();

    /**
     * 分配本次运行内下一个工具调用序号
     */
    int nextToolInvocationSeq();

    /**
     * PLAN 模式下计划已提交：记录 planId 与计划全文，供事件流在收尾时发出 plan 事件
     */
    default void planSubmitted(String planId, String plan) {
    }

    /**
     * 当前应用归属用户（B5 用户偏好记忆按它隔离）；未知时返回 0 表示不注入用户偏好
     */
    default long userId() {
        return 0L;
    }

    /**
     * 是否把工具调用写入 tool_invocation（子代理使用独立 transcript，不写入主运行的表）
     */
    default boolean persistsToolInvocations() {
        return true;
    }

    /**
     * 累计本次运行消耗的 token（子代理预算统计用）
     */
    default void addTokens(long tokens) {
    }

    default long tokensUsed() {
        return 0L;
    }
}
