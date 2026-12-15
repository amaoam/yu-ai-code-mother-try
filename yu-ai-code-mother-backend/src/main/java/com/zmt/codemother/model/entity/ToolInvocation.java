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
 * 单次工具调用记录。
 */
@Data
@Builder
@NoArgsConstructor
@AllArgsConstructor
@Table("tool_invocation")
public class ToolInvocation implements Serializable {

    @Serial
    private static final long serialVersionUID = 1L;

    @Id(keyType = KeyType.Generator, value = KeyGenerators.snowFlakeId)
    private Long id;

    @Column("runId")
    private String runId;

    @Column("appId")
    private Long appId;

    /**
     * 本次运行内的第几次工具调用
     */
    private Integer seq;

    @Column("toolCallId")
    private String toolCallId;

    @Column("toolName")
    private String toolName;

    private String arguments;

    private String result;

    /**
     * 执行结果 SUCCESS/FAILED
     */
    private String status;

    @Column("durationMs")
    private Long durationMs;

    @Column("startTime")
    private LocalDateTime startTime;

    @Column("endTime")
    private LocalDateTime endTime;

    @Column("createTime")
    private LocalDateTime createTime;
}
