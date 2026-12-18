package com.zmt.codemother.agent.subagent;

/**
 * 子代理 token 预算超限
 */
public class SubagentBudgetExceededException extends RuntimeException {

    public SubagentBudgetExceededException(String message) {
        super(message);
    }
}
