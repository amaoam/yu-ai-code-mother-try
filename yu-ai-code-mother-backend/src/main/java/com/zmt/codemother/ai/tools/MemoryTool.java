package com.zmt.codemother.ai.tools;

import cn.hutool.core.util.StrUtil;
import cn.hutool.json.JSONObject;
import com.zmt.codemother.agent.memory.MemoryEntry;
import com.zmt.codemother.agent.memory.MemoryScope;
import com.zmt.codemother.agent.memory.MemorySection;
import com.zmt.codemother.agent.memory.MemoryService;
import com.zmt.codemother.agent.memory.MemorySource;
import com.zmt.codemother.exception.BusinessException;
import com.zmt.codemother.exception.ErrorCode;
import com.zmt.codemother.mapper.AppMapper;
import com.zmt.codemother.model.entity.App;
import dev.langchain4j.agent.tool.P;
import dev.langchain4j.agent.tool.Tool;
import dev.langchain4j.agent.tool.ToolMemoryId;
import jakarta.annotation.Resource;
import lombok.extern.slf4j.Slf4j;
import org.springframework.stereotype.Component;

/**
 * 记忆工具（B5）：让模型在对话中显式写入或更正项目记忆 / 用户偏好。
 * <p>
 * - project 作用域只能写项目记忆分类（tech/structure/pitfall/progress/requirement），按 appId 隔离；
 * - user 作用域只能写 preference（用户偏好），按应用归属用户隔离；
 * - 同分类 + 同主题的新结论会覆盖旧结论（旧条目置 SUPERSEDED）；
 * - 压缩摘要自动抽取的候选不经过本工具，落为 PENDING 等待确认。
 */
@Slf4j
@Component
public class MemoryTool extends BaseTool {

    public static final String TOOL_NAME = "memory";

    @Resource
    private MemoryService memoryService;

    @Resource
    private AppMapper appMapper;

    @Tool("保存或更正长期记忆。scope=project 写本项目记忆（section 可选 tech/structure/pitfall/progress/requirement）；scope=user 写当前用户偏好（section 必须是 preference）。同分类同主题的新结论会覆盖旧结论，旧结论不再注入后续提示词；主题或结论写错时应再次调用本工具覆盖或更正。")
    public String memory(
            @P("记忆作用域：project（本项目）或 user（当前用户，跨项目）") String scope,
            @P("记忆分类：project 用 tech/structure/pitfall/progress/requirement；user 用 preference") String section,
            @P("记忆主题，同分类同主题会互相覆盖，建议简短且稳定，例如「前端技术栈」「包管理器」") String topic,
            @P("记忆内容，一条只写一个结论，具体可执行") String content,
            @P(value = "重要度 1-5，越大越优先保留在记忆段 token 预算内，默认 3", required = false) Integer importance,
            @ToolMemoryId Long appId) {
        try {
            MemoryScope targetScope = MemoryScope.from(scope);
            MemorySection targetSection = MemorySection.from(section);
            int level = importance == null ? MemoryService.DEFAULT_IMPORTANCE : importance;
            MemoryEntry entry;
            if (targetScope == MemoryScope.PROJECT) {
                entry = memoryService.writeProject(appId, targetSection, topic, content, level,
                        MemorySource.USER_EXPLICIT, "tool:memory");
                return "已写入项目记忆: " + targetSection.getLabel() + "/" + entry.getTopic()
                        + "（id=" + entry.getId() + "）";
            }
            long userId = resolveUserId(appId);
            entry = memoryService.writeUser(userId, targetSection, topic, content, level,
                    MemorySource.USER_EXPLICIT, "tool:memory");
            return "已写入用户偏好: " + targetSection.getLabel() + "/" + entry.getTopic()
                    + "（id=" + entry.getId() + "）";
        } catch (IllegalArgumentException | BusinessException e) {
            String message = TOOL_FAILURE_PREFIX + "memory, 错误: " + e.getMessage();
            log.warn("记忆写入失败 appId={} scope={} section={} topic={}: {}", appId, scope, section, topic,
                    e.getMessage());
            return message;
        }
    }

    private long resolveUserId(Long appId) {
        if (appId == null || appId <= 0) {
            throw new BusinessException(ErrorCode.PARAMS_ERROR, "应用 ID 无效");
        }
        App app = appMapper.selectOneById(appId);
        if (app == null || app.getUserId() == null) {
            throw new BusinessException(ErrorCode.NOT_FOUND_ERROR, "应用不存在: " + appId);
        }
        return app.getUserId();
    }

    @Override
    public String getToolName() {
        return TOOL_NAME;
    }

    @Override
    public String getDisplayName() {
        return "保存记忆";
    }

    @Override
    public String generateToolExecutedResult(JSONObject arguments) {
        String scope = StrUtil.nullToEmpty(arguments.getStr("scope"));
        String section = StrUtil.nullToEmpty(arguments.getStr("section"));
        String topic = StrUtil.nullToEmpty(arguments.getStr("topic"));
        return String.format("[工具调用] %s %s/%s %s", getDisplayName(), scope, section, topic).trim();
    }
}
