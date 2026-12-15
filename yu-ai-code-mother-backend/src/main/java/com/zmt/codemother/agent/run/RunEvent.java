package com.zmt.codemother.agent.run;

/**
 * 一条运行事件。seq 在单次运行内严格递增，作为 SSE 的 id 供客户端断线续传。
 */
public record RunEvent(String runId, long seq, String type, String payload) {
}
