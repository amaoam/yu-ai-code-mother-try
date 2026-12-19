package com.zmt.codemother.core.delivery;

import com.fasterxml.jackson.databind.JsonNode;
import com.fasterxml.jackson.databind.ObjectMapper;
import com.zmt.codemother.exception.BusinessException;
import com.zmt.codemother.exception.ErrorCode;
import com.zmt.codemother.workspace.WorkspaceFiles;
import com.zmt.codemother.workspace.WorkspaceRoot;
import lombok.extern.slf4j.Slf4j;
import org.springframework.stereotype.Component;

import java.io.IOException;
import java.nio.charset.StandardCharsets;
import java.nio.file.AtomicMoveNotSupportedException;
import java.nio.file.DirectoryStream;
import java.nio.file.Files;
import java.nio.file.Path;
import java.nio.file.StandardCopyOption;
import java.time.LocalDateTime;
import java.time.format.DateTimeFormatter;
import java.util.ArrayList;
import java.util.Comparator;
import java.util.LinkedHashMap;
import java.util.List;
import java.util.Map;
import java.util.UUID;
import java.util.regex.Matcher;
import java.util.regex.Pattern;

/**
 * 版本化发布：deployments/<appId>/<version>/ 保存每个版本的不可变文件与清单，
 * current 指针指向当前生效版本；回滚只切换 current 指针，不覆盖历史版本。
 */
@Component
@Slf4j
public class DeploymentService {

    public static final String MANIFEST_FILE = "manifest.json";
    private static final String FILES_DIR = "files";
    private static final Pattern VERSION_PATTERN = Pattern.compile("v(\\d+)");

    private final WorkspaceRoot workspaceRoot;
    private final ArtifactStore artifactStore;
    private final ObjectMapper objectMapper = new ObjectMapper();

    public DeploymentService(WorkspaceRoot workspaceRoot, ArtifactStore artifactStore) {
        this.workspaceRoot = workspaceRoot;
        this.artifactStore = artifactStore;
    }

    /**
     * 发布一个不可变产物为新版本，并把 current 指针切到新版本。
     */
    public synchronized DeploymentVersion deploy(long appId, String artifactId, String deployKey) {
        ArtifactManifest artifact = artifactStore.find(appId, artifactId);
        if (artifact == null) {
            throw new BusinessException(ErrorCode.NOT_FOUND_ERROR, "产物不存在: " + artifactId);
        }
        Path artifactFiles = artifactStore.filesDir(appId, artifactId);
        if (!Files.isDirectory(artifactFiles)) {
            throw new BusinessException(ErrorCode.NOT_FOUND_ERROR, "产物文件目录不存在: " + artifactId);
        }
        String version = "v" + (nextVersionNumber(appId));
        Path appDir = workspaceRoot.deploymentsAppDir(appId);
        Path tmpDir = appDir.resolve(version + ".tmp-" + UUID.randomUUID().toString().substring(0, 8));
        Path finalDir = workspaceRoot.deploymentDir(appId, version);
        try {
            Files.createDirectories(tmpDir);
            WorkspaceFiles.copyTree(artifactFiles, tmpDir.resolve(FILES_DIR), false);
            DeploymentVersion deployment = DeploymentVersion.builder()
                    .version(version).appId(appId).artifactId(artifactId)
                    .revisionHash(artifact.getRevisionHash()).treeHash(artifact.getTreeHash())
                    .buildId(artifact.getBuildId()).deployKey(deployKey)
                    .fileCount(artifact.getFileCount()).totalBytes(artifact.getTotalBytes())
                    .createdAt(LocalDateTime.now().format(DateTimeFormatter.ISO_LOCAL_DATE_TIME))
                    .build();
            byte[] bytes = objectMapper.writerWithDefaultPrettyPrinter().writeValueAsBytes(deployment);
            Files.write(tmpDir.resolve(MANIFEST_FILE), bytes);
            moveDirectory(tmpDir, finalDir);
            writeCurrentPointer(appId, version);
            if (deployKey != null && !deployKey.isBlank()) {
                indexDeployKey(appId, deployKey);
            }
            log.info("发布成功 appId={} version={} artifactId={} revisionHash={} treeHash={} deployKey={}",
                    appId, version, artifactId, artifact.getRevisionHash(), artifact.getTreeHash(), deployKey);
            return deployment;
        } catch (BusinessException e) {
            WorkspaceFiles.deleteTree(tmpDir);
            throw e;
        } catch (Exception e) {
            WorkspaceFiles.deleteTree(tmpDir);
            throw new BusinessException(ErrorCode.SYSTEM_ERROR, "发布失败: " + e.getMessage());
        }
    }

