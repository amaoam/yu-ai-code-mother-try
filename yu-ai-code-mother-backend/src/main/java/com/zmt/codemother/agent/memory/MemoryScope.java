package com.zmt.codemother.agent.memory;

/**
 * 记忆作用域：项目级（按 appId 隔离）与用户级（按 userId 隔离，跨项目）。
 */
public enum MemoryScope {
    PROJECT("project"),
    USER("user");

    private final String code;

    MemoryScope(String code) {
        this.code = code;
    }

    public String getCode() {
        return code;
    }

    public static MemoryScope from(String text) {
        if (text != null) {
            String trimmed = text.trim();
            for (MemoryScope scope : values()) {
                if (scope.code.equalsIgnoreCase(trimmed) || scope.name().equalsIgnoreCase(trimmed)) {
                    return scope;
                }
            }
        }
        throw new IllegalArgumentException("记忆范围只能是 project 或 user: " + text);
    }
}
