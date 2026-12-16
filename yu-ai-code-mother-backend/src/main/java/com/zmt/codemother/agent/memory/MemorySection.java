package com.zmt.codemother.agent.memory;

/**
 * 记忆分类。每个分类归属唯一作用域：项目记忆五类，用户记忆只有偏好一类。
 */
public enum MemorySection {
    TECH("tech", "技术栈与约定", MemoryScope.PROJECT),
    STRUCTURE("structure", "目录职责", MemoryScope.PROJECT),
    PITFALL("pitfall", "已知坑", MemoryScope.PROJECT),
    PROGRESS("progress", "已完成与待办", MemoryScope.PROJECT),
    REQUIREMENT("requirement", "用户显式要求", MemoryScope.PROJECT),
    PREFERENCE("preference", "用户偏好", MemoryScope.USER);

    private final String code;
    private final String label;
    private final MemoryScope scope;

    MemorySection(String code, String label, MemoryScope scope) {
        this.code = code;
        this.label = label;
        this.scope = scope;
    }

    public String getCode() {
        return code;
    }

    public String getLabel() {
        return label;
    }

    public MemoryScope getScope() {
        return scope;
    }

    public static MemorySection from(String text) {
        if (text != null) {
            String trimmed = text.trim();
            for (MemorySection section : values()) {
                if (section.code.equalsIgnoreCase(trimmed) || section.name().equalsIgnoreCase(trimmed)) {
                    return section;
                }
            }
        }
        throw new IllegalArgumentException("未知的记忆分类: " + text + "（可选 tech/structure/pitfall/progress/requirement/preference）");
    }
}
