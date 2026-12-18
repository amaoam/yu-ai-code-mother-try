package com.zmt.codemother.agent.subagent;

import com.zmt.codemother.agent.retrieval.GlobPattern;
import com.zmt.codemother.workspace.WorkspaceRoot;

import java.nio.file.Path;
import java.util.ArrayList;
import java.util.Collections;
import java.util.List;

/**
 * 子代理运行作用域（InheritableThreadLocal）。
 * <p>
 * 文件类工具与代码索引在子代理线程内统一走隔离副本 stagingRoot，
 * WorkspaceRoot 的路径解析也会经过本类做 allowedPaths 校验并记录越权拒绝。
 */
public final class SubagentScope {

    private static final InheritableThreadLocal<SubagentScope> CURRENT = new InheritableThreadLocal<>();

    private final long appId;
    private final String subRunId;
    private final String name;
    private final Path stagingRoot;
    private final List<String> allowedTools;
    private final List<String> allowedPaths;
    private final List<SubagentDenial> denials = Collections.synchronizedList(new ArrayList<>());
    private volatile String currentTool = "";

    public SubagentScope(long appId, String subRunId, String name, Path stagingRoot,
                         List<String> allowedTools, List<String> allowedPaths) {
        this.appId = appId;
        this.subRunId = subRunId;
        this.name = name;
        this.stagingRoot = stagingRoot;
        this.allowedTools = allowedTools == null ? List.of() : List.copyOf(allowedTools);
        this.allowedPaths = allowedPaths == null ? List.of() : List.copyOf(allowedPaths);
    }

    public static void enter(SubagentScope scope) {
        CURRENT.set(scope);
    }

    public static void exit() {
        CURRENT.remove();
    }

    public static SubagentScope current() {
        return CURRENT.get();
    }

    /**
     * 文件工具/代码索引使用的项目根：子代理作用域内为隔离副本，否则为真实项目目录
     */
    public static Path effectiveProjectRoot(WorkspaceRoot workspaceRoot, long appId) {
        SubagentScope scope = current();
        if (scope != null && scope.appId == appId) {
            return scope.stagingRoot;
        }
        return workspaceRoot.vueProjectDir(appId);
    }

    /**
     * 当前相对路径是否在 allowedPaths 内；不在子代理作用域时恒为 true
     */
    public static boolean isPathAllowed(String relativePath) {
        SubagentScope scope = current();
        return scope == null || scope.allows(relativePath);
    }

    /**
     * 路径解析后调用：越界时记录拒绝并抛 IllegalArgumentException
     */
    public static void checkPathAccess(String relativePath) {
        SubagentScope scope = current();
        if (scope != null) {
            scope.requireAllowed(relativePath);
        }
    }

    public static void recordDenial(String tool, String path, String reason, String kind) {
        SubagentScope scope = current();
        if (scope != null) {
            scope.denials.add(new SubagentDenial(tool == null ? "" : tool, path, reason, kind));
        }
    }

    public long getAppId() {
        return appId;
    }

    public String getSubRunId() {
        return subRunId;
    }

    public String getName() {
        return name;
    }

    public Path getStagingRoot() {
        return stagingRoot;
    }

    public List<String> getAllowedTools() {
        return allowedTools;
    }

    public List<String> getAllowedPaths() {
        return allowedPaths;
    }

    public String getCurrentTool() {
        return currentTool;
    }

    public void setCurrentTool(String currentTool) {
        this.currentTool = currentTool == null ? "" : currentTool;
    }

    public List<SubagentDenial> denials() {
        synchronized (denials) {
            return List.copyOf(denials);
        }
    }

    public boolean isToolAllowed(String toolName) {
        return toolName != null && allowedTools.contains(toolName);
    }

    /**
     * allowedPaths 匹配：支持 **、目录前缀与 GlobPattern 通配符
     */
    public boolean allows(String relativePath) {
        String rel = normalize(relativePath);
        if (rel.isEmpty()) {
            return true;
        }
        if (allowedPaths.isEmpty()) {
            return false;
        }
        for (String raw : allowedPaths) {
            String pattern = normalize(raw);
            if (pattern.isEmpty()) {
                continue;
            }
            if ("**".equals(pattern)) {
                return true;
            }
            int wildcard = firstWildcard(pattern);
            String literal = wildcard < 0 ? pattern : pattern.substring(0, wildcard);
            while (literal.endsWith("/")) {
                literal = literal.substring(0, literal.length() - 1);
            }
            if (!literal.isEmpty() && (rel.equals(literal) || rel.startsWith(literal + "/")
                    || literal.startsWith(rel + "/"))) {
                return true;
            }
            if (wildcard >= 0 && GlobPattern.compile(pattern).matches(rel)) {
                return true;
            }
            if (wildcard < 0 && rel.equals(pattern)) {
                return true;
            }
        }
        return false;
    }

    private void requireAllowed(String relativePath) {
        String rel = normalize(relativePath);
        if (allows(rel)) {
            return;
        }
        String reason = "路径越界：不允许访问 " + (rel.isEmpty() ? String.valueOf(relativePath) : rel)
                + "（子代理 " + name + " 的 allowedPaths 限制为 " + allowedPaths + "）";
        denials.add(new SubagentDenial(currentTool, rel, reason, "PATH"));
        throw new IllegalArgumentException(reason);
    }

    private static String normalize(String path) {
        if (path == null) {
            return "";
        }
        String s = path.trim().replace('\\', '/');
        while (s.startsWith("./")) {
            s = s.substring(2);
        }
        while (s.startsWith("/")) {
            s = s.substring(1);
        }
        return s;
    }

    private static int firstWildcard(String pattern) {
        int idx = -1;
        for (char c : new char[]{'*', '?', '[', '{'}) {
            int i = pattern.indexOf(c);
            if (i >= 0 && (idx < 0 || i < idx)) {
                idx = i;
            }
        }
        return idx;
    }
}
