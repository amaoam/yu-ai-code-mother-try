package com.zmt.codemother.ai.tools;

import cn.hutool.json.JSONObject;
import com.zmt.codemother.agent.subagent.SubagentScope;
import com.zmt.codemother.workspace.WorkspaceRoot;
import dev.langchain4j.agent.tool.P;
import dev.langchain4j.agent.tool.Tool;
import dev.langchain4j.agent.tool.ToolMemoryId;
import jakarta.annotation.Resource;
import lombok.extern.slf4j.Slf4j;
import org.springframework.stereotype.Component;

import java.io.IOException;
import java.nio.charset.StandardCharsets;
import java.nio.file.Files;
import java.nio.file.Path;
import java.util.Arrays;

/**
 * 文件读取工具：小文件返回全文；大文件返回引用并支持按行范围分段读取。
 */
@Slf4j
@Component
public class FileReadTool extends BaseTool {

    public static final int MAX_INLINE_LINES = 2000;
    public static final int MAX_INLINE_BYTES = 64 * 1024;
    public static final int MAX_RANGE_LINES = 500;
    public static final long MAX_FILE_BYTES = 8L * 1024 * 1024;

    @Resource
    private WorkspaceRoot workspaceRoot;

    @Tool("读取指定路径的文件内容。小文件直接返回全文；大文件（超过 2000 行或 64KB）不返回全文，只返回文件引用与分段读取提示，此时请用 startLine/endLine 按行范围读取（每段最多 500 行，从 1 开始、含首尾）。")
    public String readFile(
            @P("文件的相对路径")
            String relativeFilePath,
            @P(value = "可选：起始行号（从 1 开始，包含该行）；不传时从头读取小文件或返回大文件引用", required = false)
            Integer startLine,
            @P(value = "可选：结束行号（包含该行）；只传 startLine 时默认读取 500 行", required = false)
            Integer endLine,
            @ToolMemoryId Long appId
    ) {
        try {
            Path root = SubagentScope.effectiveProjectRoot(workspaceRoot, appId);
            Path path = workspaceRoot.resolveInsideProject(root, relativeFilePath);
            if (!Files.exists(path) || !Files.isRegularFile(path)) {
                return "错误：文件不存在或不是文件 - " + relativeFilePath;
            }
            long size = Files.size(path);
            if (size > MAX_FILE_BYTES) {
                return TOOL_FAILURE_PREFIX + "readFile, 错误: 文件过大（" + (size / 1024) + " KB，上限 "
                        + (MAX_FILE_BYTES / 1024) + " KB）- " + relativeFilePath;
            }
            boolean ranged = startLine != null || endLine != null;
            String content = Files.readString(path, StandardCharsets.UTF_8);
            String[] lines = splitLines(content);
            int total = lines.length;
            if (!ranged) {
                if (size > MAX_INLINE_BYTES || total > MAX_INLINE_LINES) {
                    return largeFileReference(relativeFilePath, total, size);
                }
                return content;
            }
            int start = startLine == null ? 1 : startLine;
            if (start < 1) {
                return TOOL_FAILURE_PREFIX + "readFile, 错误: startLine 必须 >= 1 - " + relativeFilePath;
            }
            if (total == 0) {
                return "[文件: " + relativeFilePath + " 第 0-0 行 / 共 0 行（空文件）]";
            }
            if (start > total) {
                return TOOL_FAILURE_PREFIX + "readFile, 错误: startLine=" + start + " 超出文件总行数 " + total + " - " + relativeFilePath;
            }
            int requestedEnd = endLine == null ? Math.min(total, start + MAX_RANGE_LINES - 1) : endLine;
            if (requestedEnd < start) {
                return TOOL_FAILURE_PREFIX + "readFile, 错误: endLine(" + requestedEnd + ") 不能小于 startLine(" + start + ") - " + relativeFilePath;
            }
            int end = requestedEnd;
            boolean clamped = false;
            boolean beyondEof = endLine != null && endLine > total;
            if (end > total) {
                end = total;
            }
            if (end - start + 1 > MAX_RANGE_LINES) {
                end = start + MAX_RANGE_LINES - 1;
                clamped = true;
            }
            StringBuilder sb = new StringBuilder();
            sb.append("[文件: ").append(relativeFilePath).append(" 第 ").append(start).append('-').append(end)
                    .append(" 行 / 共 ").append(total).append(" 行");
            if (clamped) {
                sb.append("（请求结束行 ").append(requestedEnd).append("，每段最多 ").append(MAX_RANGE_LINES).append(" 行，已截断）");
            }
            if (beyondEof) {
                sb.append("（请求结束行 ").append(endLine).append(" 超出文件末尾，已截到 ").append(total).append("）");
            }
            sb.append("]\n");
            for (int i = start - 1; i < end; i++) {
                sb.append(lines[i]);
                if (i < end - 1) {
                    sb.append('\n');
                }
            }
            if (end < total) {
                sb.append("\n[未到文件末尾：下一段请调用 readFile(relativeFilePath=\"").append(relativeFilePath)
                        .append("\", startLine=").append(end + 1).append(", endLine=")
                        .append(Math.min(total, end + MAX_RANGE_LINES)).append(")]");
            } else {
                sb.append("\n[已读到文件末尾]");
            }
            return sb.toString();
        } catch (IllegalArgumentException e) {
            String errorMessage = "读取文件失败: " + relativeFilePath + ", " + e.getMessage();
            log.warn(errorMessage);
            return errorMessage;
        } catch (IOException e) {
            String errorMessage = "读取文件失败: " + relativeFilePath + ", 错误: " + e.getMessage();
            log.error(errorMessage, e);
            return errorMessage;
        }
    }

    private String largeFileReference(String relativeFilePath, int totalLines, long size) {
        return "[文件引用] " + relativeFilePath + "\n"
                + "总行数: " + totalLines + "，大小: " + Math.max(1, size / 1024) + " KB\n"
                + "未返回全文：文件超过内联阈值（" + MAX_INLINE_LINES + " 行或 " + (MAX_INLINE_BYTES / 1024)
                + " KB），完整内容未注入上下文。\n"
                + "继续策略：调用 readFile(relativeFilePath=\"" + relativeFilePath + "\", startLine=1, endLine="
                + Math.min(totalLines, MAX_RANGE_LINES) + ") 分段读取，每段最多 " + MAX_RANGE_LINES
                + " 行，按返回头部的「第 X-Y 行 / 共 N 行」继续翻页。";
    }

    private static String[] splitLines(String content) {
        if (content == null || content.isEmpty()) {
            return new String[0];
        }
        String normalized = content.replace("\r\n", "\n").replace('\r', '\n');
        String[] lines = normalized.split("\n", -1);
        int len = lines.length;
        if (len > 0 && lines[len - 1].isEmpty()) {
            len--;
        }
        return len == lines.length ? lines : Arrays.copyOf(lines, len);
    }

    @Override
    public String getToolName() {
        return "readFile";
    }

    @Override
    public String getDisplayName() {
        return "读取文件";
    }

    @Override
    public String generateToolExecutedResult(JSONObject arguments) {
        String relativeFilePath = arguments.getStr("relativeFilePath");
        String start = arguments.getStr("startLine");
        String end = arguments.getStr("endLine");
        if (start != null || end != null) {
            return String.format("[工具调用] %s %s（第 %s-%s 行）", getDisplayName(), relativeFilePath,
                    start == null ? "1" : start, end == null ? "自动" : end);
        }
        return String.format("[工具调用] %s %s", getDisplayName(), relativeFilePath);
    }
}