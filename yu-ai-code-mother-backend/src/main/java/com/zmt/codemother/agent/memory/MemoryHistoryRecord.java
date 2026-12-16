package com.zmt.codemother.agent.memory;

import lombok.AllArgsConstructor;
import lombok.Builder;
import lombok.Data;
import lombok.NoArgsConstructor;

import java.time.LocalDateTime;

/**
 * 记忆变更历史（追加写到 memory.history.jsonl，只追加不修改）。
 */
@Data
@Builder
@NoArgsConstructor
@AllArgsConstructor
public class MemoryHistoryRecord {

    /**
     * WRITE / CANDIDATE / SUPERSEDE / CORRECT / DELETE / CONFIRM / REJECT
     */
    private String action;

    private String entryId;

    private MemoryScope scope;

    private MemorySection section;

    private String topic;

    private String content;

    private int importance;

    private MemorySource source;

    private String sourceRef;

    /**
     * 该次变更发生后条目的状态
     */
    private MemoryStatus status;

    private String note;

    private LocalDateTime timestamp;
}
