package com.zmt.codemother.agent.context;

import com.zmt.codemother.agent.PromptLoader;
import com.zmt.codemother.agent.memory.MemoryService;
import com.zmt.codemother.exception.BusinessException;
import com.zmt.codemother.exception.ErrorCode;
import com.zmt.codemother.model.entity.CompactionRecord;
import lombok.extern.slf4j.Slf4j;
import org.springframework.stereotype.Component;

import java.time.LocalDateTime;
import java.util.ArrayList;
import java.util.List;

/**
 * 两级上下文压缩：
 * <ul>
 *   <li>microCompact：把旧轮次里体积较大的工具结果折叠成 result_ref 指针（纯函数，不改写 transcript）</li>
 *   <li>autoCompact：使用率超过阈值时，把较早的轮次压缩成七段结构化摘要并落一条 SUMMARY 消息</li>
 * </ul>
 */
@Slf4j
@Component
public class Compactor {

    public static final String COMPACTION_PROMPT = "prompt/context-compaction-system-prompt.txt";

    /**
     * 摘要输入里单条工具结果的保留上限，避免压缩请求本身过长
     */
    private static final int SUMMARY_TOOL_RESULT_LIMIT = 4000;

    private final TranscriptStore transcriptStore;
    private final TokenEstimator tokenEstimator;
    private final ContextBudget budget;
    private final CompactionRecorder compactionRecorder;
    private final CompactionSummarizer summarizer;
    private final PromptLoader promptLoader;
    private final MemoryService memoryService;

    public Compactor(TranscriptStore transcriptStore, TokenEstimator tokenEstimator, ContextBudget budget,
                     CompactionRecorder compactionRecorder, CompactionSummarizer summarizer, PromptLoader promptLoader,
                     MemoryService memoryService) {
        this.transcriptStore = transcriptStore;
        this.tokenEstimator = tokenEstimator;
        this.budget = budget;
        this.compactionRecorder = compactionRecorder;
        this.summarizer = summarizer;
        this.promptLoader = promptLoader;
        this.memoryService = memoryService;
    }

    /**
     * 微观压缩：保留最近 keepTurns 轮原文，更早轮次中超过 minChars 且有 resultRef 的工具结果折叠为 result_ref。
     */
    public List<AgentMessage> microCompact(List<AgentMessage> active) {
        if (active == null || active.isEmpty()) {
            return active;
        }
        int keepTurns = Math.max(0, budget.getMicroCompactKeepTurns());
        int totalTurns = countUserTurns(active);
        int keepFromTurn = Math.max(0, totalTurns - keepTurns);
        int minChars = budget.getMicroCompactMinChars();
        List<AgentMessage> result = new ArrayList<>(active.size());
        int turnIndex = -1;
        for (AgentMessage message : active) {
            if (message.role() == Role.SUMMARY) {
                result.add(message);
                continue;
            }
            if (message.role() == Role.USER) {
                turnIndex++;
                result.add(message);
                continue;
            }
            if (turnIndex < 0 || turnIndex >= keepFromTurn) {
                result.add(message);
                continue;
            }
            List<ContentBlock> blocks = new ArrayList<>(message.blocks().size());
            boolean changed = false;
            for (ContentBlock block : message.blocks()) {
                if (block instanceof ToolResultBlock r && r.content() != null
                        && r.content().length() >= minChars && r.resultRef() != null) {
                    blocks.add(r.fold(digest(r.content())));
                    changed = true;
                } else {
                    blocks.add(block);
                }
            }
            result.add(changed
                    ? new AgentMessage(message.seq(), message.runId(), message.role(), blocks, message.createdAt())
                    : message);
        }
        return result;
    }

