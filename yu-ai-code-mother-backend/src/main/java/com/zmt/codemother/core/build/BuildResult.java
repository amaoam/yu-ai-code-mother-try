package com.zmt.codemother.core.build;

import lombok.AllArgsConstructor;
import lombok.Builder;
import lombok.Data;
import lombok.NoArgsConstructor;

/**
 * 一次构建的结果记录（落盘到 builds/<appId>/<buildId>/record.json）。
 */
@Data
@Builder
@NoArgsConstructor
@AllArgsConstructor
public class BuildResult {

    public static final String STATUS_SUCCESS = "SUCCESS";
    public static final String STATUS_FAILED = "FAILED";

    private String buildId;
    private long appId;
    private String status;
    private String reason;
    private Long workerPid;
    private Integer exitCode;
    private long durationMs;
    private String revisionHash;
    private String buildDir;
    private String distDir;
    private String logPath;
    private String builtAt;

    public boolean success() {
        return STATUS_SUCCESS.equals(status);
    }
}