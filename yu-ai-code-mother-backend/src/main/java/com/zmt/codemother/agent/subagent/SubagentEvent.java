package com.zmt.codemother.agent.subagent;

import lombok.AllArgsConstructor;
import lombok.Builder;
import lombok.Data;
import lombok.NoArgsConstructor;

import java.util.List;

/**
 * 子代理过程事件，经 SSE 推给前端做可折叠展示，不进入主对话正文。
 */
@Data
@Builder
@NoArgsConstructor
@AllArgsConstructor
public class SubagentEvent {

    private String subRunId;

    private String name;

    /**
     * 事件阶段：started / tool / finished
     */
    private String phase;

    /**
     * 运行状态：RUNNING / COMPLETED / FAILED / TIMEOUT / BUDGET_EXCEEDED / MAX_TURNS
     */
    private String status;

    private String summary;

    private String detail;

    private List<String> findings;

    private List<String> denials;

    private Long durationMs;

    private Integer toolCount;
}
