package com.zmt.codemother.ai.tools;

import cn.hutool.json.JSONObject;
import com.zmt.codemother.agent.subagent.PatchStore;
import dev.langchain4j.agent.tool.P;
import dev.langchain4j.agent.tool.Tool;
import dev.langchain4j.agent.tool.ToolMemoryId;
import jakarta.annotation.Resource;
import org.springframework.stereotype.Component;

/**
 * 合并子代理产出的文件补丁：基线 hash 不一致时拒绝覆盖并返回冲突报告。
 */
@Component
public class ApplyPatchTool extends BaseTool {

    public static final String TOOL_NAME = "applyPatch";

    @Resource
    private PatchStore patchStore;

    @Tool("把子代理（task 工具）返回的文件补丁合并到真实项目。补丁按基线内容 hash 校验，若文件已被其他修改改动则拒绝覆盖并返回冲突报告。")
    public String applyPatch(@P("task 工具返回的 patchId，例如 patch_xxx") String patchId,
                             @ToolMemoryId Long appId) {
        try {
            if (appId == null) {
                return TOOL_FAILURE_PREFIX + "applyPatch, 错误: 缺少应用 ID";
            }
            PatchStore.MergeResult result = patchStore.apply(appId, patchId);
            if (!result.success()) {
                return TOOL_FAILURE_PREFIX + "applyPatch, " + result.message();
            }
            return result.message();
        } catch (Exception e) {
            return TOOL_FAILURE_PREFIX + "applyPatch, 错误: " + e.getMessage();
        }
    }

    @Override
    public String getToolName() {
        return TOOL_NAME;
    }

    @Override
    public String getDisplayName() {
        return "合并子代理补丁";
    }

    @Override
    public String generateToolExecutedResult(JSONObject arguments) {
        String patchId = arguments == null ? "" : arguments.getStr("patchId", "");
        return "[工具调用] 合并补丁 " + patchId;
    }
}