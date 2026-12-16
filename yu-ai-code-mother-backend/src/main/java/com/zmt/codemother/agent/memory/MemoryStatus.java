package com.zmt.codemother.agent.memory;

/**
 * 记忆条目状态机：
 * PENDING（候选，待确认）→ ACTIVE（生效）或 REJECTED（拒绝）；
 * ACTIVE → SUPERSEDED（被同主题新结论覆盖）或 DELETED（删除）。
 * 任何状态流转都会把旧条目的快照追加到 memory.history.jsonl，不物理删除。
 */
public enum MemoryStatus {
    ACTIVE,
    PENDING,
    SUPERSEDED,
    DELETED,
    REJECTED
}
