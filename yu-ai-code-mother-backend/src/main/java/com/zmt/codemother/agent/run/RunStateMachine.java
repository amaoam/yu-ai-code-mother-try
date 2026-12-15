package com.zmt.codemother.agent.run;

/**
 * 运行状态机：只允许 RUNNING -> COMPLETED / FAILED / CANCELLED / WAITING_APPROVAL，终态不可再迁移。
 */
public final class RunStateMachine {

    private RunStateMachine() {
    }

    /**
     * 校验状态迁移，非法迁移直接抛出。
     *
     * @param from 当前状态
     * @param to   目标状态
     */
    public static void checkTransition(RunStatus from, RunStatus to) {
        if (from == null) {
            throw new IllegalArgumentException("运行状态缺失");
        }
        if (to == null) {
            throw new IllegalArgumentException("目标状态缺失");
        }
        if (to == RunStatus.RUNNING) {
            throw new IllegalStateException("运行状态只能由创建进入，不允许回到 RUNNING");
        }
        if (from.isTerminal()) {
            throw new IllegalStateException("运行已处于终态 " + from + "，不允许再迁移到 " + to);
        }
    }
}
