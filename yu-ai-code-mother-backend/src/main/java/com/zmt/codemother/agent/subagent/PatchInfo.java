package com.zmt.codemother.agent.subagent;

import lombok.AllArgsConstructor;
import lombok.Builder;
import lombok.Data;
import lombok.NoArgsConstructor;

/**
 * 回传给主 Agent 的补丁元信息（不含文件正文）
 */
@Data
@Builder
@NoArgsConstructor
@AllArgsConstructor
public class PatchInfo {

    private String patchId;

    private String path;

    /**
     * ADDED / MODIFIED / DELETED
     */
    private String type;

    private String baseHash;

    private String newHash;

    private Integer linesAdded;

    private Integer linesRemoved;
}
