package com.zmt.codemother.core.delivery;

import lombok.AllArgsConstructor;
import lombok.Builder;
import lombok.Data;
import lombok.NoArgsConstructor;

/**
 * 产物中单个文件的指纹。
 */
@Data
@Builder
@NoArgsConstructor
@AllArgsConstructor
public class ArtifactFile {
    private String path;
    private long size;
    private String sha256;
    private String contentType;
}