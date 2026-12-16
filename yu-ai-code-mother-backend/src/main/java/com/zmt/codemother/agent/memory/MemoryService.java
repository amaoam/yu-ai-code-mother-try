package com.zmt.codemother.agent.memory;

import cn.hutool.core.util.StrUtil;
import com.zmt.codemother.exception.BusinessException;
import com.zmt.codemother.exception.ErrorCode;
import lombok.extern.slf4j.Slf4j;
import org.springframework.beans.factory.annotation.Value;
import org.springframework.stereotype.Service;

import java.time.LocalDateTime;
import java.util.List;
import java.util.UUID;

/**
 * 记忆服务（B5）：项目记忆 / 用户偏好 的写入、更正、删除、候选确认与提示词渲染。
 * <p>
 * 规则：
 * <ul>
 *   <li>同作用域 + 同分类 + 同主题的新结论覆盖旧结论（旧条目置 SUPERSEDED，保留在 memory.json 与 history 中）；</li>
 *   <li>压缩摘要抽取的候选以 PENDING 落盘，确认后才变为 ACTIVE，拒绝则 REJECTED；</li>
 *   <li>每次变更都重写 MEMORY.md（人读）并追加 memory.history.jsonl；</li>
 *   <li>提示词注入文本由 {@link MemoryRenderer} 现算，只在 Run 开始装配系统提示词时读取一次。</li>
 * </ul>
 */
@Slf4j
@Service
public class MemoryService {

    public static final int DEFAULT_IMPORTANCE = 3;

    private static final int MAX_TOPIC_CHARS = 80;

    private static final int MAX_CONTENT_CHARS = 2000;

    private static final int MAX_CANDIDATES_PER_SUMMARY = 6;

    private final MemoryStore store;

    private final MemoryRenderer renderer;

    private final long maxTokens;

    public MemoryService(MemoryStore store, MemoryRenderer renderer,
                         @Value("${agent.memory.max-tokens:800}") long maxTokens) {
        this.store = store;
        this.renderer = renderer;
        this.maxTokens = maxTokens;
    }

    public long getMaxTokens() {
        return maxTokens;
    }

    // ---------------------------------------------------------------- 写入

    public MemoryEntry writeProject(long appId, MemorySection section, String topic, String content,
                                    int importance, MemorySource source, String sourceRef) {
        return write(MemoryScope.PROJECT, appId, section, topic, content, importance, source, sourceRef);
    }

    public MemoryEntry writeUser(long userId, MemorySection section, String topic, String content,
                                 int importance, MemorySource source, String sourceRef) {
        return write(MemoryScope.USER, userId, section, topic, content, importance, source, sourceRef);
    }

    private synchronized MemoryEntry write(MemoryScope scope, long ownerId, MemorySection section, String topic,
                                           String content, int importance, MemorySource source, String sourceRef) {
        requireOwner(ownerId);
        validateSection(scope, section);
        String cleanTopic = validateTopic(topic);
        String cleanContent = validateContent(content);
        int cleanImportance = validateImportance(importance);
        MemorySource cleanSource = source == null ? MemorySource.USER_EXPLICIT : source;
        MemoryStatus status = cleanSource == MemorySource.COMPACTION_CANDIDATE
                ? MemoryStatus.PENDING : MemoryStatus.ACTIVE;
        List<MemoryEntry> entries = store.load(scope, ownerId);
        LocalDateTime now = LocalDateTime.now();
        String newId = newId();
        if (status == MemoryStatus.ACTIVE) {
            supersedeActive(scope, ownerId, entries, section, cleanTopic, newId, now);
        }
        MemoryEntry entry = MemoryEntry.builder()
                .id(newId)
                .scope(scope)
                .section(section)
                .topic(cleanTopic)
                .content(cleanContent)
                .importance(cleanImportance)
                .source(cleanSource)
                .sourceRef(StrUtil.blankToDefault(sourceRef, sourceRefDefault(cleanSource)))
                .status(status)
                .createdAt(now)
                .updatedAt(now)
                .build();
        entries.add(entry);
        store.save(scope, ownerId, entries);
        appendHistory(scope, ownerId, status == MemoryStatus.PENDING ? "CANDIDATE" : "WRITE", entry, null);
        render(scope, ownerId, entries);
        log.info("记忆{} scope={} ownerId={} id={} section={} topic={} importance={}",
                status == MemoryStatus.PENDING ? "候选" : "写入", scope, ownerId, entry.getId(), section, cleanTopic,
                cleanImportance);
        return entry;
    }

    // ---------------------------------------------------------------- 更正

