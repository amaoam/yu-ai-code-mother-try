package com.zmt.codemother.agent;

import com.zmt.codemother.agent.run.RunRuntime;
import com.zmt.codemother.model.enums.CodeGenTypeEnum;
import com.zmt.codemother.monitor.MonitorContext;
import lombok.Builder;
import lombok.Data;

/**
 * 一次 Agent 运行所需的全部输入
 */
@Data
@Builder
public class AgentTask {

    /**
     * 应用 id，同时作为工具参数 @ToolMemoryId 与 workspace 归属
     */
    private long appId;

    /**
     * 代码生成类型
     */
    private CodeGenTypeEnum codeGenType;

    /**
     * 系统提示词全文
     */
    private String systemPrompt;

    /**
     * 工作模式：REACT 直接执行 / PLAN 只读规划，为空按 REACT 处理
     */
    private RunMode mode;

    /**
     * 用户本轮输入
     */
    private String userMessage;

    /**
     * 是否把工具规格一起发给模型
     */
    private boolean toolsEnabled;

    /**
     * 最多允许的模型轮次（含最后一次纯文本回复）
     */
    private int maxTurns;

    /**
     * 监控上下文：模型调用在工作线程上执行，需要显式带过去
     */
    private MonitorContext monitorContext;

    /**
     * 运行时句柄：提供取消检查点与工具调用序号，为空时不做取消检查
     */
    private RunRuntime runtime;

    public RunMode effectiveMode() {
        return mode == null ? RunMode.REACT : mode;
    }
}
