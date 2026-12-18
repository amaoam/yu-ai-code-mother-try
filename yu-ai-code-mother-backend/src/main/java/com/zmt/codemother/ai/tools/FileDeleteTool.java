package com.zmt.codemother.ai.tools;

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

/**
 * 文件删除工具
 * 支持 AI 通过工具调用的方式删除文件
 */
@Slf4j
@Component
public class FileDeleteTool extends BaseTool {

    /**
     * workspace 物理边界，统一解析 AI 给出的相对路径
     */
    @Resource
    private WorkspaceRoot workspaceRoot;

    @Resource
    private CodeIndex codeIndex;

    @Tool("删除指定路径的文件")
    public String deleteFile(
            @P("文件的相对路径")
            String relativeFilePath,
            @ToolMemoryId Long appId
    ) {
        try {
            // 路径统一收口到 WorkspaceRoot，绝对路径与 .. 越界会被拒绝
            Path root = SubagentScope.effectiveProjectRoot(workspaceRoot, appId);
            Path path = workspaceRoot.resolveInsideProject(root, relativeFilePath);
            if (!Files.exists(path)) {
                return "警告：文件不存在，无需删除 - " + relativeFilePath;
            }
            if (!Files.isRegularFile(path)) {
                return "错误：指定路径不是文件，无法删除 - " + relativeFilePath;
            }
            // 安全检查：避免删除重要文件
            String fileName = path.getFileName().toString();
            if (isImportantFile(fileName)) {
                return "错误：不允许删除重要文件 - " + fileName;
            }
            Files.delete(path);
            log.info("成功删除文件: {}", path.toAbsolutePath());
            invalidateIndex(appId);
            return "文件删除成功: " + relativeFilePath;
        } catch (IllegalArgumentException e) {
            // 非法路径（绝对路径 / 越界）：直接拒绝，不删除项目外文件
            String errorMessage = "删除文件失败: " + relativeFilePath + ", " + e.getMessage();
            log.warn(errorMessage);
            return errorMessage;
        } catch (IOException e) {
            String errorMessage = "删除文件失败: " + relativeFilePath + ", 错误: " + e.getMessage();
            log.error(errorMessage, e);
            return errorMessage;
        }
    }

    /**
     * 判断是否是重要文件，不允许删除
     */
    private boolean isImportantFile(String fileName) {
        String[] importantFiles = {
                "package.json", "package-lock.json", "yarn.lock", "pnpm-lock.yaml",
                "vite.config.js", "vite.config.ts", "vue.config.js",
                "tsconfig.json", "tsconfig.app.json", "tsconfig.node.json",
                "index.html", "main.js", "main.ts", "App.vue", ".gitignore", "README.md"
        };
        for (String important : importantFiles) {
            if (important.equalsIgnoreCase(fileName)) {
                return true;
            }
        }
        return false;
    }

    @Override
    public String getToolName() {
        return "deleteFile";
    }

    private void invalidateIndex(Long appId) {
        if (codeIndex != null && appId != null) {
            codeIndex.invalidate(appId);
        }
    }

    @Override
    public String getDisplayName() {
        return "删除文件";
    }

    @Override
    public String generateToolExecutedResult(JSONObject arguments) {
        String relativeFilePath = arguments.getStr("relativeFilePath");
        return String.format(" [工具调用] %s %s", getDisplayName(), relativeFilePath);
    }
}