    /**
     * 更正：以同分类 + 同主题创建一条新的 ACTIVE 结论覆盖旧条目（旧条目置 SUPERSEDED，历史保留）。
     */
    public synchronized MemoryEntry correctProject(long appId, String entryId, String content, Integer importance) {
        return correct(MemoryScope.PROJECT, appId, entryId, content, importance);
    }

    public synchronized MemoryEntry correctUser(long userId, String entryId, String content, Integer importance) {
        return correct(MemoryScope.USER, userId, entryId, content, importance);
    }

    private MemoryEntry correct(MemoryScope scope, long ownerId, String entryId, String content, Integer importance) {
        requireOwner(ownerId);
        List<MemoryEntry> entries = store.load(scope, ownerId);
        MemoryEntry target = requireEntry(entries, entryId);
        if (target.getStatus() == MemoryStatus.PENDING || target.getStatus() == MemoryStatus.REJECTED) {
            throw new BusinessException(ErrorCode.PARAMS_ERROR, "待确认或已拒绝的候选不能更正，请先确认或重新写入");
        }
        if (target.getStatus() == MemoryStatus.DELETED) {
            throw new BusinessException(ErrorCode.PARAMS_ERROR, "已删除的记忆不能更正，请重新写入");
        }
        String cleanContent = validateContent(content);
        int cleanImportance = importance == null ? target.getImportance() : validateImportance(importance);
        LocalDateTime now = LocalDateTime.now();
        String newId = newId();
        supersedeActive(scope, ownerId, entries, target.getSection(), target.getTopic(), newId, now);
        MemoryEntry entry = MemoryEntry.builder()
                .id(newId)
                .scope(scope)
                .section(target.getSection())
                .topic(target.getTopic())
                .content(cleanContent)
                .importance(cleanImportance)
                .source(MemorySource.USER_EXPLICIT)
                .sourceRef("correct:" + target.getId())
                .status(MemoryStatus.ACTIVE)
                .supersedes(target.getId())
                .createdAt(now)
                .updatedAt(now)
                .build();
        entries.add(entry);
        store.save(scope, ownerId, entries);
        appendHistory(scope, ownerId, "CORRECT", entry, "更正自 " + target.getId() + "（原内容：" + target.getContent() + "）");
        render(scope, ownerId, entries);
        log.info("记忆更正 scope={} ownerId={} oldId={} newId={} section={} topic={}", scope, ownerId,
                target.getId(), newId, entry.getSection(), entry.getTopic());
        return entry;
    }

    // ---------------------------------------------------------------- 删除

    public synchronized void deleteProject(long appId, String entryId) {
        delete(MemoryScope.PROJECT, appId, entryId);
    }

    public synchronized void deleteUser(long userId, String entryId) {
        delete(MemoryScope.USER, userId, entryId);
    }

    private void delete(MemoryScope scope, long ownerId, String entryId) {
        requireOwner(ownerId);
        List<MemoryEntry> entries = store.load(scope, ownerId);
        MemoryEntry entry = requireEntry(entries, entryId);
        if (entry.getStatus() == MemoryStatus.DELETED) {
            return;
        }
        MemoryStatus before = entry.getStatus();
        entry.setStatus(MemoryStatus.DELETED);
        entry.setUpdatedAt(LocalDateTime.now());
        store.save(scope, ownerId, entries);
        MemoryHistoryRecord record = historyOf(entry, "DELETE", "删除前状态 " + before);
        store.appendHistory(scope, ownerId, record);
        render(scope, ownerId, entries);
        log.info("记忆删除 scope={} ownerId={} id={} topic={}", scope, ownerId, entry.getId(), entry.getTopic());
    }

    // ---------------------------------------------------------------- 候选确认 / 拒绝

    public synchronized MemoryEntry confirmProject(long appId, String entryId) {
        return confirm(MemoryScope.PROJECT, appId, entryId);
    }

    public synchronized MemoryEntry confirmUser(long userId, String entryId) {
        return confirm(MemoryScope.USER, userId, entryId);
    }

    private MemoryEntry confirm(MemoryScope scope, long ownerId, String entryId) {
        requireOwner(ownerId);
        List<MemoryEntry> entries = store.load(scope, ownerId);
        MemoryEntry entry = requireEntry(entries, entryId);
        if (entry.getStatus() != MemoryStatus.PENDING) {
            throw new BusinessException(ErrorCode.PARAMS_ERROR, "只有待确认候选可以确认");
        }
        LocalDateTime now = LocalDateTime.now();
        supersedeActive(scope, ownerId, entries, entry.getSection(), entry.getTopic(), entry.getId(), now);
        entry.setStatus(MemoryStatus.ACTIVE);
        entry.setUpdatedAt(now);
        entry.setSupersedes(entry.getSupersedes());
        store.save(scope, ownerId, entries);
        appendHistory(scope, ownerId, "CONFIRM", entry, null);
        render(scope, ownerId, entries);
        log.info("记忆候选已确认 scope={} ownerId={} id={} section={} topic={}", scope, ownerId, entry.getId(),
                entry.getSection(), entry.getTopic());
        return entry;
    }

