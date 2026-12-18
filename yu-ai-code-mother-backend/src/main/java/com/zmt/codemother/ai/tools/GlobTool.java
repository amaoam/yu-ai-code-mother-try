package com.zmt.codemother.ai.tools;

import cn.hutool.json.JSONObject;
import com.zmt.codemother.agent.retrieval.CodeIndex;
import com.zmt.codemother.agent.retrieval.GlobPattern;
import com.zmt.codemother.agent.subagent.SubagentScope;
import com.zmt.codemother.workspace.WorkspaceRoot;
import dev.langchain4j.agent.tool.P;
import dev.langchain4j.agent.tool.Tool;
import dev.langchain4j.agent.tool.ToolMemoryId;
import jakarta.annotation.Resource;
import lombok.extern.slf4j.Slf4j;
import org.springframework.stereotype.Component;

import java.nio.file.Files;
import java.nio.file.Path;
import java.util.ArrayList;
import java.util.List;

/**
 * 按文件名/路径通配符查找项目文件（基于 CodeIndex 指纹缓存，结果只返回相对路径）。
 */
@Slf4j
@Component
public class GlobTool extends BaseTool {

    private static final int DEFAULT_MAX_RESULTS = 100;
    private static final int MAX_RESULTS_LIMIT = 200;

    @Resource
    private WorkspaceRoot workspaceRoot;

    @Resource
    private CodeIndex codeIndex;

    @Tool("按文件名/路径通配符查找项目内的文件，返回相对路径列表。支持 *（单层）、**（任意层）、?、{a,b}、[abc]；模式不含 / 时按文件名匹配（例如 *.vue 会匹配任意目录），含 / 时按完整相对路径匹配（例如 src/**/*.ts）。")
    public String glob(
            @P("通配符模式，例如 **/*.vue、src/**/*.ts")
            String pattern,
            @P(value = "可选：限定搜索的子目录（相对项目根），如 src/views", required = false)
            String path,
            @P(value = "可选：最多返回条数，默认 100，上限 200", required = false)
            Integer maxResults,
            @ToolMemoryId Long appId
    ) {
        try {
            if (pattern == null || pattern.isBlank()) {
                return TOOL_FAILURE_PREFIX + "glob, 错误: pattern 不能为空";
            }
            Path root = SubagentScope.effectiveProjectRoot(workspaceRoot, appId);
            if (!Files.isDirectory(root)) {
                return "项目目录为空，尚无任何文件";
            }
            String prefix = "";
            if (path != null && !path.isBlank()) {
                Path dir = workspaceRoot.resolveInsideProject(root, path.trim());
                if (!Files.exists(dir)) {
                    return TOOL_FAILURE_PREFIX + "glob, 错误: 路径不存在 - " + path;
                }
                prefix = root.relativize(dir).toString().replace('\\', '/');
                if (".".equals(prefix)) {
                    prefix = "";
                }
            }
            int limit = maxResults == null ? DEFAULT_MAX_RESULTS : Math.max(1, Math.min(maxResults, MAX_RESULTS_LIMIT));
            GlobPattern.Compiled compiled = GlobPattern.compile(pattern);
            CodeIndex.IndexSnapshot snapshot = codeIndex.snapshot(appId);
            List<String> matched = new ArrayList<>();
            int total = 0;
            for (String rel : snapshot.filePaths()) {
                if (!CodeIndex.underPrefix(rel, prefix) || !compiled.matches(rel)
                        || !SubagentScope.isPathAllowed(rel)) {
                    continue;
                }
                total++;
                if (matched.size() < limit) {
                    matched.add(rel);
                }
            }
            if (total == 0) {
                return "未找到匹配文件: pattern=" + pattern + (prefix.isEmpty() ? "" : ", path=" + prefix)
                        + "。可用 glob(\"**/*\") 查看全部文件，或放宽模式。";
            }
            StringBuilder sb = new StringBuilder();
            sb.append("匹配到 ").append(total).append(" 个文件（相对项目根）：\n");
            for (String p : matched) {
                sb.append("- ").append(p).append('\n');
            }
            if (total > matched.size()) {
                sb.append("[结果已截断] 共 ").append(total).append(" 个匹配，仅显示前 ").append(matched.size())
                        .append(" 个；继续策略：1) 用 path 限定子目录；2) 让 pattern 更具体（如 src/**/*.vue）；3) 增大 maxResults（上限 ")
                        .append(MAX_RESULTS_LIMIT).append("）。");
            }
            return sb.toString().trim();
        } catch (IllegalArgumentException e) {
            return TOOL_FAILURE_PREFIX + "glob, 错误: " + e.getMessage();
        } catch (Exception e) {
            log.error("glob 执行失败", e);
            return TOOL_FAILURE_PREFIX + "glob, 错误: " + e.getMessage();
        }
    }

    @Override
    public String getToolName() {
        return "glob";
    }

    @Override
    public String getDisplayName() {
        return "查找文件";
    }

    @Override
    public String generateToolExecutedResult(JSONObject arguments) {
        String pattern = arguments.getStr("pattern");
        String path = arguments.getStr("path");
        String suffix = path == null || path.isBlank() ? "" : " in " + path;
        return "[工具调用] " + getDisplayName() + " " + pattern + suffix;
    }
}