package com.zmt.codemother.service.impl;

import cn.hutool.core.util.StrUtil;
import com.zmt.codemother.core.delivery.DeploymentService;
import com.zmt.codemother.core.delivery.DeploymentVersion;
import com.zmt.codemother.core.delivery.ZipPackager;
import com.zmt.codemother.exception.BusinessException;
import com.zmt.codemother.exception.ErrorCode;
import com.zmt.codemother.exception.ThrowUtils;
import com.zmt.codemother.service.ProjectDownloadService;
import jakarta.servlet.http.HttpServletResponse;
import lombok.extern.slf4j.Slf4j;
import org.springframework.stereotype.Service;

import java.io.IOException;

/**
 * 项目下载：不再打包源码目录，而是打包当前线上部署版本对应的不可变产物，
 * 保证 ZIP 内容与线上运行产物逐字节一致（source_revision 绑定）。
 */
@Service
@Slf4j
public class ProjectDownloadServiceImpl implements ProjectDownloadService {

    private final DeploymentService deploymentService;

    private final ZipPackager zipPackager;

    public ProjectDownloadServiceImpl(DeploymentService deploymentService, ZipPackager zipPackager) {
        this.deploymentService = deploymentService;
        this.zipPackager = zipPackager;
    }

    @Override
    public void downloadDeployedArtifactZip(long appId, String downloadFileName, HttpServletResponse response) {
        ThrowUtils.throwIf(appId <= 0, ErrorCode.PARAMS_ERROR, "应用 ID 无效");
        ThrowUtils.throwIf(StrUtil.isBlank(downloadFileName), ErrorCode.PARAMS_ERROR, "下载文件名不能为空");
        DeploymentVersion current = deploymentService.current(appId);
        ThrowUtils.throwIf(current == null, ErrorCode.NOT_FOUND_ERROR, "应用尚未部署，请先部署后再下载");
        // 文件名只保留安全字符，避免响应头注入
        String safeName = downloadFileName.replaceAll("[^a-zA-Z0-9._-]", "_");
        response.setStatus(HttpServletResponse.SC_OK);
        response.setContentType("application/zip");
        response.setHeader("Content-Disposition", String.format("attachment; filename=\"%s.zip\"", safeName));
        // 响应头透出当前版本的 revision / tree hash，便于校验下载包与线上是否同源
        response.setHeader("X-Source-Revision", current.getRevisionHash() == null ? "" : current.getRevisionHash());
        response.setHeader("X-Artifact-Tree-Hash", current.getTreeHash() == null ? "" : current.getTreeHash());
        try {
            zipPackager.writeCurrentDeploymentZip(appId, response.getOutputStream());
            response.flushBuffer();
            log.info("下载部署产物成功 appId={} version={} artifactId={} revisionHash={}",
                    appId, current.getVersion(), current.getArtifactId(), current.getRevisionHash());
        } catch (IOException e) {
            log.error("打包下载项目失败 appId={}", appId, e);
            throw new BusinessException(ErrorCode.SYSTEM_ERROR, "打包下载项目失败");
        }
    }
}
