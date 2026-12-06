package com.zmt.yuaicodemothertry.service;

import jakarta.servlet.http.HttpServletResponse;

/**
 * @author: ZMT
 * @date: 2026/3/31
 * @Description:
 */
public interface ProjectDownloadService {
    void downloadProjectAsZip(String projectPath, String downloadFileName, HttpServletResponse response);
}
