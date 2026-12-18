package com.zmt.codemother.agent.subagent;

import java.util.List;

/**
 * 子代理定义，来自 agents/<name>.md 的 frontmatter 与正文。
 */
public record SubagentDefinition(
        String name,
        String description,
        String systemPrompt,
        List<String> allowedTools,
        List<String> allowedPaths,
        int maxTurns,
        long timeoutSeconds,
        long tokenBudget
) {
    public SubagentDefinition {
        description = description == null ? "" : description;
        systemPrompt = systemPrompt == null ? "" : systemPrompt;
        allowedTools = allowedTools == null ? List.of() : List.copyOf(allowedTools);
        allowedPaths = allowedPaths == null ? List.of() : List.copyOf(allowedPaths);
    }
}
