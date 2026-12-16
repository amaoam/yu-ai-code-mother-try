package com.zmt.codemother.agent.skill;

import java.util.List;

/**
 * 技能元数据（只有元数据会注入 system prompt，正文不进 system prompt）
 */
public record SkillMetadata(
        String name,
        String description,
        String whenToUse,
        String version,
        List<String> allowedTools,
        SkillSource source
) {
}
