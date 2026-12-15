package com.zmt.codemother.agent;

/**
 * 工作模式：REACT 直接执行；PLAN 只读规划，计划批准后再执行。
 */
public enum RunMode {

    REACT,
    PLAN;

    /**
     * 解析请求参数，空值按 REACT 处理，非法值抛 IllegalArgumentException
     */
    public static RunMode parse(String value) {
        if (value == null || value.isBlank()) {
            return REACT;
        }
        for (RunMode mode : values()) {
            if (mode.name().equalsIgnoreCase(value.trim())) {
                return mode;
            }
        }
        throw new IllegalArgumentException("不支持的工作模式: " + value);
    }
}
