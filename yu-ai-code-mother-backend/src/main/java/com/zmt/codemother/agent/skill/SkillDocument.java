package com.zmt.codemother.agent.skill;

import java.util.List;

/**
 * 一次 skill 工具命中的结果：正文 + references 清单
 */
public record SkillDocument(SkillMetadata metadata, String body, List<String> references) {
}
