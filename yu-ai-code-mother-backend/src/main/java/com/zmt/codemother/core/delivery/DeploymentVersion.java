package com.zmt.codemother.core.delivery;

import lombok.AllArgsConstructor;
import lombok.Builder;
import lombok.Data;
import lombok.NoArgsConstructor;

/**
 * 一个发布版本的清单（落盘到 deployments/<appId>/<version>/manifest.json）。
 */
@Data
@Builder
@NoArgsConstructor
@AllArgsConstructor
public class DeploymentVersion {
    private String version;
    private long appId;
    private String artifactId;
    private String revisionHash;
    private String treeHash;
    private String buildId;
    private String deployKey;
    private int fileCount;
    private long totalBytes;
    private String createdAt;
}