package com.zmt.codemother.workspace;

import com.zmt.codemother.exception.BusinessException;
import com.zmt.codemother.exception.ErrorCode;

import java.io.IOException;
import java.nio.file.FileVisitResult;
import java.nio.file.Files;
import java.nio.file.Path;
import java.nio.file.SimpleFileVisitor;
import java.nio.file.StandardCopyOption;
import java.nio.file.attribute.BasicFileAttributes;
import java.util.ArrayList;
import java.util.Comparator;
import java.util.List;

/**
 * 工作区文件遍历/复制/删除工具：统一不跟随符号链接，并保证文件顺序稳定。
 */
public final class WorkspaceFiles {

    private WorkspaceFiles() {
    }

    /**
     * 列出目录下所有普通文件的相对路径，按斜杠路径字典序排序。
     */
    public static List<Path> listFiles(Path root, boolean applyIgnore) {
        if (root == null || !Files.isDirectory(root)) {
            return List.of();
        }
        List<Path> result = new ArrayList<>();
        try {
            Files.walkFileTree(root, new SimpleFileVisitor<>() {
                @Override
                public FileVisitResult preVisitDirectory(Path dir, BasicFileAttributes attrs) {
                    if (dir.equals(root)) {
                        return FileVisitResult.CONTINUE;
                    }
                    if (attrs.isSymbolicLink()) {
                        return FileVisitResult.SKIP_SUBTREE;
                    }
                    String rel = relativeSlashPath(root, dir);
                    if (applyIgnore && WorkspaceIgnore.isIgnored(rel)) {
                        return FileVisitResult.SKIP_SUBTREE;
                    }
                    return FileVisitResult.CONTINUE;
                }

                @Override
                public FileVisitResult visitFile(Path file, BasicFileAttributes attrs) {
                    if (!attrs.isRegularFile()) {
                        return FileVisitResult.CONTINUE;
                    }
                    String rel = relativeSlashPath(root, file);
                    if (applyIgnore && WorkspaceIgnore.isIgnored(rel)) {
                        return FileVisitResult.CONTINUE;
                    }
                    result.add(root.relativize(file));
                    return FileVisitResult.CONTINUE;
                }
            });
        } catch (IOException e) {
            throw new BusinessException(ErrorCode.SYSTEM_ERROR, "遍历目录失败: " + root + ", " + e.getMessage());
        }
        result.sort(Comparator.comparing(WorkspaceFiles::slash));
        return result;
    }

    public static String slash(Path relativePath) {
        return relativePath.toString().replace('\\', '/');
    }

    public static String relativeSlashPath(Path root, Path file) {
        return slash(root.relativize(file));
    }

    public static void copyTree(Path src, Path dst, boolean applyIgnore) {
        if (src == null || !Files.isDirectory(src)) {
            throw new BusinessException(ErrorCode.PARAMS_ERROR, "源目录不存在: " + src);
        }
        try {
            Files.createDirectories(dst);
            for (Path rel : listFiles(src, applyIgnore)) {
                Path target = dst.resolve(rel);
                Files.createDirectories(target.getParent());
                Files.copy(src.resolve(rel), target, StandardCopyOption.REPLACE_EXISTING,
                        StandardCopyOption.COPY_ATTRIBUTES);
            }
        } catch (IOException e) {
            throw new BusinessException(ErrorCode.SYSTEM_ERROR, "复制目录失败: " + src + " -> " + dst + ", " + e.getMessage());
        }
    }

    public static void deleteTree(Path root) {
        if (root == null || !Files.exists(root)) {
            return;
        }
        try {
            Files.walkFileTree(root, new SimpleFileVisitor<>() {
                @Override
                public FileVisitResult visitFile(Path file, BasicFileAttributes attrs) throws IOException {
                    Files.deleteIfExists(file);
                    return FileVisitResult.CONTINUE;
                }

                @Override
                public FileVisitResult postVisitDirectory(Path dir, IOException exc) throws IOException {
                    Files.deleteIfExists(dir);
                    return FileVisitResult.CONTINUE;
                }
            });
        } catch (IOException e) {
            throw new BusinessException(ErrorCode.SYSTEM_ERROR, "删除目录失败: " + root + ", " + e.getMessage());
        }
    }
}