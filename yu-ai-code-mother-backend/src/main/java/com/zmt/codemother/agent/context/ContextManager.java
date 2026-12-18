package com.zmt.codemother.agent.context;

import com.fasterxml.jackson.databind.ObjectMapper;
import com.zmt.codemother.agent.AgentTask;
import com.zmt.codemother.agent.ToolRegistry;
import com.zmt.codemother.agent.run.RunRuntime;
import lombok.extern.slf4j.Slf4j;
import org.springframework.stereotype.Component;

import java.util.List;

/**
 * 每轮模型调用前装配上下文：微观压缩 → 预算检查 → 必要时自动压缩 → 组装 PromptBundle。
 */
@Slf4j
@Component
public class ContextManager {

    private final TranscriptStore transcriptStore;
    private final ContextBuilder contextBuilder;
    private final Compactor compactor;
    private final TokenEstimator tokenEstimator;
    private final ContextBudget budget;
    private final ToolRegistry toolRegistry;
    private final ObjectMapper objectMapper = new ObjectMapper();

    public ContextManager(TranscriptStore transcriptStore, ContextBuilder contextBuilder, Compactor compactor,
                          TokenEstimator tokenEstimator, ContextBudget budget, ToolRegistry toolRegistry) {
        this.transcriptStore = transcriptStore;
        this.contextBuilder = contextBuilder;
        this.compactor = compactor;
        this.tokenEstimator = tokenEstimator;
        this.budget = budget;
        this.toolRegistry = toolRegistry;
    }

    /**
     * 为一次模型调用准备上下文。
     */
    public PromptBundle prepare(AgentTask task) {
        long appId = task.getAppId();
        RunRuntime runtime = task.getRuntime();
        String runId = runtime == null ? "local" : runtime.runId();
        String systemPrompt = task.getSystemPrompt();
        long fixedTokens = tokenEstimator.estimate(systemPrompt) + estimateTools(task);
        if (task.isSubagent()) {
            // 子代理只看到自己的独立 transcript（不含父对话历史），且不做 autoCompact 以免污染主对话摘要
            List<AgentMessage> subActive = compactor.microCompact(
                    transcriptStore.activeMessagesOfSubagent(appId, task.getSubRunId()));
            return contextBuilder.build(systemPrompt, subActive, estimate(subActive, fixedTokens));
        }
        List<AgentMessage> active = compactor.microCompact(transcriptStore.activeMessages(appId));
        ContextUsage usage = estimate(active, fixedTokens);
        if (usage.exceeds(budget.getAutoCompactRatio())) {
            CompactionOutcome outcome = compactor.autoCompact(
                    appId, runId, active, systemPrompt, usage.ratio(), usage.estimatedInputTokens());
            if (outcome != null) {
                active = compactor.microCompact(transcriptStore.activeMessages(appId));
                usage = estimate(active, fixedTokens);
            }
        }
        return contextBuilder.build(systemPrompt, active, usage);
    }

    private ContextUsage estimate(List<AgentMessage> active, long fixedTokens) {
        long estimated = fixedTokens + tokenEstimator.estimateMessages(active);
        long inputBudget = Math.max(1L, budget.getInputBudget());
        return new ContextUsage(estimated, inputBudget, (double) estimated / inputBudget);
    }

    private long estimateTools(AgentTask task) {
        if (!task.isToolsEnabled()) {
            return 0;
        }
        try {
            var specifications = toolRegistry.specifications(task.effectiveMode());
            if (task.isSubagent()) {
                List<String> allowed = task.getAllowedTools() == null ? List.of() : task.getAllowedTools();
                specifications = specifications.stream().filter(s -> allowed.contains(s.name())).toList();
            }
            return tokenEstimator.estimate(objectMapper.writeValueAsString(specifications));
        } catch (Exception e) {
            log.warn("计算工具规格 token 失败: {}", e.getMessage());
            return 0;
        }
    }
}