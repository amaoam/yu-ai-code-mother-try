package com.zmt.codemother.core.delivery;

import com.fasterxml.jackson.databind.ObjectMapper;
import com.zmt.codemother.core.build.BuildResult;
import com.zmt.codemother.exception.BusinessException;
import com.zmt.codemother.exception.ErrorCode;
import com.zmt.codemother.workspace.SourceRevision;
import com.zmt.codemother.workspace.WorkspaceFiles;
import com.zmt.codemother.workspace.WorkspaceRoot;
import lombok.extern.slf4j.Slf4j;
import org.springframework.stereotype.Component;

import java.nio.file.AtomicMoveNotSupportedException;
import java.nio.file.Files;
import java.nio.file.Path;
import java.nio.file.Paths;
import java.nio.file.StandardCopyOption;
import java.time.LocalDateTime;
import java.time.format.DateTimeFormatter;
import java.util.ArrayList;
import java.util.List;
import java.util.Locale;
import java.util.UUID;

/**
 * 不可变产物存储：每次写入生成新的 artifactId，内容写入后不再修改。
 * <p>
 * 目录结构：{@code <internalBase>/artifacts/<appId>/<artifactId>/files/... + manifest.json}。
 */
@Component
@Slf4j
public class ArtifactStore {

    public static final String MANIFEST_FILE = "manifest.json";
    private static final String FILES_DIR = "files";

    private final WorkspaceRoot workspaceRoot;
    private final ObjectMapper objectMapper = new ObjectMapper();

    public ArtifactStore(WorkspaceRoot workspaceRoot) {
        this.workspaceRoot = workspaceRoot;
    }

    /**
     * 把一次成功构建的 dist 保存为不可变产物。
     */
    public ArtifactManifest store(long appId, BuildResult build) {
        if (build == null || !build.success() || build.getDistDir() == null) {
            throw new BusinessException(ErrorCode.OPERATION_ERROR, "构建未成功，无法生成产物");
        }
        Path distDir = Paths.get(build.getDistDir());
        if (!Files.isDirectory(distDir)) {
            throw new BusinessException(ErrorCode.NOT_FOUND_ERROR, "构建产物目录不存在: " + distDir);
        }
        return storeFrom(appId, distDir, build.getBuildId(), build.getRevisionHash());
    }

    /**
     * 把非 Vue 项目的源码目录直接保存为不可变产物（HTML / MULTI_FILE）。
     */
    public ArtifactManifest storeDirectory(long appId, Path sourceDir, String buildId) {
        if (sourceDir == null || !Files.isDirectory(sourceDir)) {
            throw new BusinessException(ErrorCode.NOT_FOUND_ERROR, "应用源码目录不存在: " + sourceDir);
        }
        String revisionHash = SourceRevision.compute(sourceDir);
        return storeFrom(appId, sourceDir, buildId, revisionHash);
    }

    private ArtifactManifest storeFrom(long appId, Path sourceDir, String buildId, String revisionHash) {
        String artifactId = "art_" + UUID.randomUUID().toString().replace("-", "").substring(0, 24);
        Path appDir = workspaceRoot.artifactsAppDir(appId);
        Path tmpDir = appDir.resolve(artifactId + ".tmp-" + UUID.randomUUID().toString().substring(0, 8));
        Path finalDir = workspaceRoot.artifactDir(appId, artifactId);
        try {
            Files.createDirectories(tmpDir);
            Path filesDir = tmpDir.resolve(FILES_DIR);
            WorkspaceFiles.copyTree(sourceDir, filesDir, false);
            List<ArtifactFile> files = describeFiles(filesDir);
            long totalBytes = files.stream().mapToLong(ArtifactFile::getSize).sum();
            String treeHash = SourceRevision.computeFilesHash(filesDir);
            ArtifactManifest manifest = ArtifactManifest.builder()
                    .artifactId(artifactId).appId(appId).buildId(buildId)
                    .revisionHash(revisionHash).treeHash(treeHash)
                    .fileCount(files.size()).totalBytes(totalBytes)
                    .createdAt(LocalDateTime.now().format(DateTimeFormatter.ISO_LOCAL_DATE_TIME))
                    .files(files).build();
            byte[] bytes = objectMapper.writerWithDefaultPrettyPrinter().writeValueAsBytes(manifest);
            Files.write(tmpDir.resolve(MANIFEST_FILE), bytes);
            moveDirectory(tmpDir, finalDir);
            log.info("产物已保存 appId={} artifactId={} files={} totalBytes={} revisionHash={} treeHash={}",
                    appId, artifactId, files.size(), totalBytes, revisionHash, treeHash);
            return manifest;
        } catch (BusinessException e) {
            WorkspaceFiles.deleteTree(tmpDir);
            throw e;
        } catch (Exception e) {
            WorkspaceFiles.deleteTree(tmpDir);
            throw new BusinessException(ErrorCode.SYSTEM_ERROR, "保存产物失败: " + e.getMessage());
        }
    }

