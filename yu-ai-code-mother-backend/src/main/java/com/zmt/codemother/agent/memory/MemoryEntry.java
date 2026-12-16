package com.zmt.codemother.agent.memory;

import lombok.AllArgsConstructor;
import lombok.Builder;
import lombok.Data;
import lombok.NoArgsConstructor;

import java.time.LocalDateTime;

/**
 * 一条记忆。机器状态以 JSON 存放在 <metaBase>/<ownerId>/memory.json（项目记忆）
 * 或 <metaBase>/users/<userId>/memory.json（用户记忆）。
 */
@Data
@Builder
@NoArgsConstructor
@AllArgsConstructor
public class MemoryEntry {

    private String id;

    private MemoryScope scope;

    private MemorySection section;

    /**
     * 主题：同作用域 + 同分类 + 同主题的新结论会覆盖旧结论
     */
    private String topic;

    private String content;

    /**
     * 重要度 1-5，越大越优先保留在 token 预算内，默认 3
     */
    private int importance;

    private MemorySource source;

    /**
     * 来源引用：如 compaction:<runId>、tool:memory、correct:<oldId>
     */
    private String sourceRef;

    private MemoryStatus status;

    /**
     * 本条覆盖的旧条目 id
     */
    private String supersedes;

    /**
     * 覆盖本条的条目 id
     */
    private String supersededBy;

    private LocalDateTime createdAt;

    private LocalDateTime updatedAt;
}