    /**
     * 自动压缩：把较早的轮次压成一条 SUMMARY 消息并追加到 transcript。
     * 无法压缩（轮次不足）时返回 null。
     */
    public CompactionOutcome autoCompact(long appId, String runId, List<AgentMessage> active,
                                         String systemPrompt, double triggerRatio, long tokensBefore) {
        if (active == null || active.isEmpty()) {
            return null;
        }
        List<Integer> userIndexes = new ArrayList<>();
        for (int i = 0; i < active.size(); i++) {
            if (active.get(i).role() == Role.USER) {
                userIndexes.add(i);
            }
        }
        int totalTurns = userIndexes.size();
        if (totalTurns < 2) {
            // 少于两轮没有可压缩的空间，保留原文
            return null;
        }
        int keep = Math.min(Math.max(1, budget.getKeepRecentTurns()), totalTurns - 1);
        int compactTurns = totalTurns - keep;
        if (compactTurns < 1) {
            return null;
        }
        int cut = userIndexes.get(compactTurns);
        if (cut <= 0) {
            return null;
        }
        List<AgentMessage> compacted = active.subList(0, cut);
        List<AgentMessage> kept = active.subList(cut, active.size());
        long fromSeq = firstNonSummarySeq(compacted);
        long toSeq = compacted.get(compacted.size() - 1).seq();
        String prompt = promptLoader.load(COMPACTION_PROMPT);
        String summary = summarizer.summarize(prompt, renderForSummary(compacted));
        if (summary == null || summary.isBlank()) {
            throw new BusinessException(ErrorCode.SYSTEM_ERROR, "上下文压缩失败: 摘要为空");
        }
        String trimmed = summary.trim();
        AgentMessage summaryMessage = transcriptStore.append(appId, runId, Role.SUMMARY,
                List.of(new SummaryBlock(trimmed, fromSeq, toSeq)));
        List<AgentMessage> after = new ArrayList<>();
        after.add(summaryMessage);
        after.addAll(kept);
        long tokensAfter = tokenEstimator.estimate(systemPrompt) + tokenEstimator.estimateMessages(after);
        CompactionRecord record = CompactionRecord.builder()
                .runId(runId)
                .appId(appId)
                .fromSeq(fromSeq)
                .toSeq(toSeq)
                .summarySeq(summaryMessage.seq())
                .summary(trimmed)
                .tokensBefore(tokensBefore)
                .tokensAfter(tokensAfter)
                .triggerRatio(triggerRatio)
                .model("pipeline")
                .createTime(LocalDateTime.now())
                .build();
        compactionRecorder.record(record);
        log.info("上下文自动压缩完成 appId={} runId={} 覆盖 seq[{}, {}] 摘要 seq={} tokens {} -> {}",
                appId, runId, fromSeq, toSeq, summaryMessage.seq(), tokensBefore, tokensAfter);
        // B5：从摘要抽取记忆候选（PENDING，确认后才生效）；抽取失败不影响本次压缩
        try {
            int added = memoryService.extractCandidates(appId, runId, trimmed);
            if (added > 0) {
                log.info("上下文压缩后抽取记忆候选 appId={} runId={} 新增 {} 条", appId, runId, added);
            }
        } catch (Exception e) {
            log.warn("上下文压缩后抽取记忆候选失败 appId={} runId={}：{}", appId, runId, e.getMessage());
        }
        return new CompactionOutcome(summaryMessage, trimmed, fromSeq, toSeq, tokensBefore, tokensAfter);
    }

    private int countUserTurns(List<AgentMessage> messages) {
        int turns = 0;
        for (AgentMessage message : messages) {
            if (message.role() == Role.USER) {
                turns++;
            }
        }
        return turns;
    }

    private long firstNonSummarySeq(List<AgentMessage> messages) {
        for (AgentMessage message : messages) {
            if (message.role() != Role.SUMMARY) {
                return message.seq();
            }
        }
        return messages.get(0).seq();
    }

    /**
     * 折叠摘要：首行 + 字符长度，足够让模型判断是否需要回查 result_ref
     */
    private String digest(String content) {
        int newline = content.indexOf('\n');
        String firstLine = newline >= 0 ? content.substring(0, newline) : content;
        if (firstLine.length() > 200) {
            firstLine = firstLine.substring(0, 200) + "...";
        }
        return firstLine + " (" + content.length() + " chars)";
    }

    private String renderForSummary(List<AgentMessage> messages) {
        StringBuilder sb = new StringBuilder();
        for (AgentMessage message : messages) {
            if (message.role() == Role.SUMMARY) {
                for (ContentBlock block : message.blocks()) {
                    if (block instanceof SummaryBlock s) {
                        sb.append("[已有摘要]\n").append(s.summary()).append("\n\n");
                    }
                }
                continue;
            }
            if (message.role() == Role.USER) {
                sb.append("[用户]\n").append(joinText(message.blocks())).append("\n\n");
            } else if (message.role() == Role.ASSISTANT) {
                sb.append("[助手]\n").append(joinText(message.blocks()));
                for (ContentBlock block : message.blocks()) {
                    if (block instanceof ToolUseBlock u) {
                        sb.append("\n[工具调用] ").append(u.name()).append(" ").append(u.arguments());
                    }
                }
                sb.append("\n\n");
            } else if (message.role() == Role.TOOL) {
                for (ContentBlock block : message.blocks()) {
                    if (block instanceof ToolResultBlock r) {
                        String content = r.content() != null ? r.content() : ("[已折叠 " + r.resultRef() + "]");
                        sb.append("[工具结果 ").append(r.toolName()).append("]\n")
                                .append(truncate(content, SUMMARY_TOOL_RESULT_LIMIT)).append("\n\n");
                    }
                }
            }
        }
        return sb.toString();
    }

    private String joinText(List<ContentBlock> blocks) {
        StringBuilder sb = new StringBuilder();
        for (ContentBlock block : blocks) {
            if (block instanceof TextBlock t && t.text() != null) {
                sb.append(t.text());
            }
        }
        return sb.toString();
    }

    private String truncate(String text, int limit) {
        if (text == null || text.length() <= limit) {
            return text == null ? "" : text;
        }
        return text.substring(0, limit) + "...(已截断)";
    }
}