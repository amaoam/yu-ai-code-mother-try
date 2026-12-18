package com.zmt.codemother.agent.subagent;

import com.zmt.codemother.agent.retrieval.CodeIndex;
import com.zmt.codemother.workspace.WorkspaceRoot;
import lombok.extern.slf4j.Slf4j;
import org.springframework.stereotype.Component;

import java.io.IOException;
import java.nio.charset.StandardCharsets;
import java.nio.file.Files;
import java.nio.file.Path;
import java.security.MessageDigest;
import java.security.NoSuchAlgorithmException;
import java.util.ArrayList;
import java.util.Collections;
import java.util.HexFormat;
import java.util.List;
import java.util.Map;
import java.util.Objects;
import java.util.concurrent.ConcurrentHashMap;

/**
 * 子代理补丁仓库：隔离副本里的改动在这里等待主 Agent 合并。
 * 合并前校验当前文件 sha256 与补丁基线一致，避免并发子代理静默互相覆盖。
 */
@Slf4j
@Component
public class PatchStore {

    public static final String TYPE_ADDED = "ADDED";
    public static final String TYPE_MODIFIED = "MODIFIED";
    public static final String TYPE_DELETED = "DELETED";

    private final Map<String, FilePatch> patches = new ConcurrentHashMap<>();
    private final List<String> conflicts = Collections.synchronizedList(new ArrayList<>());

    private final WorkspaceRoot workspaceRoot;
    private final CodeIndex codeIndex;

    public PatchStore(WorkspaceRoot workspaceRoot, CodeIndex codeIndex) {
        this.workspaceRoot = workspaceRoot;
        this.codeIndex = codeIndex;
    }

    public record MergeResult(boolean success, boolean conflict, String message) {
    }

    public FilePatch put(FilePatch patch) {
        patches.put(patch.getPatchId(), patch);
        return patch;
    }

    public FilePatch get(String patchId) {
        return patchId == null ? null : patches.get(patchId);
    }

    public List<String> conflicts() {
        synchronized (conflicts) {
            return List.copyOf(conflicts);
        }
    }

    public void clear() {
        patches.clear();
        conflicts.clear();
    }

    /**
     * 把补丁合并到真实项目目录：基线不一致时拒绝覆盖并生成冲突报告
     */
    public MergeResult apply(long appId, String patchId) {
        FilePatch patch = patches.get(patchId);
        if (patch == null) {
            return new MergeResult(false, false, "补丁不存在或已过期: " + patchId);
        }
        if (patch.getAppId() != appId) {
            return new MergeResult(false, false, "补丁不属于当前应用: " + patchId);
        }
        try {
            Path root = workspaceRoot.vueProjectDir(appId);
            Path target = workspaceRoot.resolveInsideProject(root, patch.getPath());
            String currentHash = Files.isRegularFile(target) ? sha256(Files.readAllBytes(target)) : null;
            if (!Objects.equals(currentHash, patch.getBaseHash())) {
                String message = "补丁冲突：" + patch.getPath() + " 的当前内容与补丁基线不一致（期望 baseHash="
                        + shortHash(patch.getBaseHash()) + "，实际 currentHash=" + shortHash(currentHash)
                        + "），已拒绝覆盖。请重新读取该文件后再修改。patchId=" + patchId;
                conflicts.add(message);
                log.warn("补丁合并冲突 appId={} patchId={} path={} expected={} actual={}",
                        appId, patchId, patch.getPath(), patch.getBaseHash(), currentHash);
                return new MergeResult(false, true, message);
            }
            if (TYPE_DELETED.equals(patch.getType())) {
                Files.deleteIfExists(target);
            } else {
                String content = patch.getNewContent() == null ? "" : patch.getNewContent();
                if (target.getParent() != null) {
                    Files.createDirectories(target.getParent());
                }
                Files.writeString(target, content, StandardCharsets.UTF_8);
            }
            patches.remove(patchId);
            codeIndex.invalidate(appId);
            return new MergeResult(true, false, "补丁已合并: " + patch.getType() + " " + patch.getPath()
                    + "（patchId=" + patchId + "）");
        } catch (IllegalArgumentException e) {
            return new MergeResult(false, false, "合并补丁失败: " + e.getMessage());
        } catch (IOException e) {
            return new MergeResult(false, false, "合并补丁失败: " + e.getMessage());
        }
    }

    public static String sha256(String text) {
        if (text == null) {
            return null;
        }
        return sha256(text.getBytes(StandardCharsets.UTF_8));
    }

    public static String sha256(byte[] bytes) {
        try {
            MessageDigest digest = MessageDigest.getInstance("SHA-256");
            return HexFormat.of().formatHex(digest.digest(bytes));
        } catch (NoSuchAlgorithmException e) {
            throw new IllegalStateException("SHA-256 不可用", e);
        }
    }

    public static String shortHash(String hash) {
        if (hash == null) {
            return "<不存在>";
        }
        return hash.substring(0, Math.min(12, hash.length()));
    }
}
