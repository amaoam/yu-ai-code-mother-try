package com.zmt.codemother.agent.subagent;

import lombok.AllArgsConstructor;
import lombok.Builder;
import lombok.Data;
import lombok.NoArgsConstructor;

import java.util.List;

/**
 * 子代理输出契约：主 Agent 只拿到最终结论与补丁元信息，看不到子代理上下文。
 */
@Data
@Builder
@NoArgsConstructor
@AllArgsConstructor
public class SubagentResult {

    private String subRunId;

    private String name;

    /**
     * COMPLETED / FAILED / TIMEOUT / BUDGET_EXCEEDED / MAX_TURNS
     */
    private String status;

    private String reason;

    private String summary;

    private List<String> findings;

    private List<PatchInfo> patches;

    private List<SubagentDenial> denials;

    private long durationMs;

    private int toolCalls;

    private long tokensUsed;

    private String transcriptPath;
}
