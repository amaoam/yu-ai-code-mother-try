package com.zmt.codemother.ai.tools;

import cn.hutool.json.JSONObject;
import cn.hutool.json.JSONUtil;
import com.zmt.codemother.agent.AgentEmitter;
import com.zmt.codemother.agent.AgentLoopContext;
import com.zmt.codemother.agent.subagent.SubagentDefinitionRegistry;
import com.zmt.codemother.agent.subagent.SubagentResult;
import com.zmt.codemother.agent.subagent.SubagentRunner;
import dev.langchain4j.agent.tool.P;
import dev.langchain4j.agent.tool.Tool;
import dev.langchain4j.agent.tool.ToolMemoryId;
import jakarta.annotation.Resource;
import lombok.extern.slf4j.Slf4j;
import org.springframework.stereotype.Component;

import java.util.ArrayList;
import java.util.LinkedHashMap;
import java.util.List;
import java.util.Map;

/**
 * 主 Agent 侧的任务派发工具（B7 Subagent 与隔离）：
 * 把探索、审查或批量修改交给独立上下文的子代理执行，主对话只接收紧凑结论与补丁。
 */
@Slf4j
@Component
public class TaskTool extends BaseTool {

    public static final String TOOL_NAME = "task";

    @Resource
    private SubagentRunner subagentRunner;

    @Resource
    private SubagentDefinitionRegistry definitionRegistry;

    @Tool("把一项独立任务派发给子代理执行（可用子代理见 system prompt 的「可用子代理」列表）。"
            + "子代理有独立上下文，看不到当前对话历史，只能看到 task 提示词与 attachments 显式列出的文件路径；"
            + "只读型子代理适合读大量文件后给出结论，修改型子代理的改动会以补丁形式返回，需要再调用 applyPatch 合并。")
    public String task(
            @P("子代理名称，例如 explorer / reviewer / implementer") String name,
            @P("交给子代理的完整任务说明（自包含，含目标、范围与期望输出）") String task,
            @P(value = "可选：显式附件文件相对路径，用英文逗号或换行分隔；子代理只能额外看到这些文件", required = false) String attachments,
            @ToolMemoryId Long appId) {
        try {
            if (name == null || name.isBlank()) {
                return TOOL_FAILURE_PREFIX + "task, 错误: 子代理名称不能为空" + availableHint(appId);
            }
            if (task == null || task.isBlank()) {
                return TOOL_FAILURE_PREFIX + "task, 错误: 任务说明不能为空";
            }
            if (appId == null) {
                return TOOL_FAILURE_PREFIX + "task, 错误: 缺少应用 ID";
            }
            AgentEmitter parentEmitter = AgentLoopContext.get();
            SubagentResult result = subagentRunner.run(appId, name.trim(), task, parseAttachments(attachments), parentEmitter);
            Map<String, Object> payload = new LinkedHashMap<>();
            payload.put("subRunId", result.getSubRunId());
            payload.put("name", result.getName());
            payload.put("status", result.getStatus());
            payload.put("reason", result.getReason());
            payload.put("summary", result.getSummary());
            payload.put("findings", result.getFindings());
            payload.put("patches", result.getPatches());
            payload.put("denials", result.getDenials());
            payload.put("transcriptPath", result.getTranscriptPath());
            payload.put("durationMs", result.getDurationMs());
            payload.put("toolCalls", result.getToolCalls());
            payload.put("tokensUsed", result.getTokensUsed());
            if (result.getPatches() != null && !result.getPatches().isEmpty()) {
                payload.put("nextAction", "子代理产出了文件补丁，请逐个调用 applyPatch(patchId) 合并；"
                        + "若返回冲突报告，请重新读取该文件最新内容后再处理，不要盲目覆盖。");
            }
            return JSONUtil.toJsonStr(payload);
        } catch (Exception e) {
            log.error("派发子代理失败 appId={} name={}", appId, name, e);
            return TOOL_FAILURE_PREFIX + "task, 错误: " + e.getMessage();
        }
    }

    private String availableHint(Long appId) {
        if (definitionRegistry == null || appId == null) {
            return "";
        }
        try {
            return "；可用子代理：" + definitionRegistry.catalog(appId);
        } catch (Exception e) {
            return "";
        }
    }

    private static List<String> parseAttachments(String attachments) {
        List<String> list = new ArrayList<>();
        if (attachments == null || attachments.isBlank()) {
            return list;
        }
        for (String item : attachments.split("[,，\\n\\r]+")) {
            String trimmed = item.trim();
            if (!trimmed.isEmpty() && !list.contains(trimmed)) {
                list.add(trimmed);
            }
        }
        return list;
    }

    @Override
    public String getToolName() {
        return TOOL_NAME;
    }

    @Override
    public String getDisplayName() {
        return "派发子代理";
    }

    @Override
    public String generateToolExecutedResult(JSONObject arguments) {
        String name = arguments == null ? "" : arguments.getStr("name", "");
        String task = arguments == null ? "" : arguments.getStr("task", "");
        if (task.length() > 80) {
            task = task.substring(0, 80) + "...";
        }
        return "[工具调用] 派发子代理 " + name + "：" + task;
    }
}