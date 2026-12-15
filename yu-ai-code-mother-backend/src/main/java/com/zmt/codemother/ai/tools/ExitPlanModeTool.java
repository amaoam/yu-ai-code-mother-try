package com.zmt.codemother.ai.tools;

import cn.hutool.json.JSONObject;
import dev.langchain4j.agent.tool.P;
import dev.langchain4j.agent.tool.Tool;
import dev.langchain4j.agent.tool.ToolMemoryId;
import org.springframework.stereotype.Component;

/**
 * PLAN 模式专用：提交完整执行计划并结束规划阶段（实际落盘与等待批准由 AgentLoop 处理）
 */
@Component
public class ExitPlanModeTool extends BaseTool {

    public static final String TOOL_NAME = "exitPlanMode";

    @Override
    public String getToolName() {
        return TOOL_NAME;
    }

    @Override
    public String getDisplayName() {
        return "提交计划";
    }

    @Tool("规划完成后调用此工具提交完整执行计划并等待用户批准；批准前不会执行任何写操作")
    public String exitPlanMode(
            @P("完整的执行计划（Markdown 文本，包含目标、涉及的文件与改动点、实现步骤、验证方式）") String plan,
            @ToolMemoryId Long appId) {
        return "计划已提交，等待用户批准";
    }

    @Override
    public String generateToolExecutedResult(JSONObject arguments) {
        return "\n\n[计划已提交，等待用户批准]\n\n";
    }
}
