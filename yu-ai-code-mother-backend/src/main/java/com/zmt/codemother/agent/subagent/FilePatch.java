package com.zmt.codemother.agent.subagent;

import lombok.AllArgsConstructor;
import lombok.Builder;
import lombok.Data;
import lombok.NoArgsConstructor;

/**
 * 子代理在隔离副本中产生的文件改动，待主 Agent 通过 applyPatch 合并。
 */
@Data
@Builder
@NoArgsConstructor
@AllArgsConstructor
public class FilePatch {

    private String patchId;

    private long appId;

    private String path;

    /**
     * ADDED / MODIFIED / DELETED
     */
    private String type;

    /**
     * 基线文件 sha256；新增文件时为 null
     */
    private String baseHash;

    /**
     * 修改后文件 sha256；删除文件时为 null
     */
    private String newHash;

    private String baseContent;

    private String newContent;

    private int linesAdded;

    private int linesRemoved;
}
