package com.zmt.codemother.agent.plan;

import lombok.AllArgsConstructor;
import lombok.Builder;
import lombok.Data;
import lombok.NoArgsConstructor;

import java.time.LocalDateTime;

/**
 * 一份计划：落盘在 <metaBase>/<appId>/plan-<planId>.json。
 */
@Data
@Builder
@NoArgsConstructor
@AllArgsConstructor
public class PlanRecord {

    /**
     * 计划 ID（等于提交计划的 runId）
     */
    private String planId;

    private String runId;

    private Long appId;

    /**
     * 计划全文（Markdown）
     */
    private String plan;

    /**
     * PENDING / APPROVED / REJECTED
     */
    private String status;

    private LocalDateTime createTime;

    private LocalDateTime decidedAt;
}
