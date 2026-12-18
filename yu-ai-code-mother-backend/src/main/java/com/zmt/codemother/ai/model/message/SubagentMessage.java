package com.zmt.codemother.ai.model.message;

import com.zmt.codemother.agent.subagent.SubagentEvent;
import lombok.Data;
import lombok.EqualsAndHashCode;
import lombok.NoArgsConstructor;

import java.util.List;

/**
 * 子代理生命周期事件消息：SSE 中转发给前端做可折叠展示，不拼进主对话正文
 */
@Data
@EqualsAndHashCode(callSuper = true)
@NoArgsConstructor
public class SubagentMessage extends StreamMessage {

    private String subRunId;
    private String name;
    private String phase;
    private String status;
    private String summary;
    private String detail;
    private List<String> findings;
    private List<String> denials;
    private Long durationMs;
    private Integer toolCount;

    public SubagentMessage(SubagentEvent event) {
        super(StreamMessageTypeEnum.SUBAGENT.getValue());
        this.subRunId = event.getSubRunId();
        this.name = event.getName();
        this.phase = event.getPhase();
        this.status = event.getStatus();
        this.summary = event.getSummary();
        this.detail = event.getDetail();
        this.findings = event.getFindings();
        this.denials = event.getDenials();
        this.durationMs = event.getDurationMs();
        this.toolCount = event.getToolCount();
    }
}