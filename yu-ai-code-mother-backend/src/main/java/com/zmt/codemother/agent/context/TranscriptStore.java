package com.zmt.codemother.agent.context;

import com.fasterxml.jackson.databind.ObjectMapper;
import com.zmt.codemother.exception.BusinessException;
import com.zmt.codemother.exception.ErrorCode;
import com.zmt.codemother.workspace.WorkspaceRoot;
import lombok.extern.slf4j.Slf4j;
import org.springframework.stereotype.Component;

import java.io.IOException;
import java.nio.charset.StandardCharsets;
import java.nio.file.Files;
import java.nio.file.Path;
import java.nio.file.StandardOpenOption;
import java.util.ArrayList;
import java.util.List;
import java.util.Map;
import java.util.concurrent.ConcurrentHashMap;

/**
 * 对话记录存储：主运行每个应用一份 transcript.jsonl；子代理每次运行一份独立 transcript.jsonl，
 * 均落在 <base>/.meta/<appId>/ 下。进程重启后从文件恢复；摘要消息（SUMMARY）表示之前的对话已被压缩覆盖。
 */
@Slf4j
@Component
public class TranscriptStore {

    private static final String TRANSCRIPT_FILE = "transcript.jsonl";

    private final WorkspaceRoot workspaceRoot;
    /**
     * 单独构造 ObjectMapper，避免全局 Long→String 序列化干扰 seq 的数值读写
     */
    private final ObjectMapper mapper = new ObjectMapper();
    /**
     * key 为 app:<appId> 或 sub:<appId>:<subRunId>，子代理 transcript 与主对话物理隔离
     */
    private final Map<String, AppTranscript> cache = new ConcurrentHashMap<>();

    public TranscriptStore(WorkspaceRoot workspaceRoot) {
        this.workspaceRoot = workspaceRoot;
    }

    public AgentMessage append(long appId, String runId, Role role, List<ContentBlock> blocks) {
        String key = appKey(appId);
        AppTranscript transcript = cache.computeIfAbsent(key, k -> loadTranscript(key, transcriptFile(appId), appId, null));
        return appendTo(transcript, () -> transcriptFile(appId), appId, null, runId, role, blocks);
    }

    /**
     * 子代理独立 transcript：runId 固定为 subRunId，不写入主对话的 transcript.jsonl
     */
    public AgentMessage appendSubagent(long appId, String subRunId, Role role, List<ContentBlock> blocks) {
        String key = subKey(appId, subRunId);
        AppTranscript transcript = cache.computeIfAbsent(key,
                k -> loadTranscript(key, workspaceRoot.subagentTranscriptFile(appId, subRunId), appId, subRunId));
        return appendTo(transcript, () -> workspaceRoot.subagentTranscriptFile(appId, subRunId),
                appId, subRunId, subRunId, role, blocks);
    }

    private AgentMessage appendTo(AppTranscript transcript, java.util.function.Supplier<Path> fileSupplier,
                                  long appId, String subRunId, String runId, Role role, List<ContentBlock> blocks) {
        synchronized (transcript) {
            long seq = transcript.nextSeq;
            AgentMessage message = new AgentMessage(seq, runId, role, blocks, System.currentTimeMillis());
            try {
                Path file = fileSupplier.get();
                Files.createDirectories(file.getParent());
                String line = mapper.writeValueAsString(message) + "\n";
                Files.writeString(file, line, StandardCharsets.UTF_8,
                        StandardOpenOption.CREATE, StandardOpenOption.APPEND);
            } catch (IOException e) {
                throw new BusinessException(ErrorCode.SYSTEM_ERROR, "写入对话记录失败: " + e.getMessage());
            }
            transcript.messages.add(message);
            transcript.nextSeq = seq + 1;
            return message;
        }
    }

    public List<AgentMessage> activeMessages(long appId) {
        return activeOf(cache.computeIfAbsent(appKey(appId),
                k -> loadTranscript(k, transcriptFile(appId), appId, null)));
    }

