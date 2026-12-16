package com.zmt.codemother.agent.skill;

import java.nio.file.Path;
import java.util.List;

/**
 * 一份已解析的技能：元数据 + 正文 + references 相对路径清单。
 * dir 不为空时是文件系统来源（平台/项目级），为空时是 classpath 内置技能。
 */
record SkillDefinition(SkillMetadata metadata, Path dir, String body, List<String> references) {
}