    /**
     * 回滚到指定历史版本：只切换 current 指针。
     */
    public synchronized DeploymentVersion rollback(long appId, String targetVersion) {
        DeploymentVersion target = findVersion(appId, targetVersion);
        if (target == null) {
            throw new BusinessException(ErrorCode.NOT_FOUND_ERROR, "发布版本不存在: " + targetVersion);
        }
        String previous = readCurrentVersion(appId);
        writeCurrentPointer(appId, targetVersion);
        log.info("发布回滚 appId={} {} -> {} revisionHash={}", appId, previous, targetVersion, target.getRevisionHash());
        return target;
    }

    public DeploymentVersion current(long appId) {
        String version = readCurrentVersion(appId);
        if (version == null) {
            return null;
        }
        return findVersion(appId, version);
    }

    public DeploymentVersion currentByKey(String deployKey) {
        Long appId = resolveAppIdByKey(deployKey);
        if (appId == null) {
            return null;
        }
        return current(appId);
    }

    public DeploymentVersion findVersion(long appId, String version) {
        Path manifestFile;
        try {
            manifestFile = workspaceRoot.deploymentDir(appId, version).resolve(MANIFEST_FILE);
        } catch (IllegalArgumentException e) {
            return null;
        }
        if (!Files.isRegularFile(manifestFile)) {
            return null;
        }
        try {
            return objectMapper.readValue(manifestFile.toFile(), DeploymentVersion.class);
        } catch (Exception e) {
            log.warn("读取发布清单失败 appId={} version={}：{}", appId, version, e.getMessage());
            return null;
        }
    }

    public Path filesDir(long appId, String version) {
        return workspaceRoot.deploymentDir(appId, version).resolve(FILES_DIR);
    }

    /**
     * 列出全部发布版本（按版本号升序）。
     */
    public List<DeploymentVersion> versions(long appId) {
        List<DeploymentVersion> result = new ArrayList<>();
        Path appDir = workspaceRoot.deploymentsAppDir(appId);
        if (!Files.isDirectory(appDir)) {
            return result;
        }
        try (DirectoryStream<Path> stream = Files.newDirectoryStream(appDir)) {
            for (Path path : stream) {
                String name = path.getFileName().toString();
                if (!Files.isDirectory(path) || !VERSION_PATTERN.matcher(name).matches()) {
                    continue;
                }
                DeploymentVersion version = findVersion(appId, name);
                if (version != null) {
                    result.add(version);
                }
            }
        } catch (IOException e) {
            throw new BusinessException(ErrorCode.SYSTEM_ERROR, "读取发布版本失败: " + e.getMessage());
        }
        result.sort(Comparator.comparingInt(v -> versionNumber(v.getVersion())));
        return result;
    }

    public void indexDeployKey(long appId, String deployKey) {
        if (deployKey == null || !deployKey.matches("[A-Za-z0-9]+")) {
            throw new IllegalArgumentException("非法的部署标识: " + deployKey);
        }
        Path indexFile = workspaceRoot.deployKeyIndexFile(deployKey);
        try {
            Files.createDirectories(indexFile.getParent());
            Map<String, Object> index = new LinkedHashMap<>();
            index.put("appId", appId);
            index.put("deployKey", deployKey);
            index.put("updatedAt", LocalDateTime.now().format(DateTimeFormatter.ISO_LOCAL_DATE_TIME));
            byte[] bytes = objectMapper.writerWithDefaultPrettyPrinter().writeValueAsBytes(index);
            writeAtomically(indexFile, bytes);
        } catch (IOException e) {
            throw new BusinessException(ErrorCode.SYSTEM_ERROR, "写入部署索引失败: " + e.getMessage());
        }
    }

