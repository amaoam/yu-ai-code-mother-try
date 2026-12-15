package com.zmt.codemother.agent.run;

import java.util.concurrent.atomic.AtomicBoolean;

/**
 * 协作式取消令牌：置位后 Agent 循环在下一个安全边界停下，不再发起新的模型请求或工具调用。
 */
public class CancelToken {

    private final AtomicBoolean cancelled = new AtomicBoolean(false);

    private volatile String reason;

    /**
     * 请求取消，返回本次调用是否真正置位（重复取消返回 false）。
     */
    public boolean requestCancel(String reason) {
        if (cancelled.compareAndSet(false, true)) {
            this.reason = reason;
            return true;
        }
        return false;
    }

    public boolean isCancelled() {
        return cancelled.get();
    }

    public String getReason() {
        return reason;
    }

    /**
     * 取消检查点：已取消则抛出，由上层转成 CANCELLED 终态。
     */
    public void throwIfCancelled() {
        if (isCancelled()) {
            throw new RunCancelledException(reason == null ? "运行已取消" : reason);
        }
    }
}
