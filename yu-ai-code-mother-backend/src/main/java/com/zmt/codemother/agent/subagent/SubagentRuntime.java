package com.zmt.codemother.agent.subagent;

import com.zmt.codemother.agent.run.CancelToken;
import com.zmt.codemother.agent.run.RunRuntime;

import java.util.concurrent.atomic.AtomicInteger;
import java.util.concurrent.atomic.AtomicLong;

/**
 * 子代理运行时：独立 runId、独立取消令牌与 token 预算计数。
 * 子代理的工具调用不落 tool_invocation 表（该表要求 runId 对应 agent_run 记录）。
 */
public class SubagentRuntime implements RunRuntime {

    private final String subRunId;
    private final long appId;
    private final CancelToken cancelToken = new CancelToken();
    private final AtomicInteger toolInvocationSeq = new AtomicInteger(0);
    private final AtomicLong tokens = new AtomicLong(0);

    public SubagentRuntime(String subRunId, long appId) {
        this.subRunId = subRunId;
        this.appId = appId;
    }

    @Override
    public String runId() {
        return subRunId;
    }

    @Override
    public long appId() {
        return appId;
    }

    @Override
    public CancelToken cancelToken() {
        return cancelToken;
    }

    @Override
    public int nextToolInvocationSeq() {
        return toolInvocationSeq.incrementAndGet();
    }

    @Override
    public boolean persistsToolInvocations() {
        return false;
    }

    @Override
    public void addTokens(long delta) {
        if (delta > 0) {
            tokens.addAndGet(delta);
        }
    }

    @Override
    public long tokensUsed() {
        return tokens.get();
    }
}
