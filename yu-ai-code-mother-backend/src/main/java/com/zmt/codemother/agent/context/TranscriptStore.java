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
 * 对话记录存储：每个应用一份 append-only 的 transcript.jsonl，落在 <base>/.meta/<appId>/ 下。
 * 进程重启后从文件恢复；摘要消息（SUMMARY）表示之前的对话已被压缩覆盖。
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
    private final Map<Long, AppTranscript> cache = new ConcurrentHashMap<>();

    public TranscriptStore(WorkspaceRoot workspaceRoot) {
        this.workspaceRoot = workspaceRoot;
    }

    /**
     * 追加一条消息并落盘，返回带 seq 的完整消息
     */
    public AgentMessage append(long appId, String runId, Role role, List<ContentBlock> blocks) {
        AppTranscript transcript = cache.computeIfAbsent(appId, this::loadTranscript);
        synchronized (transcript) {
            long seq = transcript.nextSeq;
            AgentMessage message = new AgentMessage(seq, runId, role, blocks, System.currentTimeMillis());
            try {
                Path file = transcriptFile(appId);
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

    /**
     * 当前活跃上下文：最新一条摘要 + 摘要未覆盖的所有消息。
     * <p>
     * 摘要消息是压缩时追加在 transcript 末尾的，它的 seq 大于被保留的原文轮次，
     * 所以判断覆盖范围要用 SummaryBlock 的 toSeq（被压缩区间末尾），不能用摘要自身的 seq。
     */
    public List<AgentMessage> activeMessages(long appId) {
        List<AgentMessage> all = allMessages(appId);
        AgentMessage latestSummary = null;
        for (AgentMessage message : all) {
            if (message.role() == Role.SUMMARY) {
                latestSummary = message;
            }
        }
        if (latestSummary == null) {
            return List.copyOf(all);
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

    /**
     * 摘要覆盖到的 seq；没有 SummaryBlock 时退回摘要自身的 seq
     */
    private long coveredUntil(AgentMessage summary) {
        long covered = summary.seq();
        for (ContentBlock block : summary.blocks()) {
            if (block instanceof SummaryBlock s) {
                covered = s.toSeq();
            }
        }
        return covered;
    }

    /**
     * 返回全部消息快照（含历史摘要）
     */
    public List<AgentMessage> allMessages(long appId) {
        AppTranscript transcript = cache.computeIfAbsent(appId, this::loadTranscript);
        synchronized (transcript) {
            return List.copyOf(transcript.messages);
        }
    }

    public long lastSeq(long appId) {
        AppTranscript transcript = cache.computeIfAbsent(appId, this::loadTranscript);
        synchronized (transcript) {
            return transcript.nextSeq - 1;
        }
    }

    private Path transcriptFile(long appId) {
        return workspaceRoot.metaDir(appId).resolve(TRANSCRIPT_FILE);
    }

    private AppTranscript loadTranscript(long appId) {
        AppTranscript transcript = new AppTranscript();
        Path file = transcriptFile(appId);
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
                    // 崩溃时可能留下半行，跳过坏行继续恢复后续消息
                    log.warn("跳过无法解析的对话记录行, appId={}: {}", appId, e.getMessage());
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