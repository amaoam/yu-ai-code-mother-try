package com.zmt.codemother.workspace;

import com.zmt.codemother.exception.BusinessException;
import com.zmt.codemother.exception.ErrorCode;

import java.io.IOException;
import java.nio.charset.StandardCharsets;
import java.nio.file.Files;
import java.nio.file.Path;
import java.security.MessageDigest;
import java.security.NoSuchAlgorithmException;
import java.util.HexFormat;
import java.util.List;

/**
 * 源码/文件集合的确定性摘要：对排序后的每个文件按 "相对路径\0文件SHA-256\n" 汇总再做 SHA-256。
 * 同一内容在任意机器、任意时间都得到同一 hash，用于 source_revision、artifact_hash 与冲突检测。
 */
public final class SourceRevision {

    private SourceRevision() {
    }

    public static String compute(Path projectDir) {
        return compute(projectDir, true);
    }

    public static String compute(Path dir, boolean applyIgnore) {
        if (dir == null || !Files.isDirectory(dir)) {
            throw new BusinessException(ErrorCode.NOT_FOUND_ERROR, "目录不存在: " + dir);
        }
        List<Path> files = WorkspaceFiles.listFiles(dir, applyIgnore);
        MessageDigest digest = sha256();
        for (Path rel : files) {
            try {
                byte[] fileHash = sha256().digest(Files.readAllBytes(dir.resolve(rel)));
                digest.update(WorkspaceFiles.slash(rel).getBytes(StandardCharsets.UTF_8));
                digest.update((byte) 0);
                digest.update(HexFormat.of().formatHex(fileHash).getBytes(StandardCharsets.UTF_8));
                digest.update((byte) '\n');
            } catch (IOException e) {
                throw new BusinessException(ErrorCode.SYSTEM_ERROR, "计算目录摘要失败: " + rel + ", " + e.getMessage());
            }
        }
        return HexFormat.of().formatHex(digest.digest());
    }

    public static String computeFilesHash(Path dir) {
        return compute(dir, false);
    }

    public static String sha256Hex(Path file) {
        try {
            return HexFormat.of().formatHex(sha256().digest(Files.readAllBytes(file)));
        } catch (IOException e) {
            throw new BusinessException(ErrorCode.SYSTEM_ERROR, "计算文件摘要失败: " + file + ", " + e.getMessage());
        }
    }

    public static String sha256Hex(byte[] bytes) {
        return HexFormat.of().formatHex(sha256().digest(bytes));
    }

    private static MessageDigest sha256() {
        try {
            return MessageDigest.getInstance("SHA-256");
        } catch (NoSuchAlgorithmException e) {
            throw new IllegalStateException("SHA-256 不可用", e);
        }
    }
}