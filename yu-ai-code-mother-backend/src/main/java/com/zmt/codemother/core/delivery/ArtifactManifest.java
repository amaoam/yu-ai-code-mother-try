package com.zmt.codemother.core.delivery;

import lombok.AllArgsConstructor;
import lombok.Builder;
import lombok.Data;
import lombok.NoArgsConstructor;

import java.util.ArrayList;
import java.util.List;

/**
 * 不可变产物清单：绑定来源 revisionHash，并记录整棵文件树的 treeHash。
 */
@Data
@Builder
@NoArgsConstructor
@AllArgsConstructor
public class ArtifactManifest {
    private String artifactId;
    private long appId;
    private String buildId;
    private String revisionHash;
    private String treeHash;
    private int fileCount;
    private long totalBytes;
    private String createdAt;
    @Builder.Default
    private List<ArtifactFile> files = new ArrayList<>();
}