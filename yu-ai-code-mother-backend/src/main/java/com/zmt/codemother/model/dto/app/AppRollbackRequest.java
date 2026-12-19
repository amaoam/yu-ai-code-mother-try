package com.zmt.codemother.model.dto.app;

import lombok.Data;

import java.io.Serializable;

/**
 * 应用回滚请求
 */
@Data
public class AppRollbackRequest implements Serializable {

    private static final long serialVersionUID = 1L;

    /**
     * 应用 ID
     */
    private Long appId;

    /**
     * 目标版本号，例如 v1
     */
    private String version;
}
