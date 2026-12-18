package com.zmt.codemother.agent;

import cn.hutool.json.JSONUtil;
import com.zmt.codemother.agent.context.AgentMessage;
import com.zmt.codemother.agent.context.ContentBlock;
import com.zmt.codemother.agent.context.ContextManager;
import com.zmt.codemother.agent.context.PromptBundle;
import com.zmt.codemother.agent.context.Role;
import com.zmt.codemother.agent.context.TextBlock;
import com.zmt.codemother.agent.context.TokenEstimator;
import com.zmt.codemother.agent.context.ToolInvocationResultResolver;
import com.zmt.codemother.agent.context.ToolResultBlock;
import com.zmt.codemother.agent.context.ToolUseBlock;
import com.zmt.codemother.agent.context.TranscriptStore;
import com.zmt.codemother.agent.plan.PlanRecord;
import com.zmt.codemother.agent.plan.PlanStore;
import com.zmt.codemother.agent.retrieval.RelevantFileSet;
import com.zmt.codemother.agent.run.CancelToken;
import com.zmt.codemother.agent.run.RunRuntime;
import com.zmt.codemother.agent.run.ToolInvocationRecorder;
import com.zmt.codemother.agent.subagent.SubagentBudgetExceededException;
import com.zmt.codemother.agent.subagent.SubagentScope;
import com.zmt.codemother.ai.tools.BaseTool;
import com.zmt.codemother.ai.tools.ExitPlanModeTool;
import com.zmt.codemother.exception.BusinessException;
import com.zmt.codemother.exception.ErrorCode;
import com.zmt.codemother.monitor.MonitorContext;
import com.zmt.codemother.monitor.MonitorContextHolder;
import com.zmt.codemother.utils.SpringContextUtil;
import dev.langchain4j.agent.tool.ToolExecutionRequest;
import dev.langchain4j.agent.tool.ToolSpecification;
import dev.langchain4j.data.message.AiMessage;
import dev.langchain4j.data.message.ChatMessage;
import dev.langchain4j.data.message.SystemMessage;
import dev.langchain4j.model.chat.StreamingChatModel;
import dev.langchain4j.model.chat.request.ChatRequest;
import dev.langchain4j.model.chat.response.ChatResponse;
import dev.langchain4j.model.chat.response.StreamingChatResponseHandler;
import dev.langchain4j.model.output.TokenUsage;
import dev.langchain4j.service.tool.ToolExecutor;
import jakarta.annotation.Resource;
import lombok.extern.slf4j.Slf4j;
import org.springframework.stereotype.Component;

import java.util.ArrayList;
import java.util.List;
import java.util.concurrent.CompletableFuture;
import java.util.concurrent.ExecutionException;
import java.util.concurrent.ExecutorService;
import java.util.concurrent.Executors;
import java.util.concurrent.TimeUnit;
import java.util.concurrent.TimeoutException;

/**
 * Agent 主循环：流式回复 → 工具调用 → 工具结果回填 → 再来一轮。
 * <p>
 * 只用 LangChain4j 上游原语（StreamingChatModel / ChatRequest / ToolSpecifications / DefaultToolExecutor），
 * 不再经过 AiServices 与 TokenStream。
 * <p>
 * 对话状态由 {@link TranscriptStore} 以结构化消息持久化，每轮模型调用前由 {@link ContextManager}
 * 做压缩与装配；本类只负责推进循环并通过 {@link AgentEmitter} 对外发声。
 */
@Slf4j
@Component
public class AgentLoop {

    /**
     * 单轮模型响应的最长等待时间（秒）
     */
    private static final int TURN_TIMEOUT_SECONDS = 300;
    /**
     * 取消检查的轮询间隔（毫秒），决定取消指令生效的延迟上限
     */
    private static final long CANCELLATION_POLL_MILLIS = 200L;
    /**
     * 每个 Agent 运行占用一个虚拟线程，阻塞式等待单轮流结束，逻辑线性可读
     */
    private static final ExecutorService EXECUTOR = Executors.newVirtualThreadPerTaskExecutor();
    /**
     * 工具失败时返回给模型的结果前缀，用于判定落库状态
     */
    private static final String TOOL_FAILURE_PREFIX = BaseTool.TOOL_FAILURE_PREFIX;
    private static final String TOOL_MISSING_PREFIX = "Error: there is no tool called ";
    private static final int PLAN_NUDGE_LIMIT = 2;

