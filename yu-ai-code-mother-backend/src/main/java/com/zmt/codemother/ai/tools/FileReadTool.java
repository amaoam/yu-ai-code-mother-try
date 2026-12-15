package com.zmt.codemother.ai.tools;

import cn.hutool.json.JSONObject;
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

/**
 * 文件读取工具
 * 支持 AI 通过工具调用的方式读取文件内容
 */
@Slf4j
@Component
public class FileReadTool extends BaseTool {

    /**
     * workspace 物理边界，统一解析 AI 给出的相对路径
     */
    @Resource
    private WorkspaceRoot workspaceRoot;

    @Tool("读取指定路径的文件内容")
    public String readFile(
            @P("文件的相对路径")
            String relativeFilePath,
            @ToolMemoryId Long appId
    ) {
        try {
            // 路径统一收口到 WorkspaceRoot，绝对路径与 .. 越界会被拒绝
            Path root = workspaceRoot.vueProjectDir(appId);
            Path path = workspaceRoot.resolveInsideProject(root, relativeFilePath);
            if (!Files.exists(path) || !Files.isRegularFile(path)) {
                return "错误：文件不存在或不是文件 - " + relativeFilePath;
            }
            return Files.readString(path);
        } catch (IllegalArgumentException e) {
            // 非法路径（绝对路径 / 越界）：直接拒绝，不读取项目外文件
            String errorMessage = "读取文件失败: " + relativeFilePath + ", " + e.getMessage();
            log.warn(errorMessage);
            return errorMessage;
        } catch (IOException e) {
            String errorMessage = "读取文件失败: " + relativeFilePath + ", 错误: " + e.getMessage();
            log.error(errorMessage, e);
            return errorMessage;
        }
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
        return String.format("[工具调用] %s %s", getDisplayName(), relativeFilePath);
    }
} 