    public Long resolveAppIdByKey(String deployKey) {
        if (deployKey == null || !deployKey.matches("[A-Za-z0-9]+")) {
            return null;
        }
        Path indexFile = workspaceRoot.deployKeyIndexFile(deployKey);
        if (!Files.isRegularFile(indexFile)) {
            return null;
        }
        try {
            String text = Files.readString(indexFile, StandardCharsets.UTF_8).trim();
            if (text.startsWith("{")) {
                JsonNode node = objectMapper.readTree(text);
                JsonNode appIdNode = node.get("appId");
                return appIdNode == null || appIdNode.isNull() ? null : appIdNode.asLong();
            }
            return Long.parseLong(text);
        } catch (Exception e) {
            log.warn("读取部署索引失败 deployKey={}：{}", deployKey, e.getMessage());
            return null;
        }
    }

    private String readCurrentVersion(long appId) {
        Path pointer = workspaceRoot.currentPointer(appId);
        if (!Files.isRegularFile(pointer)) {
            return null;
        }
        try {
            String version = Files.readString(pointer, StandardCharsets.UTF_8).trim();
            return version.isEmpty() ? null : version;
        } catch (IOException e) {
            log.warn("读取 current 指针失败 appId={}：{}", appId, e.getMessage());
            return null;
        }
    }

    private void writeCurrentPointer(long appId, String version) {
        try {
            Path pointer = workspaceRoot.currentPointer(appId);
            Files.createDirectories(pointer.getParent());
            writeAtomically(pointer, (version + "\n").getBytes(StandardCharsets.UTF_8));
        } catch (IOException e) {
            throw new BusinessException(ErrorCode.SYSTEM_ERROR, "写入 current 指针失败: " + e.getMessage());
        }
    }

    private void writeAtomically(Path target, byte[] bytes) throws IOException {
        Path tmp = target.resolveSibling(target.getFileName() + ".tmp-" + UUID.randomUUID().toString().substring(0, 8));
        Files.write(tmp, bytes);
        try {
            Files.move(tmp, target, StandardCopyOption.ATOMIC_MOVE, StandardCopyOption.REPLACE_EXISTING);
        } catch (AtomicMoveNotSupportedException e) {
            Files.move(tmp, target, StandardCopyOption.REPLACE_EXISTING);
        }
    }

    private int nextVersionNumber(long appId) {
        int max = 0;
        Path appDir = workspaceRoot.deploymentsAppDir(appId);
        if (!Files.isDirectory(appDir)) {
            return 1;
        }
        try (DirectoryStream<Path> stream = Files.newDirectoryStream(appDir)) {
            for (Path path : stream) {
                String name = path.getFileName().toString();
                Matcher matcher = VERSION_PATTERN.matcher(name);
                if (Files.isDirectory(path) && matcher.matches()) {
                    max = Math.max(max, Integer.parseInt(matcher.group(1)));
                }
            }
        } catch (IOException e) {
            throw new BusinessException(ErrorCode.SYSTEM_ERROR, "读取发布版本失败: " + e.getMessage());
        }
        return max + 1;
    }

    private static int versionNumber(String version) {
        Matcher matcher = VERSION_PATTERN.matcher(version);
        return matcher.matches() ? Integer.parseInt(matcher.group(1)) : 0;
    }

    private static void moveDirectory(Path src, Path dst) throws Exception {
        try {
            Files.move(src, dst, StandardCopyOption.ATOMIC_MOVE);
        } catch (AtomicMoveNotSupportedException e) {
            Files.move(src, dst);
        }
    }
}