    @Resource
    private ToolRegistry toolRegistry;

    @Resource
    private ToolInvocationRecorder toolInvocationRecorder;

    @Resource
    private TranscriptStore transcriptStore;

    @Resource
    private ContextManager contextManager;

    @Resource
    private TokenEstimator tokenEstimator;

    @Resource
    private PlanStore planStore;

    @Resource
    private RelevantFileSet relevantFileSet;

    /**
     * 异步执行一次完整的 Agent 运行
     */
    public CompletableFuture<Void> run(AgentTask task, AgentEmitter emitter) {
        StreamingChatModel streamingChatModel =
                SpringContextUtil.getBean("streamingChatModelPrototype", StreamingChatModel.class);
        return run(task, emitter, streamingChatModel);
    }

    /**
     * 指定模型的异步执行入口，供子代理与单测注入可控的 StreamingChatModel
     */
    public CompletableFuture<Void> run(AgentTask task, AgentEmitter emitter, StreamingChatModel streamingChatModel) {
        return CompletableFuture.runAsync(() -> loop(task, streamingChatModel, emitter), EXECUTOR);
    }

    /**
     * 同步版本：内部执行循环，供异步包装与单测复用
     */
    void loop(AgentTask task, StreamingChatModel streamingChatModel, AgentEmitter emitter) {
        // 模型监听器依赖 ThreadLocal 里的监控上下文，工作线程需要显式恢复
        MonitorContext monitorContext = task.getMonitorContext();
        if (monitorContext != null) {
            MonitorContextHolder.setContext(monitorContext);
        }
        AgentLoopContext.set(emitter);
        try {
            doLoop(task, streamingChatModel, emitter);
        } finally {
            AgentLoopContext.clear();
            MonitorContextHolder.clearContext();
        }
    }

