package com.zmt.codemother.agent.prompt;

import cn.hutool.crypto.digest.DigestUtil;
import com.zmt.codemother.agent.RunMode;
import com.zmt.codemother.model.enums.CodeGenTypeEnum;
import org.springframework.stereotype.Component;

import java.util.LinkedHashMap;
import java.util.List;
import java.util.Map;

/**
 * 提示词版本表：每个模板 = id@version#内容hash，
 * 一次调用用到的全部段再合成一个组合版本 hash（记录到 agent_run.promptVersion）。
 */
@Component
public class PromptVersionRegistry {

    private final PromptTemplateRepository repository;

    public PromptVersionRegistry(PromptTemplateRepository repository) {
        this.repository = repository;
    }

    /**
     * 一次系统提示词装配用到的段，顺序即拼接顺序（稳定区在前，任务段在后）
     */
    public static List<String> segmentIds(RunMode mode, CodeGenTypeEnum codeGenType) {
        // HTML / MULTI_FILE 走纯文本代码块链路，不向模型下发任何工具：只给任务段，
        // 不能注入 core / environment / skills-catalog / mode-react 等工具指引，否则模型会输出伪工具调用标记。
        if (codeGenType != CodeGenTypeEnum.VUE_PROJECT) {
            return List.of(taskId(codeGenType));
        }
        return List.of("core", "environment", "memory", "skills-catalog",
                modeId(mode), taskId(codeGenType));
    }

    public static String modeId(RunMode mode) {
        return mode == RunMode.PLAN ? "mode-plan" : "mode-react";
    }

    public static String taskId(CodeGenTypeEnum codeGenType) {
        return switch (codeGenType) {
            case HTML -> "task-html";
            case MULTI_FILE -> "task-multi-file";
            case VUE_PROJECT -> "task-vue-project";
        };
    }

    /**
     * 组合版本 hash：段 id + 版本 + 内容 hash 依次拼接后取 sha256
     */
    public String compositeVersion(RunMode mode, CodeGenTypeEnum codeGenType) {
        StringBuilder sb = new StringBuilder();
        for (String id : segmentIds(mode, codeGenType)) {
            PromptTemplate template = repository.require(id);
            sb.append(id).append('@').append(template.version()).append('#')
                    .append(template.hash()).append('\n');
        }
        return DigestUtil.sha256Hex(sb.toString());
    }

    /**
     * 当前所有模板的 id → 版本号
     */
    public Map<String, String> versionTable() {
        Map<String, String> table = new LinkedHashMap<>();
        repository.all().forEach((id, template) -> table.put(id, template.version()));
        return table;
    }
}
