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
}