    private void doLoop(AgentTask task, StreamingChatModel streamingChatModel, AgentEmitter emitter) {
        RunRuntime runtime = task.getRuntime();
        CancelToken cancelToken = runtime == null ? null : runtime.cancelToken();
        String runId = runtime == null ? "local" : runtime.runId();
        long appId = task.getAppId();
        RunMode mode = task.effectiveMode();
        // 本轮用户输入先落 transcript，模型看到的上下文由 ContextManager 从 transcript 装配
        appendTranscript(task, appId, runId, Role.USER, List.of(new TextBlock(task.getUserMessage())));
        appendRelevantFilesHint(task, appId, runId);
        // PLAN 模式按模式过滤工具规格：写类工具既不下发也不可执行；子代理再按 allowedTools 收窄
        List<ToolSpecification> specifications = task.isToolsEnabled()
                ? toolRegistry.specifications(mode) : List.of();
        if (task.isSubagent() && !specifications.isEmpty()) {
            List<String> allowed = task.getAllowedTools() == null ? List.of() : task.getAllowedTools();
            specifications = specifications.stream().filter(s -> allowed.contains(s.name())).toList();
        }
        int planNudges = 0;
        for (int turn = 1; turn <= task.getMaxTurns(); turn++) {
            // 检查点一：每轮模型请求之前
            throwIfCancelled(cancelToken);
            PromptBundle bundle = contextManager.prepare(task);
            long estimatedInput = bundle.usage().estimatedInputTokens();
            ChatResponse response = callModel(streamingChatModel, bundle, specifications, emitter, cancelToken);
            observeUsage(task, runtime, estimatedInput, response);
            // 检查点一（后置）：取消发生在模型请求进行中时，这里立刻收口，不把本轮结果写回 transcript
            throwIfCancelled(cancelToken);
            AiMessage aiMessage = response.aiMessage();
            List<ToolExecutionRequest> requests = aiMessage.toolExecutionRequests() == null
                    ? List.of() : aiMessage.toolExecutionRequests();
            appendTranscript(task, appId, runId, Role.ASSISTANT, assistantBlocks(aiMessage, requests));
            if (requests.isEmpty()) {
                // PLAN 模式下模型只用文本回答计划时，轻推它改用 exitPlanMode（最多推 PLAN_NUDGE_LIMIT 次）
                if (mode == RunMode.PLAN && planNudges < PLAN_NUDGE_LIMIT) {
                    planNudges++;
                    appendTranscript(task, appId, runId, Role.USER, List.of(new TextBlock(
                            "请调用 exitPlanMode 工具提交完整执行计划，不要只输出文字。")));
                    continue;
                }
                return;
            }
            // 检查点二：模型已给出工具请求，但还没执行任何一个
            throwIfCancelled(cancelToken);
            for (ToolExecutionRequest request : requests) {
                // 检查点三：每个工具执行之前
                throwIfCancelled(cancelToken);
                emitter.onToolRequest(request);
                long startedAt = System.currentTimeMillis();
                SubagentScope scope = SubagentScope.current();
                if (scope != null) {
                    scope.setCurrentTool(request.name());
                }
                String deniedReason = modeDeniedReason(mode, request.name());
                if (deniedReason == null && task.isSubagent()) {
                    List<String> allowed = task.getAllowedTools() == null ? List.of() : task.getAllowedTools();
                    if (!allowed.contains(request.name())) {
                        deniedReason = "工具 " + request.name() + " 不在子代理「" + task.getSubagentName()
                                + "」允许的工具列表内，已拒绝执行。";
                        SubagentScope.recordDenial(request.name(), null, deniedReason, "TOOL");
                    }
                }
                if (deniedReason == null && scope != null) {
                    // 在工具真正读写文件之前按 allowedPaths 预检，拒绝记录会随子代理结果回传主 Agent
                    String pathArg = extractPathArgument(request.arguments());
                    if (pathArg != null && !pathArg.isBlank() && !scope.allows(pathArg)) {
                        deniedReason = "路径越界：不允许访问 " + pathArg + "（子代理 " + scope.getName()
                                + " 的 allowedPaths 限制为 " + scope.getAllowedPaths() + "）";
                        SubagentScope.recordDenial(request.name(), pathArg, deniedReason, "PATH");
                    }
                }
                if (deniedReason != null) {
                    // 越权工具调用：不执行，返回拒绝原因并留下 DENIED 记录
                    recordToolResult(task, runtime, appId, runId, request, deniedReason, "DENIED", startedAt);
                    emitter.onToolExecuted(request, deniedReason);
                    continue;
                }
                if (ExitPlanModeTool.TOOL_NAME.equals(request.name())) {
                    if (handleExitPlanMode(task, runtime, appId, runId, request, emitter, startedAt)) {
                        // 计划已提交，规划阶段到此结束，等待用户批准
                        return;
                    }
                    continue;
                }
                String result = executeTool(request, appId);
                String status = resolveToolStatus(result);
                recordToolResult(task, runtime, appId, runId, request, result, status, startedAt);
                emitter.onToolExecuted(request, result);
            }
        }
        throw new BusinessException(ErrorCode.SYSTEM_ERROR,
                "工具调用轮次超限（上限 " + task.getMaxTurns() + " 轮），已中止本次生成");
    }

    /**
     * 任务开始时注入相关文件候选清单（只有路径，不含正文），供模型自行决定读哪些文件。
     */
    private void appendRelevantFilesHint(AgentTask task, long appId, String runId) {
        if (!task.isToolsEnabled() || relevantFileSet == null || task.isSubagent()) {
            return;
        }
        try {
            String hint = relevantFileSet.renderHint(appId, task.getUserMessage());
            if (hint != null && !hint.isBlank()) {
                appendTranscript(task, appId, runId, Role.USER, List.of(new TextBlock(hint)));
            }
        } catch (Exception e) {
            log.warn("生成相关文件候选提示失败 appId={}：{}", appId, e.getMessage());
        }
    }

    /**
     * 该工具在当前模式下是否被禁止；允许时返回 null，禁止时返回给模型看的拒绝原因
     */
    private String modeDeniedReason(RunMode mode, String toolName) {
        if (ToolRegistry.isAllowed(mode, toolName)) {
            return null;
        }
        if (mode == RunMode.PLAN) {
            return "工具 " + toolName + " 在 PLAN 模式下不可用，已拒绝执行。"
                    + "规划阶段只允许使用 readFile / glob / grep / skill，完成后请调用 exitPlanMode 提交计划。";
        }
        return "工具 " + toolName + " 在当前模式下不可用，已拒绝执行。";
    }