    public List<AgentMessage> activeMessagesOfSubagent(long appId, String subRunId) {
        return activeOf(cache.computeIfAbsent(subKey(appId, subRunId),
                k -> loadTranscript(k, workspaceRoot.subagentTranscriptFile(appId, subRunId), appId, subRunId)));
    }

    /**
     * 当前活跃上下文：最新一条摘要 + 摘要未覆盖的所有消息。
     * <p>
     * 摘要消息是压缩时追加在 transcript 末尾的，它的 seq 大于被保留的原文轮次，
     * 所以判断覆盖范围要用 SummaryBlock 的 toSeq（被压缩区间末尾），不能用摘要自身的 seq。
     */
    private List<AgentMessage> activeOf(AppTranscript transcript) {
        List<AgentMessage> all;
        synchronized (transcript) {
            all = List.copyOf(transcript.messages);
        }
        AgentMessage latestSummary = null;
        for (AgentMessage message : all) {
            if (message.role() == Role.SUMMARY) {
                latestSummary = message;
            }
        }
        if (latestSummary == null) {
            return all;
        }
        List<AgentMessage> active = new ArrayList<>();
        active.add(latestSummary);
        long coveredUntil = coveredUntil(latestSummary);
        for (AgentMessage message : all) {
            if (message.role() != Role.SUMMARY && message.seq() > coveredUntil) {
                active.add(message);
            }
        }
        return active;
    }

    private long coveredUntil(AgentMessage summary) {
        long covered = summary.seq();
        for (ContentBlock block : summary.blocks()) {
            if (block instanceof SummaryBlock s) {
                covered = s.toSeq();
            }
        }
        return covered;
    }

    public List<AgentMessage> allMessages(long appId) {
        return allOf(cache.computeIfAbsent(appKey(appId),
                k -> loadTranscript(k, transcriptFile(appId), appId, null)));
    }

    public List<AgentMessage> allSubagentMessages(long appId, String subRunId) {
        return allOf(cache.computeIfAbsent(subKey(appId, subRunId),
                k -> loadTranscript(k, workspaceRoot.subagentTranscriptFile(appId, subRunId), appId, subRunId)));
    }

    private List<AgentMessage> allOf(AppTranscript transcript) {
        synchronized (transcript) {
            return List.copyOf(transcript.messages);
        }
    }

    public long lastSeq(long appId) {
        AppTranscript transcript = cache.computeIfAbsent(appKey(appId),
                k -> loadTranscript(k, transcriptFile(appId), appId, null));
        synchronized (transcript) {
            return transcript.nextSeq - 1;
        }
    }

    private Path transcriptFile(long appId) {
        return workspaceRoot.metaDir(appId).resolve(TRANSCRIPT_FILE);
    }

    private static String appKey(long appId) {
        return "app:" + appId;
    }

    private static String subKey(long appId, String subRunId) {
        return "sub:" + appId + ":" + subRunId;
    }

    private AppTranscript loadTranscript(String key, Path file, long appId, String subRunId) {
        AppTranscript transcript = new AppTranscript();
        if (!Files.exists(file)) {
            return transcript;
        }
        try {
            List<String> lines = Files.readAllLines(file, StandardCharsets.UTF_8);
            for (String line : lines) {
                if (line == null || line.isBlank()) {
                    continue;
                }
                try {
                    AgentMessage message = mapper.readValue(line, AgentMessage.class);
                    transcript.messages.add(message);
                    transcript.nextSeq = Math.max(transcript.nextSeq, message.seq() + 1);
                } catch (Exception e) {
                    log.warn("跳过无法解析的对话记录行, key={}: {}", key, e.getMessage());
                }
            }
        } catch (IOException e) {
            throw new BusinessException(ErrorCode.SYSTEM_ERROR, "读取对话记录失败: " + e.getMessage());
        }
        return transcript;
    }

    private static final class AppTranscript {
        private final List<AgentMessage> messages = new ArrayList<>();
        private long nextSeq = 0;
    }
}