package com.zmt.codemother.service;

import jakarta.servlet.http.HttpServletResponse;

public interface ProjectDownloadService {

    /**
     * 下载应用当前线上版本对应的不可变产物压缩包（与线上部署同一份 hash）。
     *
     * @param appId            应用 ID
     * @param downloadFileName 下载文件名（不含 .zip 后缀）
     * @param response         HTTP 响应
     */
    void downloadDeployedArtifactZip(long appId, String downloadFileName, HttpServletResponse response);
}