    /**
     * 处理 exitPlanMode：计划为空按工具失败处理并继续循环；
     * 计划有效则落盘并通过 runtime 记录，返回 true 表示规划阶段结束。
     */
    private boolean handleExitPlanMode(AgentTask task, RunRuntime runtime, long appId, String runId,
                                       ToolExecutionRequest request, AgentEmitter emitter, long startedAt) {
        String plan = extractPlanText(request.arguments());
        if (plan == null || plan.isBlank()) {
            String failure = TOOL_FAILURE_PREFIX + request.name() + ", 错误: 计划内容不能为空";
            recordToolResult(task, runtime, appId, runId, request, failure, "FAILED", startedAt);
            emitter.onToolExecuted(request, failure);
            return false;
        }
        PlanRecord record = planStore.submit(appId, runId, plan);
        String result = "计划已提交（planId=" + record.getPlanId() + "），等待用户批准后执行";
        recordToolResult(task, runtime, appId, runId, request, result, "SUCCESS", startedAt);
        emitter.onToolExecuted(request, result);
        if (runtime != null) {
            runtime.planSubmitted(record.getPlanId(), plan);
        }
        return true;
    }

    private String extractPlanText(String arguments) {
        if (arguments == null || arguments.isBlank()) {
            return null;
        }
        try {
            return JSONUtil.parseObj(arguments).getStr("plan");
        } catch (Exception e) {
            log.warn("解析 exitPlanMode 参数失败: {}", e.getMessage());
            return null;
        }
    }

    /**
     * 工具结果落库并追加到 transcript
     */
    private void recordToolResult(AgentTask task, RunRuntime runtime, long appId, String runId,
                                  ToolExecutionRequest request, String result, String status, long startedAt) {
        long durationMs = System.currentTimeMillis() - startedAt;
        Long invocationId = toolInvocationRecorder.record(runtime, request, result, status, durationMs);
        String resultRef = invocationId == null ? null
                : ToolInvocationResultResolver.PREFIX + invocationId;
        boolean failed = "FAILED".equals(status) || "DENIED".equals(status);
        appendTranscript(task, appId, runId, Role.TOOL, List.of(
                ToolResultBlock.fresh(request.id(), request.name(), result, failed, resultRef)));
    }

    /**
     * 主运行写应用 transcript；子代理写独立 transcript，保证不会把子代理上下文混入主对话
     */
    private void appendTranscript(AgentTask task, long appId, String runId, Role role, List<ContentBlock> blocks) {
        if (task.isSubagent()) {
            transcriptStore.appendSubagent(appId, task.getSubRunId(), role, blocks);
        } else {
            transcriptStore.append(appId, runId, role, blocks);
        }
    }

    private String extractPathArgument(String arguments) {
        if (arguments == null || arguments.isBlank()) {
            return null;
        }
        try {
            cn.hutool.json.JSONObject obj = JSONUtil.parseObj(arguments);
            String path = obj.getStr("relativeFilePath");
            if (path != null && !path.isBlank()) {
                return path;
            }
            return obj.getStr("path");
        } catch (Exception e) {
            return null;
        }
    }

    /**
     * 把模型的一条回复转成 transcript 的块列表：文本块（非空时）+ 每个工具请求一个 tool_use 块。
     */
    private List<ContentBlock> assistantBlocks(AiMessage aiMessage, List<ToolExecutionRequest> requests) {
        List<ContentBlock> blocks = new ArrayList<>();
        if (aiMessage.text() != null && !aiMessage.text().isEmpty()) {
            blocks.add(new TextBlock(aiMessage.text()));
        }
        for (ToolExecutionRequest request : requests) {
            blocks.add(new ToolUseBlock(request.id(), request.name(), request.arguments()));
        }
        if (blocks.isEmpty()) {
            blocks.add(new TextBlock(""));
        }
        return blocks;
    }

    /**
     * 用真实 tokenUsage 校准 TokenEstimator（估算误差目标 ≤10%）
     */
    private void observeUsage(AgentTask task, RunRuntime runtime, long estimatedInput, ChatResponse response) {
        if (response == null) {
            return;
        }
        TokenUsage tokenUsage = response.tokenUsage();
        long used = 0;
        if (tokenUsage != null && tokenUsage.inputTokenCount() != null) {
            Integer actual = tokenUsage.inputTokenCount();
            if (actual > 0 && estimatedInput > 0) {
                tokenEstimator.observe(estimatedInput, actual);
            }
            long output = tokenUsage.outputTokenCount() == null ? 0L : tokenUsage.outputTokenCount();
            used = actual + output;
        }
        if (used <= 0) {
            AiMessage message = response.aiMessage();
            String text = message == null || message.text() == null ? "" : message.text();
            used = estimatedInput + tokenEstimator.estimate(text);
        }
        if (runtime != null) {
            runtime.addTokens(used);
            if (task.getTokenBudget() > 0 && runtime.tokensUsed() > task.getTokenBudget()) {
                throw new SubagentBudgetExceededException("子代理 token 预算超限：已用 "
                        + runtime.tokensUsed() + " 超过预算 " + task.getTokenBudget());
            }
        }
    }

