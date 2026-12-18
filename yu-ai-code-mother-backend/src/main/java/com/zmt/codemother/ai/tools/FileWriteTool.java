package com.zmt.codemother.ai.tools;

import cn.hutool.core.io.FileUtil;
import cn.hutool.json.JSONObject;
import com.zmt.codemother.agent.retrieval.CodeIndex;
import com.zmt.codemother.agent.subagent.SubagentScope;
import com.zmt.codemother.workspace.WorkspaceRoot;
import dev.langchain4j.agent.tool.P;
import dev.langchain4j.agent.tool.Tool;
import dev.langchain4j.agent.tool.ToolMemoryId;
import jakarta.annotation.Resource;
import lombok.extern.slf4j.Slf4j;
import org.springframework.stereotype.Component;

import java.io.IOException;
import java.nio.file.Files;
import java.nio.file.Path;
import java.nio.file.StandardOpenOption;

/**
 * 文件写入工具
 * 支持 AI 通过工具调用的方式写入文件
 */
@Slf4j
@Component
public class FileWriteTool extends BaseTool {

    /**
     * workspace 物理边界，统一解析 AI 给出的相对路径
     */
    @Resource
    private WorkspaceRoot workspaceRoot;

    @Resource
    private CodeIndex codeIndex;

    @Tool("写入文件到指定路径")
    public String writeFile(
            @P("文件的相对路径")
            String relativeFilePath,
            @P("要写入文件的内容")
            String content,
            @ToolMemoryId Long appId
    ) {
        try {
            // 路径统一收口到 WorkspaceRoot，绝对路径与 .. 越界会被拒绝
            Path root = SubagentScope.effectiveProjectRoot(workspaceRoot, appId);
            Path path = workspaceRoot.resolveInsideProject(root, relativeFilePath);
            // 创建父目录（如果不存在）
            Path parentDir = path.getParent();
            if (parentDir != null) {
                Files.createDirectories(parentDir);
            }
            // 写入文件内容
            Files.write(path, content.getBytes(),
                    StandardOpenOption.CREATE,
                    StandardOpenOption.TRUNCATE_EXISTING);
            log.info("成功写入文件: {}", path.toAbsolutePath());
            invalidateIndex(appId);
            // 注意要返回相对路径，不能让 AI 把文件绝对路径返回给用户
            return "文件写入成功: " + relativeFilePath;
        } catch (IllegalArgumentException e) {
            // 非法路径（绝对路径 / 越界）：直接拒绝，不落盘
            String errorMessage = "文件写入失败: " + relativeFilePath + ", " + e.getMessage();
            log.warn(errorMessage);
            return errorMessage;
        } catch (IOException e) {
            String errorMessage = "文件写入失败: " + relativeFilePath + ", 错误: " + e.getMessage();
            log.error(errorMessage, e);
            return errorMessage;
        }
    }

    @Override
    public String getToolName() {
        return "writeFile";
    }

    private void invalidateIndex(Long appId) {
        if (codeIndex != null && appId != null) {
            codeIndex.invalidate(appId);
        }
    }

    @Override
    public String getDisplayName() {
        return "写入文件";
    }

    @Override
    public String generateToolExecutedResult(JSONObject arguments) {
        String relativeFilePath = arguments.getStr("relativeFilePath");
        String suffix = FileUtil.getSuffix(relativeFilePath);
        String content = arguments.getStr("content");
        return String.format("""
                        [工具调用] %s %s
                        ```%s
                        %s
                        ```
                        """, getDisplayName(), relativeFilePath, suffix, content);
    }
}
