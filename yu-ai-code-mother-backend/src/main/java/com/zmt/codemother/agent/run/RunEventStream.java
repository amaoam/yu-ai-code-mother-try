package com.zmt.codemother.agent.run;

import cn.hutool.json.JSONUtil;
import jakarta.annotation.Resource;
import lombok.extern.slf4j.Slf4j;
import org.springframework.http.codec.ServerSentEvent;
import org.springframework.stereotype.Component;
import reactor.core.publisher.Flux;

import java.util.LinkedHashMap;
import java.util.Map;
import java.util.concurrent.CompletionException;
import java.util.concurrent.ExecutionException;

/**
 * 把运行事件包装成 SSE：事件 id 为 seq，data 为 {runId,seq,type,d} 信封。
 */
@Slf4j
@Component
public class RunEventStream {

    private static final int BUSINESS_ERROR_CODE = 50000;

    @Resource
    private AgentRunRegistry agentRunRegistry;

    /**
     * 包装本次运行的内容流：补 done、把异常转成流内事件（不再走 ResponseEntity 二次写）、断连即请求取消。
     */
    public Flux<ServerSentEvent<String>> wrap(Flux<String> content, RunContext context) {
        Flux<ServerSentEvent<String>> body = content
                .map(chunk -> toSse(context.emit(RunContext.TYPE_MESSAGE, chunk)));
        return body
                .concatWith(Flux.defer(() -> {
                    // PLAN 模式提交了计划：先发 plan 事件，运行以 WAITING_APPROVAL 收尾，等待用户批准
                    if (context.getPlanId() != null) {
                        Map<String, Object> payload = new LinkedHashMap<>();
                        payload.put("planId", context.getPlanId());
                        payload.put("plan", context.getPlanContent());
                        ServerSentEvent<String> planEvent = toSse(context.emit(RunContext.TYPE_PLAN,
                                JSONUtil.toJsonStr(payload)));
                        ServerSentEvent<String> done = toSse(context.emit(RunContext.TYPE_DONE, ""));
                        agentRunRegistry.finish(context, RunStatus.WAITING_APPROVAL, null);
                        return Flux.just(planEvent, done);
                    }
                    ServerSentEvent<String> done = toSse(context.emit(RunContext.TYPE_DONE, ""));
                    agentRunRegistry.finish(context, RunStatus.COMPLETED, null);
                    return Flux.just(done);
                }))
                .onErrorResume(error -> handleError(context, unwrap(error)))
                .doOnCancel(() -> {
                    // 客户端断开：协作式取消，Agent 循环会在下一个检查点停下
                    context.getCancelToken().requestCancel("客户端断开连接");
                    agentRunRegistry.finish(context, RunStatus.CANCELLED, "客户端断开连接");
                });
    }

    /**
     * 断线续流：回放 seq 大于 afterSeq 的事件（运行仍在进行时随后续事件继续推送）。
     */
    public Flux<ServerSentEvent<String>> resume(String runId, long afterSeq) {
        RunContext context = agentRunRegistry.require(runId);
        return context.events()
                .filter(event -> event.seq() > afterSeq)
                .map(this::toSse);
    }

    /**
     * 连运行都没建立起来的失败：still 以 SSE 形式返回，避免响应头提交后二次写。
     */
    public Flux<ServerSentEvent<String>> failure(Throwable error) {
        Throwable cause = unwrap(error);
        String message = messageOf(cause);
        log.warn("生成请求在建立运行前失败: {}", message);
        return Flux.just(
                toSse(new RunEvent("", 1, RunContext.TYPE_BUSINESS_ERROR, errorPayload(message))),
                toSse(new RunEvent("", 2, RunContext.TYPE_DONE, "")));
    }

    private Flux<ServerSentEvent<String>> handleError(RunContext context, Throwable error) {
        boolean cancelled = error instanceof RunCancelledException || context.getCancelToken().isCancelled();
        RunStatus target = cancelled ? RunStatus.CANCELLED : RunStatus.FAILED;
        String message = messageOf(error);
        String type = cancelled ? RunContext.TYPE_CANCELLED : RunContext.TYPE_BUSINESS_ERROR;
        log.warn("运行异常结束 runId={} status={} message={}", context.getRunId(), target, message);
        ServerSentEvent<String> errorEvent = toSse(context.emit(type, errorPayload(message)));
        ServerSentEvent<String> doneEvent = toSse(context.emit(RunContext.TYPE_DONE, ""));
        agentRunRegistry.finish(context, target, message);
        return Flux.just(errorEvent, doneEvent);
    }

    private ServerSentEvent<String> toSse(RunEvent event) {
        Map<String, Object> envelope = new LinkedHashMap<>();
        envelope.put("runId", event.runId());
        envelope.put("seq", event.seq());
        envelope.put("type", event.type());
        envelope.put("d", event.payload());
        return ServerSentEvent.<String>builder()
                .id(String.valueOf(event.seq()))
                // 事件名与信封 type 一致，前端既能用 onmessage（message）也能用 addEventListener 收 done/业务错误
                .event(event.type())
                .data(JSONUtil.toJsonStr(envelope))
                .build();
    }

    private String errorPayload(String message) {
        Map<String, Object> payload = new LinkedHashMap<>();
        payload.put("code", BUSINESS_ERROR_CODE);
        payload.put("message", message);
        return JSONUtil.toJsonStr(payload);
    }

    private String messageOf(Throwable error) {
        if (error == null) {
            return "生成失败";
        }
        String message = error.getMessage();
        return message == null || message.isBlank() ? error.getClass().getSimpleName() : message;
    }

    private Throwable unwrap(Throwable error) {
        if ((error instanceof CompletionException || error instanceof ExecutionException)
                && error.getCause() != null) {
            return unwrap(error.getCause());
        }
        return error;
    }
}