    public synchronized void rejectProject(long appId, String entryId) {
        reject(MemoryScope.PROJECT, appId, entryId);
    }

    public synchronized void rejectUser(long userId, String entryId) {
        reject(MemoryScope.USER, userId, entryId);
    }

    private void reject(MemoryScope scope, long ownerId, String entryId) {
        requireOwner(ownerId);
        List<MemoryEntry> entries = store.load(scope, ownerId);
        MemoryEntry entry = requireEntry(entries, entryId);
        if (entry.getStatus() != MemoryStatus.PENDING) {
            throw new BusinessException(ErrorCode.PARAMS_ERROR, "只有待确认候选可以拒绝");
        }
        entry.setStatus(MemoryStatus.REJECTED);
        entry.setUpdatedAt(LocalDateTime.now());
        store.save(scope, ownerId, entries);
        appendHistory(scope, ownerId, "REJECT", entry, null);
        render(scope, ownerId, entries);
        log.info("记忆候选已拒绝 scope={} ownerId={} id={} topic={}", scope, ownerId, entry.getId(), entry.getTopic());
    }

    // ---------------------------------------------------------------- 查询与渲染

    public synchronized List<MemoryEntry> listProject(long appId) {
        return store.load(MemoryScope.PROJECT, appId);
    }

    public synchronized List<MemoryEntry> listUser(long userId) {
        return store.load(MemoryScope.USER, userId);
    }

    public synchronized List<MemoryHistoryRecord> projectHistory(long appId) {
        return store.history(MemoryScope.PROJECT, appId);
    }

    public synchronized List<MemoryHistoryRecord> userHistory(long userId) {
        return store.history(MemoryScope.USER, userId);
    }

    /**
     * 项目记忆注入文本（只含 ACTIVE，受 agent.memory.max-tokens 限制）
     */
    public synchronized String projectMemoryText(long appId) {
        if (appId <= 0) {
            return MemoryRenderer.EMPTY;
        }
        return renderer.renderForPrompt(store.load(MemoryScope.PROJECT, appId), maxTokens);
    }

    /**
     * 用户偏好注入文本（只含 ACTIVE，受 agent.memory.max-tokens 限制）
     */
    public synchronized String userMemoryText(long userId) {
        if (userId <= 0) {
            return MemoryRenderer.EMPTY;
        }
        return renderer.renderForPrompt(store.load(MemoryScope.USER, userId), maxTokens);
    }

    // ---------------------------------------------------------------- 压缩摘要候选

    /**
     * 从压缩摘要抽取「硬性约束」「技术栈与工程约定」两类候选，以 PENDING 写入项目记忆，返回新增条数。
     */
    public synchronized int extractCandidates(long appId, String runId, String summary) {
        if (appId <= 0 || StrUtil.isBlank(summary)) {
            return 0;
        }
        List<MemoryCandidateParser.Candidate> candidates = MemoryCandidateParser.parse(summary);
        if (candidates.isEmpty()) {
            return 0;
        }
        List<MemoryEntry> entries = store.load(MemoryScope.PROJECT, appId);
        LocalDateTime now = LocalDateTime.now();
        int added = 0;
        for (MemoryCandidateParser.Candidate candidate : candidates) {
            if (added >= MAX_CANDIDATES_PER_SUMMARY) {
                break;
            }
            boolean exists = entries.stream().anyMatch(e -> (e.getStatus() == MemoryStatus.PENDING
                    || e.getStatus() == MemoryStatus.ACTIVE)
                    && e.getSection() == candidate.section()
                    && e.getTopic().equalsIgnoreCase(candidate.topic())
                    && e.getContent().equals(candidate.content()));
            if (exists) {
                continue;
            }
            MemoryEntry entry = MemoryEntry.builder()
                    .id(newId())
                    .scope(MemoryScope.PROJECT)
                    .section(candidate.section())
                    .topic(candidate.topic())
                    .content(candidate.content())
                    .importance(candidate.importance())
                    .source(MemorySource.COMPACTION_CANDIDATE)
                    .sourceRef("compaction:" + StrUtil.nullToEmpty(runId))
                    .status(MemoryStatus.PENDING)
                    .createdAt(now)
                    .updatedAt(now)
                    .build();
            entries.add(entry);
            appendHistory(MemoryScope.PROJECT, appId, "CANDIDATE", entry, null);
            added++;
        }
        if (added > 0) {
            store.save(MemoryScope.PROJECT, appId, entries);
            render(MemoryScope.PROJECT, appId, entries);
            log.info("记忆候选已抽取 appId={} runId={} added={}", appId, runId, added);
        }
        return added;
    }

