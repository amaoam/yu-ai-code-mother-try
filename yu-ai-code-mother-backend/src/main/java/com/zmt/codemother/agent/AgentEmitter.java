package com.zmt.codemother.agent;

import com.zmt.codemother.agent.subagent.SubagentEvent;
import dev.langchain4j.agent.tool.ToolExecutionRequest;

/**
 * Agent 循环的事件出口。
 * <p>
 * 循环本身不关心传输格式：谁消费就把事件转成谁要的样子。
 * VUE 项目走 SSE JSON 消息，HTML/多文件走纯文本流，B2 起还会接上下文压缩与 transcript 落盘。
 */
public interface AgentEmitter {

    /**
     * 模型输出的文本增量
     */
    void onResponseChunk(String text);

    /**
     * 模型决定调用某个工具
     */
    void onToolRequest(ToolExecutionRequest request);

    /**
     * 工具执行完毕
     */
    void onToolExecuted(ToolExecutionRequest request, String result);

    /**
     * 子代理生命周期事件（开始/工具轨迹/结束）；默认忽略，SSE JSON 流会转成 subagent 消息
     */
    default void onSubagentEvent(SubagentEvent event) {
    }
}
