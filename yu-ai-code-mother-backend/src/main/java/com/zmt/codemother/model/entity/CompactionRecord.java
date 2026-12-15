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
 * 一次上下文自动压缩的记录。
 */
@Data
@Builder
@NoArgsConstructor
@AllArgsConstructor
@Table("compaction_record")
public class CompactionRecord implements Serializable {

    @Serial
    private static final long serialVersionUID = 1L;

    @Id(keyType = KeyType.Generator, value = KeyGenerators.snowFlakeId)
    private Long id;

    @Column("runId")
    private String runId;

    @Column("appId")
    private Long appId;

    @Column("fromSeq")
    private Long fromSeq;

    @Column("toSeq")
    private Long toSeq;

    @Column("summarySeq")
    private Long summarySeq;

    private String summary;

    @Column("tokensBefore")
    private Long tokensBefore;

    @Column("tokensAfter")
    private Long tokensAfter;

    @Column("triggerRatio")
    private Double triggerRatio;

    private String model;

    @Column("createTime")
    private LocalDateTime createTime;
}