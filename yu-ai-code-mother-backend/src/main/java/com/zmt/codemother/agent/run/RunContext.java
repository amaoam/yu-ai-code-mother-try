package com.zmt.codemother.agent.run;

import com.zmt.codemother.agent.RunMode;
import com.zmt.codemother.model.enums.CodeGenTypeEnum;
import lombok.Getter;
import reactor.core.publisher.Flux;
import reactor.core.publisher.Sinks;

import java.time.Instant;
import java.util.concurrent.atomic.AtomicInteger;

/**
 * 一次运行的上下文：事件序号、事件回放缓冲、取消令牌与状态机。
 */
@Getter
public class RunContext implements RunRuntime {

    public static final String TYPE_MESSAGE = "message";

    public static final String TYPE_DONE = "done";

    public static final String TYPE_BUSINESS_ERROR = "business-error";

    public static final String TYPE_CANCELLED = "cancelled";

    public static final String TYPE_PLAN = "plan";

    private final String runId;

    private final long appId;

    private final long userId;

    private final CodeGenTypeEnum codeGenType;

    /**
     * 工作模式 REACT / PLAN
     */
    private final RunMode mode;

    private final CancelToken cancelToken = new CancelToken();

    /**
     * 事件回放缓冲：既支撑实时续流，也支撑断线后按 seq 回放
     */
    private final Sinks.Many<RunEvent> sink;

    private final AtomicInteger seq = new AtomicInteger();

    private final AtomicInteger toolSeq = new AtomicInteger();

    private final Instant startTime = Instant.now();

    private volatile RunStatus status = RunStatus.RUNNING;

    /**
     * PLAN 模式下已提交的计划（批准前非空），由 AgentLoop 通过 planSubmitted 写入
     */
    private volatile String planId;

    private volatile String planContent;

    public RunContext(String runId, long appId, long userId, CodeGenTypeEnum codeGenType, int replayLimit) {
        this(runId, appId, userId, codeGenType, RunMode.REACT, replayLimit);
    }

    public RunContext(String runId, long appId, long userId, CodeGenTypeEnum codeGenType, RunMode mode,
                      int replayLimit) {
        this.runId = runId;
        this.appId = appId;
        this.userId = userId;
        this.codeGenType = codeGenType;
        this.mode = mode == null ? RunMode.REACT : mode;
        this.sink = Sinks.many().replay().limit(Math.max(replayLimit, 1));
    }

    /**
     * 发出一个事件并返回它（seq 严格递增）
     */
    public RunEvent emit(String type, String payload) {
        RunEvent event = new RunEvent(runId, seq.incrementAndGet(), type, payload == null ? "" : payload);
        sink.tryEmitNext(event);
        return event;
    }

    public Flux<RunEvent> events() {
        return sink.asFlux();
    }

    /**
     * 已发出的最后一个事件序号
     */
    public long lastSeq() {
        return seq.get();
    }

    /**
     * 迁入终态，已是终态时返回 false（幂等）。
     */
    public synchronized boolean markFinished(RunStatus target) {
        if (status.isTerminal()) {
            return false;
        }
        RunStateMachine.checkTransition(status, target);
        this.status = target;
        sink.tryEmitComplete();
        return true;
    }

    @Override
    public String runId() {
        return runId;
    }

    @Override
    public long appId() {
        return appId;
    }

    @Override
    public long userId() {
        return userId;
    }

    @Override
    public CancelToken cancelToken() {
        return cancelToken;
    }

    @Override
    public int nextToolInvocationSeq() {
        return toolSeq.incrementAndGet();
    }

    @Override
    public void planSubmitted(String planId, String plan) {
        this.planId = planId;
        this.planContent = plan;
    }
}
