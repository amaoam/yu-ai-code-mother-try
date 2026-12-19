package com.zmt.codemother.workspace;

import java.util.Locale;
import java.util.Set;

/**
 * 打包、构建与产物摘要共用的忽略规则：依赖目录、构建输出、临时日志等不进源码包/源码摘要。
 */
public final class WorkspaceIgnore {

    public static final Set<String> IGNORED_NAMES = Set.of(
            "node_modules", ".git", "dist", "build", ".DS_Store", ".env", "target",
            ".mvn", ".idea", ".vscode", ".cache", ".npm"
    );

    public static final Set<String> IGNORED_EXTENSIONS = Set.of(".log", ".tmp", ".cache");

    private WorkspaceIgnore() {
    }

    public static boolean isIgnored(String relativePath) {
        if (relativePath == null || relativePath.isBlank()) {
            return false;
        }
        for (String segment : relativePath.replace('\\', '/').split("/")) {
            if (segment.isEmpty()) {
                continue;
            }
            if (IGNORED_NAMES.contains(segment)) {
                return true;
            }
            String lower = segment.toLowerCase(Locale.ROOT);
            for (String ext : IGNORED_EXTENSIONS) {
                if (lower.endsWith(ext)) {
                    return true;
                }
            }
        }
        return false;
    }
}