    // ---------------------------------------------------------------- 内部工具

    private void supersedeActive(MemoryScope scope, long ownerId, List<MemoryEntry> entries, MemorySection section,
                                 String topic, String newId, LocalDateTime now) {
        for (MemoryEntry existing : entries) {
            if (existing.getStatus() == MemoryStatus.ACTIVE
                    && existing.getSection() == section
                    && existing.getTopic().equalsIgnoreCase(topic)) {
                existing.setStatus(MemoryStatus.SUPERSEDED);
                existing.setSupersededBy(newId);
                existing.setUpdatedAt(now);
                appendHistory(scope, ownerId, "SUPERSEDE", existing, "被 " + newId + " 覆盖");
            }
        }
    }

    private void appendHistory(MemoryScope scope, long ownerId, String action, MemoryEntry entry, String note) {
        store.appendHistory(scope, ownerId, historyOf(entry, action, note));
    }

    private static MemoryHistoryRecord historyOf(MemoryEntry entry, String action, String note) {
        return MemoryHistoryRecord.builder()
                .action(action)
                .entryId(entry.getId())
                .scope(entry.getScope())
                .section(entry.getSection())
                .topic(entry.getTopic())
                .content(entry.getContent())
                .importance(entry.getImportance())
                .source(entry.getSource())
                .sourceRef(entry.getSourceRef())
                .status(entry.getStatus())
                .note(note)
                .timestamp(LocalDateTime.now())
                .build();
    }

    private void render(MemoryScope scope, long ownerId, List<MemoryEntry> entries) {
        store.writeMarkdown(scope, ownerId, renderer.renderMarkdown(scope, ownerId, entries));
    }

    private static MemoryEntry requireEntry(List<MemoryEntry> entries, String entryId) {
        if (StrUtil.isBlank(entryId)) {
            throw new BusinessException(ErrorCode.PARAMS_ERROR, "记忆条目 ID 不能为空");
        }
        return entries.stream().filter(e -> entryId.equals(e.getId())).findFirst()
                .orElseThrow(() -> new BusinessException(ErrorCode.NOT_FOUND_ERROR, "记忆条目不存在: " + entryId));
    }

    private static void requireOwner(long ownerId) {
        if (ownerId <= 0) {
            throw new BusinessException(ErrorCode.PARAMS_ERROR, "归属 ID 错误");
        }
    }

    private static void validateSection(MemoryScope scope, MemorySection section) {
        if (section == null) {
            throw new BusinessException(ErrorCode.PARAMS_ERROR, "记忆分类不能为空");
        }
        if (section.getScope() != scope) {
            throw new BusinessException(ErrorCode.PARAMS_ERROR, scope == MemoryScope.USER
                    ? "用户记忆只支持用户偏好(preference)分类"
                    : "分类 " + section.getCode() + " 不属于项目记忆");
        }
    }

    private static String validateTopic(String topic) {
        String clean = StrUtil.trimToEmpty(topic);
        if (clean.isEmpty()) {
            throw new BusinessException(ErrorCode.PARAMS_ERROR, "记忆主题不能为空");
        }
        if (clean.length() > MAX_TOPIC_CHARS) {
            throw new BusinessException(ErrorCode.PARAMS_ERROR, "记忆主题不能超过 " + MAX_TOPIC_CHARS + " 字");
        }
        return clean;
    }

    private static String validateContent(String content) {
        String clean = StrUtil.trimToEmpty(content);
        if (clean.isEmpty()) {
            throw new BusinessException(ErrorCode.PARAMS_ERROR, "记忆内容不能为空");
        }
        if (clean.length() > MAX_CONTENT_CHARS) {
            throw new BusinessException(ErrorCode.PARAMS_ERROR, "记忆内容不能超过 " + MAX_CONTENT_CHARS + " 字");
        }
        return clean;
    }

    private static int validateImportance(int importance) {
        if (importance < 1 || importance > 5) {
            throw new BusinessException(ErrorCode.PARAMS_ERROR, "记忆重要度必须在 1-5 之间");
        }
        return importance;
    }

    private static String sourceRefDefault(MemorySource source) {
        return source == MemorySource.COMPACTION_CANDIDATE ? "compaction" : "manual";
    }

    private static String newId() {
        return "mem_" + UUID.randomUUID().toString().replace("-", "").substring(0, 16);
    }
}
