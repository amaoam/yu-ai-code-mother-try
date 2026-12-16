package com.zmt.codemother.ai.tools;

import cn.hutool.core.util.StrUtil;
import cn.hutool.json.JSONObject;
import com.zmt.codemother.agent.skill.SkillDocument;
import com.zmt.codemother.agent.skill.SkillException;
import com.zmt.codemother.agent.skill.SkillRegistry;
import dev.langchain4j.agent.tool.P;
import dev.langchain4j.agent.tool.Tool;
import dev.langchain4j.agent.tool.ToolMemoryId;
import jakarta.annotation.Resource;
import lombok.extern.slf4j.Slf4j;
import org.springframework.stereotype.Component;

/**
 * 技能加载工具（B4 渐进式披露）：
 * 模型在 system prompt 里只能看到技能元数据，需要时调用本工具加载 SKILL.md 正文，
 * 或通过 reference 读取该技能 references/ 下的单个引用文件。
 */
@Slf4j
@Component
public class SkillTool extends BaseTool {

    public static final String TOOL_NAME = "skill";

    @Resource
    private SkillRegistry skillRegistry;

    @Tool("加载指定技能的完整说明（SKILL.md 正文）；传入 reference 时读取该技能 references/ 下的单个引用文件。技能名必须来自 system prompt 的「可用技能」列表。")
    public String skill(
            @P("技能名称，例如 vue3-scaffold") String name,
            @P(value = "可选：要读取的引用文件相对路径，例如 references/router-conventions.md", required = false) String reference,
            @ToolMemoryId Long appId) {
        try {
            if (StrUtil.isBlank(reference)) {
                return formatSkill(skillRegistry.load(appId, name));
            }
            return formatReference(name, reference, skillRegistry.loadReference(appId, name, reference));
        } catch (SkillException | IllegalArgumentException e) {
            // 返回失败前缀文本，AgentLoop 据此把 tool_invocation 记为 FAILED；异常不抛出避免中断循环
            String message = TOOL_FAILURE_PREFIX + "skill, 错误: " + e.getMessage();
            log.warn("技能加载失败 appId={} name={} reference={}: {}", appId, name, reference, e.getMessage());
            return message;
        }
    }

    private static String formatSkill(SkillDocument document) {
        StringBuilder sb = new StringBuilder();
        sb.append("# 技能：").append(document.metadata().name())
                .append("（v").append(document.metadata().version()).append("）\n\n");
        sb.append("## 可加载的引用文件（需要时再次调用 skill(name, reference)）\n");
        if (document.references().isEmpty()) {
            sb.append("（无）\n");
        } else {
            for (String reference : document.references()) {
                sb.append("- ").append(reference).append("\n");
            }
        }
        sb.append("\n## 技能正文\n").append(document.body());
        return sb.toString();
    }

    private static String formatReference(String name, String reference, String content) {
        return "# 技能引用：" + name + " / " + reference + "\n\n" + content;
    }

    @Override
    public String getToolName() {
        return TOOL_NAME;
    }

    @Override
    public String getDisplayName() {
        return "加载技能";
    }

    @Override
    public String generateToolExecutedResult(JSONObject arguments) {
        String name = arguments.getStr("name");
        String reference = arguments.getStr("reference");
        if (StrUtil.isBlank(reference)) {
            return String.format("[工具调用] %s %s", getDisplayName(), name);
        }
        return String.format("[工具调用] %s %s（%s）", getDisplayName(), name, reference);
    }
}
