package com.zmt.codemother.agent.memory;

import cn.hutool.core.util.StrUtil;
import cn.hutool.json.JSONUtil;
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

/**
 * 记忆文件存储：
 * <ul>
 *   <li>项目记忆：<metaBase>/<appId>/{memory.json, MEMORY.md, memory.history.jsonl}</li>
 *   <li>用户记忆：<metaBase>/users/<userId>/{memory.json, MEMORY.md, memory.history.jsonl}</li>
 * </ul>
 * 都位于内部根（不在项目根内），不会被静态资源路由或 ZIP 下载带出。
 */
@Slf4j
@Component
public class MemoryStore {

    public static final String STATE_FILE = "memory.json";

    public static final String HISTORY_FILE = "memory.history.jsonl";

    public static final String MARKDOWN_FILE = "MEMORY.md";

    private final WorkspaceRoot workspaceRoot;

    public MemoryStore(WorkspaceRoot workspaceRoot) {
        this.workspaceRoot = workspaceRoot;
    }

    public synchronized Path dir(MemoryScope scope, long ownerId) {
        try {
            Path dir = scope == MemoryScope.PROJECT
                    ? workspaceRoot.ensureMetaDir(ownerId)
                    : workspaceRoot.ensureUserMetaDir(ownerId);
            return dir;
        } catch (IOException e) {
            throw new BusinessException(ErrorCode.SYSTEM_ERROR, "记忆目录创建失败: " + e.getMessage());
        }
    }

    public synchronized List<MemoryEntry> load(MemoryScope scope, long ownerId) {
        Path file = dir(scope, ownerId).resolve(STATE_FILE);
        if (!Files.exists(file)) {
            return new ArrayList<>();
        }
        try {
            String json = Files.readString(file, StandardCharsets.UTF_8);
            if (StrUtil.isBlank(json)) {
                return new ArrayList<>();
            }
            return new ArrayList<>(JSONUtil.toList(json, MemoryEntry.class));
        } catch (IOException e) {
            throw new BusinessException(ErrorCode.SYSTEM_ERROR, "记忆状态读取失败: " + e.getMessage());
        }
    }

    public synchronized void save(MemoryScope scope, long ownerId, List<MemoryEntry> entries) {
        Path file = dir(scope, ownerId).resolve(STATE_FILE);
        try {
            Files.writeString(file, JSONUtil.toJsonPrettyStr(entries), StandardCharsets.UTF_8);
        } catch (IOException e) {
            throw new BusinessException(ErrorCode.SYSTEM_ERROR, "记忆状态写入失败: " + e.getMessage());
        }
    }

    public synchronized void appendHistory(MemoryScope scope, long ownerId, MemoryHistoryRecord record) {
        Path file = dir(scope, ownerId).resolve(HISTORY_FILE);
        try {
            Files.writeString(file, JSONUtil.toJsonStr(record) + "\n", StandardCharsets.UTF_8,
                    StandardOpenOption.CREATE, StandardOpenOption.APPEND);
        } catch (IOException e) {
            throw new BusinessException(ErrorCode.SYSTEM_ERROR, "记忆历史写入失败: " + e.getMessage());
        }
    }

    public synchronized List<MemoryHistoryRecord> history(MemoryScope scope, long ownerId) {
        Path file = dir(scope, ownerId).resolve(HISTORY_FILE);
        if (!Files.exists(file)) {
            return new ArrayList<>();
        }
        List<MemoryHistoryRecord> records = new ArrayList<>();
        try {
            for (String line : Files.readAllLines(file, StandardCharsets.UTF_8)) {
                if (!StrUtil.isBlank(line)) {
                    records.add(JSONUtil.toBean(line, MemoryHistoryRecord.class));
                }
            }
        } catch (IOException e) {
            throw new BusinessException(ErrorCode.SYSTEM_ERROR, "记忆历史读取失败: " + e.getMessage());
        }
        return records;
    }

    /**
     * 写人读快照 MEMORY.md（只用于人看，提示词注入走由 memory.json 现算的渲染器）
     */
    public synchronized void writeMarkdown(MemoryScope scope, long ownerId, String markdown) {
        Path file = dir(scope, ownerId).resolve(MARKDOWN_FILE);
        try {
            Files.writeString(file, markdown, StandardCharsets.UTF_8);
        } catch (IOException e) {
            throw new BusinessException(ErrorCode.SYSTEM_ERROR, "记忆快照写入失败: " + e.getMessage());
        }
    }
}
