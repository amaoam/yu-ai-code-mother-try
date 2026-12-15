package com.zmt.codemother.agent.context;

import java.util.List;

/**
 * 持久化到 transcript 的一条结构化消息，seq 由 TranscriptStore 单调分配。
 */
public record AgentMessage(long seq, String runId, Role role, List<ContentBlock> blocks, long createdAt) {

    public AgentMessage {
        blocks = blocks == null ? List.of() : List.copyOf(blocks);
    }

    /**
     * 尚未落盘的草稿消息，用于测试或组装
     */
    public static AgentMessage draft(String runId, Role role, List<ContentBlock> blocks) {
        return new AgentMessage(0L, runId, role, blocks, System.currentTimeMillis());
    }
}