    public Path filesDir(long appId, String artifactId) {
        return workspaceRoot.artifactDir(appId, artifactId).resolve(FILES_DIR);
    }

    public ArtifactManifest find(long appId, String artifactId) {
        Path manifestFile;
        try {
            manifestFile = workspaceRoot.artifactDir(appId, artifactId).resolve(MANIFEST_FILE);
        } catch (IllegalArgumentException e) {
            return null;
        }
        if (!Files.isRegularFile(manifestFile)) {
            return null;
        }
        try {
            return objectMapper.readValue(manifestFile.toFile(), ArtifactManifest.class);
        } catch (Exception e) {
            log.warn("读取产物清单失败 appId={} artifactId={}：{}", appId, artifactId, e.getMessage());
            return null;
        }
    }

    private List<ArtifactFile> describeFiles(Path filesDir) throws Exception {
        List<ArtifactFile> result = new ArrayList<>();
        for (Path rel : WorkspaceFiles.listFiles(filesDir, false)) {
            Path file = filesDir.resolve(rel);
            String relPath = WorkspaceFiles.slash(rel);
            result.add(ArtifactFile.builder()
                    .path(relPath)
                    .size(Files.size(file))
                    .sha256(SourceRevision.sha256Hex(file))
                    .contentType(contentType(relPath))
                    .build());
        }
        return result;
    }

    public static String contentType(String path) {
        String lower = path.toLowerCase(Locale.ROOT);
        if (lower.endsWith(".html") || lower.endsWith(".htm")) return "text/html";
        if (lower.endsWith(".css")) return "text/css";
        if (lower.endsWith(".js") || lower.endsWith(".mjs")) return "application/javascript";
        if (lower.endsWith(".json") || lower.endsWith(".map")) return "application/json";
        if (lower.endsWith(".svg")) return "image/svg+xml";
        if (lower.endsWith(".png")) return "image/png";
        if (lower.endsWith(".jpg") || lower.endsWith(".jpeg")) return "image/jpeg";
        if (lower.endsWith(".gif")) return "image/gif";
        if (lower.endsWith(".webp")) return "image/webp";
        if (lower.endsWith(".ico")) return "image/x-icon";
        if (lower.endsWith(".woff")) return "font/woff";
        if (lower.endsWith(".woff2")) return "font/woff2";
        if (lower.endsWith(".ttf")) return "font/ttf";
        if (lower.endsWith(".otf")) return "font/otf";
        if (lower.endsWith(".wasm")) return "application/wasm";
        if (lower.endsWith(".txt")) return "text/plain";
        return "application/octet-stream";
    }

    private static void moveDirectory(Path src, Path dst) throws Exception {
        try {
            Files.move(src, dst, StandardCopyOption.ATOMIC_MOVE);
        } catch (AtomicMoveNotSupportedException e) {
            Files.move(src, dst);
        }
    }
}