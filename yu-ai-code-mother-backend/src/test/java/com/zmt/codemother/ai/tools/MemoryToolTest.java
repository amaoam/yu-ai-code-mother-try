package com.zmt.codemother.ai.tools;

import com.zmt.codemother.agent.context.TokenEstimator;
import com.zmt.codemother.agent.memory.MemoryEntry;
import com.zmt.codemother.agent.memory.MemoryRenderer;
import com.zmt.codemother.agent.memory.MemoryService;
import com.zmt.codemother.agent.memory.MemoryStatus;
import com.zmt.codemother.agent.memory.MemoryStore;
import com.zmt.codemother.mapper.AppMapper;
import com.zmt.codemother.model.entity.App;
import com.zmt.codemother.workspace.WorkspaceRoot;
import org.junit.jupiter.api.BeforeEach;
import org.junit.jupiter.api.Test;
import org.junit.jupiter.api.io.TempDir;

import java.lang.reflect.Field;
import java.lang.reflect.Proxy;
import java.nio.file.Path;
import java.util.List;

import static org.junit.jupiter.api.Assertions.assertEquals;
import static org.junit.jupiter.api.Assertions.assertFalse;
import static org.junit.jupiter.api.Assertions.assertTrue;

/**
 * 记忆工具单测：project 按 appId 写入、user 按应用归属用户写入、非法入参返回失败前缀。
 */
class MemoryToolTest {

    @TempDir
    Path tmp;

    private MemoryService service;
    private MemoryTool tool;

    @BeforeEach
    void setUp() throws Exception {
        WorkspaceRoot root = new WorkspaceRoot(tmp.resolve("code_output"), tmp);
        service = new MemoryService(new MemoryStore(root), new MemoryRenderer(new TokenEstimator()), 800);
        App app = new App();
        app.setId(1L);
        app.setUserId(100L);
        AppMapper appMapper = (AppMapper) Proxy.newProxyInstance(AppMapper.class.getClassLoader(),
                new Class<?>[]{AppMapper.class}, (proxy, method, args) -> {
                    switch (method.getName()) {
                        case "selectOneById":
                            return Long.valueOf(1L).equals(args[0]) ? app : null;
                        case "toString":
                            return "AppMapperProxy";
                        case "hashCode":
                            return System.identityHashCode(proxy);
                        case "equals":
                            return proxy == args[0];
                        default:
                            return null;
                    }
                });
        tool = new MemoryTool();
        setField(tool, "memoryService", service);
        setField(tool, "appMapper", appMapper);
    }

    private static void setField(Object target, String name, Object value) throws Exception {
        Field field = target.getClass().getDeclaredField(name);
        field.setAccessible(true);
        field.set(target, value);
    }

    @Test
    void projectMemoryWrittenAndNewConclusionSupersedesOld() {
        String first = tool.memory("project", "tech", "前端技术栈", "React + Webpack", 4, 1L);
        assertTrue(first.startsWith("已写入项目记忆: 技术栈与约定/前端技术栈"));
        String second = tool.memory("project", "tech", "前端技术栈", "Vue3 + Vite", 4, 1L);
        assertTrue(second.startsWith("已写入项目记忆: 技术栈与约定/前端技术栈"));
        List<MemoryEntry> entries = service.listProject(1L);
        assertEquals(2, entries.size());
        assertEquals(1, entries.stream().filter(e -> e.getStatus() == MemoryStatus.SUPERSEDED).count());
        String prompt = service.projectMemoryText(1L);
        assertTrue(prompt.contains("Vue3 + Vite"));
        assertFalse(prompt.contains("React + Webpack"));
    }

    @Test
    void userPreferenceWrittenUnderAppOwner() {
        String result = tool.memory("user", "preference", "代码风格", "中文注释", null, 1L);
        assertTrue(result.startsWith("已写入用户偏好: 用户偏好/代码风格"));
        assertEquals(1, service.listUser(100L).size());
        assertTrue(service.userMemoryText(100L).contains("中文注释"));
        assertTrue(service.listProject(1L).isEmpty());
    }

    @Test
    void invalidArgumentsReturnFailurePrefix() {
        String badScope = tool.memory("global", "tech", "主题", "内容", 3, 1L);
        assertTrue(badScope.startsWith(BaseTool.TOOL_FAILURE_PREFIX));
        assertTrue(badScope.contains("memory"));
        String badSection = tool.memory("user", "tech", "主题", "内容", 3, 1L);
        assertTrue(badSection.startsWith(BaseTool.TOOL_FAILURE_PREFIX));
        String missingApp = tool.memory("user", "preference", "主题", "内容", 3, 999L);
        assertTrue(missingApp.startsWith(BaseTool.TOOL_FAILURE_PREFIX));
        assertTrue(missingApp.contains("应用不存在"));
        assertTrue(service.listProject(1L).isEmpty());
    }

    @Test
    void executedResultSummaryContainsScopeAndSection() {
        cn.hutool.json.JSONObject args = new cn.hutool.json.JSONObject();
        args.set("scope", "project");
        args.set("section", "tech");
        args.set("topic", "前端技术栈");
        assertEquals("[工具调用] 保存记忆 project/tech 前端技术栈", tool.generateToolExecutedResult(args));
        assertEquals("memory", tool.getToolName());
        assertEquals("保存记忆", tool.getDisplayName());
    }
}
