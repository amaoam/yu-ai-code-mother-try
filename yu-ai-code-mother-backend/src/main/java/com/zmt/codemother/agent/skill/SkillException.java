package com.zmt.codemother.agent.skill;

/**
 * 技能加载/校验/引用读取失败（SkillTool 会转成以失败前缀开头的工具结果）
 */
public class SkillException extends RuntimeException {

    public SkillException(String message) {
        super(message);
    }
}
