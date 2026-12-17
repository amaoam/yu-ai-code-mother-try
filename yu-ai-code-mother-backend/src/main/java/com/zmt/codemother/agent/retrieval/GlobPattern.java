package com.zmt.codemother.agent.retrieval;

import java.util.regex.Pattern;

/**
 * 轻量 glob 匹配（无第三方依赖）：支持 * / ** / ? / {a,b} / [abc]。
 * <ul>
 *   <li>模式不含 / 时按文件名匹配（如 *.vue 匹配任意目录下的 .vue 文件）；</li>
 *   <li>模式含 / 时按项目内完整相对路径匹配（如 src 下任意层级的 .ts 文件）。</li>
 * </ul>
 */
public final class GlobPattern {

    private GlobPattern() {
    }

    public static Compiled compile(String glob) {
        if (glob == null || glob.isBlank()) {
            throw new IllegalArgumentException("glob 模式不能为空");
        }
        String normalized = normalizeGlob(glob);
        boolean fullPath = normalized.contains("/");
        return new Compiled(Pattern.compile(toRegex(normalized)), fullPath);
    }

    public static boolean matches(String glob, String relativePath) {
        return compile(glob).matches(relativePath);
    }

    static String normalizeGlob(String glob) {
        String normalized = glob.trim().replace('\\', '/');
        while (normalized.startsWith("./")) {
            normalized = normalized.substring(2);
        }
        while (normalized.startsWith("/")) {
            normalized = normalized.substring(1);
        }
        return normalized;
    }

    static String normalizePath(String path) {
        String normalized = path.trim().replace('\\', '/');
        while (normalized.startsWith("./")) {
            normalized = normalized.substring(2);
        }
        while (normalized.startsWith("/")) {
            normalized = normalized.substring(1);
        }
        return normalized;
    }

    private static String fileName(String path) {
        int idx = path.lastIndexOf('/');
        return idx < 0 ? path : path.substring(idx + 1);
    }

    private static String toRegex(String glob) {
        return "^" + convert(glob) + "$";
    }

    private static String convert(String glob) {
        StringBuilder re = new StringBuilder();
        int i = 0;
        while (i < glob.length()) {
            char c = glob.charAt(i);
            if (c == '*') {
                boolean doubleStar = i + 1 < glob.length() && glob.charAt(i + 1) == '*';
                if (doubleStar) {
                    while (i + 1 < glob.length() && glob.charAt(i + 1) == '*') {
                        i++;
                    }
                    if (i + 1 < glob.length() && glob.charAt(i + 1) == '/') {
                        re.append("(?:.*/)?");
                        i += 2;
                    } else {
                        re.append(".*");
                        i++;
                    }
                } else {
                    re.append("[^/]*");
                    i++;
                }
            } else if (c == '?') {
                re.append("[^/]");
                i++;
            } else if (c == '{') {
                int end = glob.indexOf('}', i + 1);
                if (end < 0) {
                    re.append("\\{");
                    i++;
                } else {
                    String[] parts = glob.substring(i + 1, end).split(",", -1);
                    re.append("(?:");
                    for (int p = 0; p < parts.length; p++) {
                        if (p > 0) {
                            re.append('|');
                        }
                        re.append(convert(parts[p]));
                    }
                    re.append(')');
                    i = end + 1;
                }
            } else if (c == '[') {
                int end = glob.indexOf(']', i + 1);
                if (end < 0) {
                    re.append("\\[");
                    i++;
                } else {
                    String body = glob.substring(i + 1, end);
                    if (body.startsWith("!")) {
                        body = "^" + body.substring(1);
                    }
                    re.append('[').append(body).append(']');
                    i = end + 1;
                }
            } else if ("\\^$.()+|]}".indexOf(c) >= 0) {
                re.append('\\').append(c);
                i++;
            } else {
                re.append(c);
                i++;
            }
        }
        return re.toString();
    }

    public static final class Compiled {
        private final Pattern pattern;
        private final boolean fullPath;

        private Compiled(Pattern pattern, boolean fullPath) {
            this.pattern = pattern;
            this.fullPath = fullPath;
        }

        public boolean matches(String relativePath) {
            if (relativePath == null || relativePath.isBlank()) {
                return false;
            }
            String path = normalizePath(relativePath);
            String target = fullPath ? path : fileName(path);
            return pattern.matcher(target).matches();
        }
    }
}