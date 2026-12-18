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

import java.nio.charset.StandardCharsets;
import java.nio.file.Files;
import java.nio.file.Path;
import java.util.ArrayList;
import java.util.List;
import java.util.regex.Pattern;
import java.util.regex.PatternSyntaxException;

/**
 * 内容检索工具：正则 + 文件名过滤 + 子目录限定 + 上下文行 + offset/limit 分页与截断提示。
 */
@Slf4j
@Component
public class GrepTool extends BaseTool {

    private static final int DEFAULT_LIMIT = 30;
    private static final int MAX_LIMIT = 100;
    private static final int MAX_CONTEXT_LINES = 3;
    private static final int MAX_FILES_SCANNED = 2000;
    private static final long MAX_SEARCH_FILE_BYTES = 512L * 1024;
    private static final int MAX_LINE_LENGTH = 400;

    @Resource
    private WorkspaceRoot workspaceRoot;

    @Resource
    private CodeIndex codeIndex;

    private record ContextLine(int lineNo, String text) {
    }

    private record Hit(String path, int lineNo, String text, List<ContextLine> before, List<ContextLine> after) {
    }

    @Tool("在项目文本文件中按 Java 正则表达式搜索内容，返回 相对路径:行号: 命中行。可用 glob 按文件名过滤（如 *.vue 或 src/**/*.ts），用 path 限定子目录/文件，用 contextLines 附带命中前后的上下文行。结果按页返回；若提示截断，用 offset 翻页或用 path/glob 收窄范围。")
    public String grep(
            @P("Java 正则表达式（区分大小写；忽略大小写可写 (?i)）")
            String pattern,
            @P(value = "可选：文件通配符过滤，如 *.vue、src/**/*.ts；不含 / 时按文件名匹配", required = false)
            String glob,
            @P(value = "可选：限定搜索的子目录或单个文件（相对项目根）", required = false)
            String path,
            @P(value = "可选：每个命中前后附带的上下文行数，0-3，默认 0", required = false)
            Integer contextLines,
            @P(value = "可选：翻页偏移（跳过前 offset 条命中），默认 0", required = false)
            Integer offset,
            @P(value = "可选：本页最多返回命中数，默认 30，上限 100", required = false)
            Integer limit,
            @ToolMemoryId Long appId
    ) {
        try {
            if (pattern == null || pattern.isBlank()) {
                return TOOL_FAILURE_PREFIX + "grep, 错误: pattern 不能为空";
            }
            Pattern regex;
            try {
                regex = Pattern.compile(pattern);
            } catch (PatternSyntaxException e) {
                return TOOL_FAILURE_PREFIX + "grep, 错误: 正则表达式无效: " + e.getDescription() + "（位置 " + e.getIndex() + "）";
            }
            int ctx = contextLines == null ? 0 : contextLines;
            if (ctx < 0 || ctx > MAX_CONTEXT_LINES) {
                return TOOL_FAILURE_PREFIX + "grep, 错误: contextLines 必须在 0-" + MAX_CONTEXT_LINES + " 之间";
            }
            int off = offset == null ? 0 : offset;
            if (off < 0) {
                return TOOL_FAILURE_PREFIX + "grep, 错误: offset 不能小于 0";
            }
            int pageSize = limit == null ? DEFAULT_LIMIT : Math.max(1, Math.min(limit, MAX_LIMIT));
            Path root = SubagentScope.effectiveProjectRoot(workspaceRoot, appId);
            if (!Files.isDirectory(root)) {
                return "未找到匹配内容：项目目录为空";
            }
            String prefix = "";
            if (path != null && !path.isBlank()) {
                Path target = workspaceRoot.resolveInsideProject(root, path.trim());
                if (!Files.exists(target)) {
                    return TOOL_FAILURE_PREFIX + "grep, 错误: 路径不存在 - " + path;
                }
                prefix = root.relativize(target).toString().replace('\\', '/');
                if (".".equals(prefix)) {
                    prefix = "";
                }
            }
            GlobPattern.Compiled filter = glob == null || glob.isBlank() ? null : GlobPattern.compile(glob);
            CodeIndex.IndexSnapshot snapshot = codeIndex.snapshot(appId);
            List<CodeIndex.IndexedFile> candidates = new ArrayList<>();
            for (CodeIndex.IndexedFile file : snapshot.files()) {
                if (!CodeIndex.underPrefix(file.path(), prefix) || !SubagentScope.isPathAllowed(file.path())) {
                    continue;
                }
                if (filter != null && !filter.matches(file.path())) {
                    continue;
                }
                if (file.size() > MAX_SEARCH_FILE_BYTES) {
                    continue;
                }
                if (!CodeIndex.isTextFile(file.name())) {
                    continue;
                }
                candidates.add(file);
            }
            boolean scanTruncated = candidates.size() > MAX_FILES_SCANNED;
            int scanCount = Math.min(candidates.size(), MAX_FILES_SCANNED);
            int total = 0;
            List<Hit> page = new ArrayList<>();
            for (int fi = 0; fi < scanCount; fi++) {
                CodeIndex.IndexedFile file = candidates.get(fi);
                List<String> lines;
                try {
                    lines = Files.readAllLines(root.resolve(file.path()), StandardCharsets.UTF_8);
                } catch (Exception e) {
                    continue;
                }
                for (int li = 0; li < lines.size(); li++) {
                    String line = lines.get(li);
                    if (!regex.matcher(line).find()) {
                        continue;
                    }
                    int index = total++;
                    if (index < off || index >= off + pageSize) {
                        continue;
                    }
                    List<ContextLine> before = new ArrayList<>();
                    for (int c = Math.max(0, li - ctx); c < li; c++) {
                        before.add(new ContextLine(c + 1, truncateLine(lines.get(c))));
                    }
                    List<ContextLine> after = new ArrayList<>();
                    for (int c = li + 1; c <= Math.min(lines.size() - 1, li + ctx); c++) {
                        after.add(new ContextLine(c + 1, truncateLine(lines.get(c))));
                    }
                    page.add(new Hit(file.path(), li + 1, truncateLine(line), before, after));
                }
            }
            String scope = "pattern=" + pattern + (filter == null ? "" : ", glob=" + glob)
                    + (prefix.isEmpty() ? "" : ", path=" + prefix);
            if (total == 0) {
                String msg = "未找到匹配内容（" + scope + "）。可放宽正则、去掉 glob/path 过滤，或先用 glob 确认文件是否存在。";
                if (scanTruncated) {
                    msg += "\n[注意] 候选文件过多，仅扫描了前 " + scanCount + " 个文件；请用 path/glob 收窄范围。";
                }
                return msg;
            }
            if (page.isEmpty()) {
                return "offset 超出范围：共 " + total + " 条命中（" + scope + "），offset=" + off
                        + "；请把 offset 设为 0-" + Math.max(0, total - 1) + " 之间重新请求。";
            }
            StringBuilder sb = new StringBuilder();
            sb.append("[grep] ").append(scope).append(" 共 ").append(total).append(" 条命中，本页显示第 ")
                    .append(off + 1).append('-').append(off + page.size()).append(" 条：\n");
            for (Hit hit : page) {
                for (ContextLine line : hit.before()) {
                    sb.append(hit.path()).append('-').append(line.lineNo()).append("- ").append(line.text()).append('\n');
                }
                sb.append(hit.path()).append(':').append(hit.lineNo()).append(": ").append(hit.text()).append('\n');
                for (ContextLine line : hit.after()) {
                    sb.append(hit.path()).append('-').append(line.lineNo()).append("- ").append(line.text()).append('\n');
                }
            }
            boolean pageTruncated = off + page.size() < total;
            if (pageTruncated || scanTruncated) {
                sb.append("[结果已截断] ");
                if (pageTruncated) {
                    sb.append("共 ").append(total).append(" 条命中，本页仅显示 ").append(page.size())
                            .append(" 条；继续策略：1) 翻页 offset=").append(off + page.size())
                            .append("；2) 用 path/glob 收窄范围；3) 让正则更精确。");
                }
                if (scanTruncated) {
                    if (pageTruncated) {
                        sb.append(' ');
                    }
                    sb.append("候选文件过多，仅扫描前 ").append(scanCount).append(" 个文件（共 ")
                            .append(candidates.size()).append(" 个）；请用 path/glob 收窄范围。");
                }
            }
            return sb.toString().trim();
        } catch (IllegalArgumentException e) {
            return TOOL_FAILURE_PREFIX + "grep, 错误: " + e.getMessage();
        } catch (Exception e) {
            log.error("grep 执行失败", e);
            return TOOL_FAILURE_PREFIX + "grep, 错误: " + e.getMessage();
        }
    }

    private static String truncateLine(String line) {
        if (line == null) {
            return "";
        }
        String clean = line.endsWith("\r") ? line.substring(0, line.length() - 1) : line;
        if (clean.length() > MAX_LINE_LENGTH) {
            return clean.substring(0, MAX_LINE_LENGTH) + "…（行过长已截断）";
        }
        return clean;
    }

    @Override
    public String getToolName() {
        return "grep";
    }

    @Override
    public String getDisplayName() {
        return "搜索文件内容";
    }

    @Override
    public String generateToolExecutedResult(JSONObject arguments) {
        return "[工具调用] " + getDisplayName() + " pattern=" + arguments.getStr("pattern");
    }
}