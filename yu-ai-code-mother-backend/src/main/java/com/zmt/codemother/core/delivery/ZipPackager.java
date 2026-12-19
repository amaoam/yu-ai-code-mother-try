package com.zmt.codemother.core.delivery;

import com.zmt.codemother.exception.BusinessException;
import com.zmt.codemother.exception.ErrorCode;
import com.zmt.codemother.workspace.WorkspaceFiles;
import org.springframework.stereotype.Component;

import java.io.IOException;
import java.io.OutputStream;
import java.nio.charset.StandardCharsets;
import java.nio.file.Files;
import java.nio.file.Path;
import java.util.List;
import java.util.zip.ZipEntry;
import java.util.zip.ZipOutputStream;

/**
 * ZIP 打包器：只打包发布版本的真实文件（与线上完全一致），
 * 并把 source_revision / tree_hash / artifact_id 写进 ZIP 注释以绑定版本。
 */
@Component
public class ZipPackager {

    private final DeploymentService deploymentService;
    private final ArtifactStore artifactStore;

    public ZipPackager(DeploymentService deploymentService, ArtifactStore artifactStore) {
        this.deploymentService = deploymentService;
        this.artifactStore = artifactStore;
    }

    public ZipInfo writeCurrentDeploymentZip(long appId, OutputStream out) {
        DeploymentVersion current = deploymentService.current(appId);
        if (current == null) {
            throw new BusinessException(ErrorCode.NOT_FOUND_ERROR, "应用尚未部署，请先部署后再下载");
        }
        Path filesDir = deploymentService.filesDir(appId, current.getVersion());
        try {
            return writeZip(filesDir, current.getArtifactId(), current.getRevisionHash(), current.getTreeHash(), out);
        } catch (IOException e) {
            throw new BusinessException(ErrorCode.SYSTEM_ERROR, "打包线上产物失败: " + e.getMessage());
        }
    }

    public ZipInfo writeArtifactZip(long appId, String artifactId, OutputStream out) {
        ArtifactManifest manifest = artifactStore.find(appId, artifactId);
        if (manifest == null) {
            throw new BusinessException(ErrorCode.NOT_FOUND_ERROR, "产物不存在: " + artifactId);
        }
        Path filesDir = artifactStore.filesDir(appId, artifactId);
        try {
            return writeZip(filesDir, artifactId, manifest.getRevisionHash(), manifest.getTreeHash(), out);
        } catch (IOException e) {
            throw new BusinessException(ErrorCode.SYSTEM_ERROR, "打包产物失败: " + e.getMessage());
        }
    }

    public ZipInfo writeZip(Path filesDir, String artifactId, String revisionHash, String treeHash,
                            OutputStream out) throws IOException {
        if (!Files.isDirectory(filesDir)) {
            throw new BusinessException(ErrorCode.NOT_FOUND_ERROR, "产物文件目录不存在: " + filesDir);
        }
        List<Path> files = WorkspaceFiles.listFiles(filesDir, false);
        ZipOutputStream zip = new ZipOutputStream(out, StandardCharsets.UTF_8);
        long totalBytes = 0L;
        for (Path rel : files) {
            String name = WorkspaceFiles.slash(rel);
            Path file = filesDir.resolve(rel);
            ZipEntry entry = new ZipEntry(name);
            entry.setTime(0L);
            zip.putNextEntry(entry);
            long size = Files.size(file);
            totalBytes += size;
            Files.copy(file, zip);
            zip.closeEntry();
        }
        zip.setComment("source_revision=" + revisionHash + ";tree_hash=" + treeHash + ";artifact_id=" + artifactId);
        zip.finish();
        zip.flush();
        return new ZipInfo(artifactId, revisionHash, treeHash, files.size(), totalBytes);
    }

    public record ZipInfo(String artifactId, String revisionHash, String treeHash, int fileCount, long totalBytes) {
    }
}