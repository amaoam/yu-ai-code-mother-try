package com.zmt.codemother.model.entity;

import com.mybatisflex.annotation.Column;
import com.mybatisflex.annotation.Id;
import com.mybatisflex.annotation.KeyType;
import com.mybatisflex.annotation.Table;
import com.mybatisflex.core.keygen.KeyGenerators;
import lombok.AllArgsConstructor;
import lombok.Builder;
import lombok.Data;
import lombok.NoArgsConstructor;

import java.io.Serial;
import java.io.Serializable;
import java.time.LocalDateTime;

/**
 * Agent 运行记录，一次对话生成对应一行。
 */
@Data
@Builder
@NoArgsConstructor
@AllArgsConstructor
@Table("agent_run")
public class AgentRun implements Serializable {

    @Serial
    private static final long serialVersionUID = 1L;

    @Id(keyType = KeyType.Generator, value = KeyGenerators.snowFlakeId)
    private Long id;

    /**
     * 运行 ID（对客户端暴露）
     */
    @Column("runId")
    private String runId;

    @Column("appId")
    private Long appId;

    @Column("userId")
    private Long userId;

    @Column("codeGenType")
    private String codeGenType;

    /**
     * 工作模式 REACT / PLAN
     */
    @Column("mode")
    private String mode;

    /**
     * 系统提示词组合版本 hash（B3）
     */
    @Column("promptVersion")
    private String promptVersion;

    /**
     * 运行状态 RUNNING/COMPLETED/FAILED/CANCELLED/WAITING_APPROVAL
     */
    private String status;

    /**
     * 已发出的最后一个事件序号
     */
    @Column("lastSeq")
    private Integer lastSeq;

    @Column("errorMessage")
    private String errorMessage;

    @Column("startTime")
    private LocalDateTime startTime;

    @Column("endTime")
    private LocalDateTime endTime;

    @Column("createTime")
    private LocalDateTime createTime;

    @Column("updateTime")
    private LocalDateTime updateTime;
}
