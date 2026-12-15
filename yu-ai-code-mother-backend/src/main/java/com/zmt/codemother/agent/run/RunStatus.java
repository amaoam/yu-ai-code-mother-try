package com.zmt.codemother.agent.run;

/**
 * 运行状态。RUNNING 为唯一非终态。
 */
public enum RunStatus {

    RUNNING,
    COMPLETED,
    FAILED,
    CANCELLED,
    /**
     * PLAN 模式已提交计划，等待用户批准（该次运行到此结束，批准后另起一次 REACT 运行）
     */
    WAITING_APPROVAL;

    /**
     * 是否为终态（终态不可再迁移）
     */
    public boolean isTerminal() {
        return this != RUNNING;
    }
}