    /**
     * 单轮调用：把流式回调桥接成阻塞的 ChatResponse
     */
    private ChatResponse callModel(StreamingChatModel streamingChatModel, PromptBundle bundle,
                                   List<ToolSpecification> specifications, AgentEmitter emitter,
                                   CancelToken cancelToken) {
        List<ChatMessage> messages = new ArrayList<>();
        messages.add(SystemMessage.from(bundle.systemPrompt()));
        messages.addAll(bundle.messages());
        ChatRequest.Builder builder = ChatRequest.builder().messages(messages);
        if (!specifications.isEmpty()) {
            builder.toolSpecifications(specifications);
        }
        CompletableFuture<ChatResponse> future = new CompletableFuture<>();
        streamingChatModel.chat(builder.build(), new StreamingChatResponseHandler() {

            @Override
            public void onPartialResponse(String partialResponse) {
                // 取消后丢弃迟到的增量，避免前端在取消之后还继续长文本
                if (cancelToken != null && cancelToken.isCancelled()) {
                    return;
                }
                emitter.onResponseChunk(partialResponse);
            }

            @Override
            public void onCompleteResponse(ChatResponse completeResponse) {
                future.complete(completeResponse);
            }

            @Override
            public void onError(Throwable error) {
                future.completeExceptionally(error);
            }
        });
        try {
            return awaitTurn(future, cancelToken);
        } catch (InterruptedException e) {
            Thread.currentThread().interrupt();
            throw new BusinessException(ErrorCode.SYSTEM_ERROR, "生成被中断");
        } catch (TimeoutException e) {
            throw new BusinessException(ErrorCode.SYSTEM_ERROR, "模型响应超时（" + TURN_TIMEOUT_SECONDS + " 秒）");
        } catch (ExecutionException e) {
            Throwable cause = e.getCause() == null ? e : e.getCause();
            throw new BusinessException(ErrorCode.SYSTEM_ERROR, "模型调用失败: " + cause.getMessage());
        }
    }

    /**
     * 等待本轮模型响应：分片轮询，使取消能在 CANCELLATION_POLL_MILLIS 内生效，
     * 而不必等整段流式响应结束（HTTP 请求本身不硬中断，已到达的增量在回调里丢弃）。
     */
    private ChatResponse awaitTurn(CompletableFuture<ChatResponse> future, CancelToken cancelToken)
            throws InterruptedException, TimeoutException, ExecutionException {
        long deadline = System.currentTimeMillis() + TURN_TIMEOUT_SECONDS * 1000L;
        while (true) {
            try {
                return future.get(CANCELLATION_POLL_MILLIS, TimeUnit.MILLISECONDS);
            } catch (TimeoutException e) {
                if (cancelToken != null) {
                    cancelToken.throwIfCancelled();
                }
                if (System.currentTimeMillis() >= deadline) {
                    throw e;
                }
            }
        }
    }

    /**
     * 执行一次工具调用，工具自身异常转成模型可见的错误文本，不中断整个循环
     */
    private String executeTool(ToolExecutionRequest request, long appId) {
        ToolExecutor executor = toolRegistry.executor(request.name());
        if (executor == null) {
            return TOOL_MISSING_PREFIX + request.name();
        }
        try {
            return executor.execute(request, appId);
        } catch (Exception e) {
            log.error("工具执行失败: {}", request.name(), e);
            return TOOL_FAILURE_PREFIX + request.name() + ", 错误: " + e.getMessage();
        }
    }

    /**
     * 工具返回失败文本时记为 FAILED，其余记为 SUCCESS
     */
    private String resolveToolStatus(String result) {
        if (result == null) {
            return "SUCCESS";
        }
        if (result.startsWith(TOOL_FAILURE_PREFIX) || result.startsWith(TOOL_MISSING_PREFIX)) {
            return "FAILED";
        }
        return "SUCCESS";
    }

    private void throwIfCancelled(CancelToken cancelToken) {
        if (cancelToken != null) {
            cancelToken.throwIfCancelled();
        }
    }
}
