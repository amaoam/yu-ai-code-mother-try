package com.zmt.codemother.agent.context;

import lombok.Data;
import org.springframework.beans.factory.annotation.Value;
import org.springframework.stereotype.Component;

/**
 * 上下文预算配置：输入 1M / 输出 393216（DeepSeek 官方上下文 1M，最大输出 256K~384K 级别）。
 */
@Data
@Component
public class ContextBudget {

    @Value("${agent.context.input-budget:1048576}")
    private long inputBudget = 1048576;

    @Value("${agent.context.output-budget:393216}")
    private long outputBudget = 393216;

    @Value("${agent.context.auto-compact-ratio:0.8}")
    private double autoCompactRatio = 0.8;

    @Value("${agent.context.keep-recent-turns:8}")
    private int keepRecentTurns = 8;

    @Value("${agent.context.micro-compact-keep-turns:3}")
    private int microCompactKeepTurns = 3;

    @Value("${agent.context.micro-compact-min-chars:200}")
    private int microCompactMinChars = 200;
}