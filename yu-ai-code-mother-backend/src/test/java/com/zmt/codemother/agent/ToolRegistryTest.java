package com.zmt.codemother.agent;

import com.zmt.codemother.ai.tools.BaseTool;
import com.zmt.codemother.ai.tools.ExitPlanModeTool;
import com.zmt.codemother.ai.tools.ExitTool;
import com.zmt.codemother.ai.tools.FileDeleteTool;
import com.zmt.codemother.ai.tools.FileModifyTool;
import com.zmt.codemother.ai.tools.FileReadTool;
import com.zmt.codemother.ai.tools.FileWriteTool;
import com.zmt.codemother.ai.tools.GlobTool;
import com.zmt.codemother.ai.tools.GrepTool;
import com.zmt.codemother.ai.tools.SkillTool;
import com.zmt.codemother.ai.tools.ToolManager;
import dev.langchain4j.agent.tool.ToolSpecification;
import org.junit.jupiter.api.BeforeEach;
import org.junit.jupiter.api.Test;

import java.lang.reflect.Field;
import java.util.Set;
import java.util.stream.Collectors;

import static org.junit.jupiter.api.Assertions.assertEquals;
import static org.junit.jupiter.api.Assertions.assertFalse;
import static org.junit.jupiter.api.Assertions.assertNotNull;
import static org.junit.jupiter.api.Assertions.assertTrue;

/**
 * 工具注册表：PLAN 模式下写类工具不可见，越权工具静态判定为拒绝。
 */
class ToolRegistryTest {

    private ToolRegistry registry;

    @BeforeEach
    void setUp() throws Exception {
        BaseTool[] tools = new BaseTool[]{
                new FileReadTool(), new GlobTool(), new GrepTool(), new FileWriteTool(),
                new FileModifyTool(), new FileDeleteTool(), new ExitTool(), new ExitPlanModeTool(), new SkillTool()};
        ToolManager toolManager = new ToolManager();
        setField(toolManager, "tools", tools);
        toolManager.initTools();
        registry = new ToolRegistry();
        setField(registry, "toolManager", toolManager);
        registry.init();
    }

    private static void setField(Object target, String name, Object value) throws Exception {
        Field field = target.getClass().getDeclaredField(name);
        field.setAccessible(true);
        field.set(target, value);
    }

    private static Set<String> names(java.util.List<ToolSpecification> specs) {
        return specs.stream().map(ToolSpecification::name).collect(Collectors.toSet());
    }

    @Test
    void planModeOnlyExposesReadOnlyToolsAndExitPlanMode() {
        Set<String> plan = names(registry.specifications(RunMode.PLAN));
        assertEquals(Set.of("readFile", "glob", "grep", "skill", "exitPlanMode"), plan);
        assertFalse(plan.contains("writeFile"));
        assertFalse(plan.contains("modifyFile"));
        assertFalse(plan.contains("deleteFile"));
    }

    @Test
    void reactModeExposesWriteToolsButNotExitPlanMode() {
        Set<String> react = names(registry.specifications(RunMode.REACT));
        assertTrue(react.contains("writeFile"));
        assertTrue(react.contains("modifyFile"));
        assertTrue(react.contains("deleteFile"));
        assertTrue(react.contains("readFile"));
        assertTrue(react.contains("glob"));
        assertTrue(react.contains("grep"));
        assertTrue(react.contains("skill"));
        assertFalse(react.contains("exitPlanMode"));
        assertNotNull(registry.executor("writeFile"));
    }

    @Test
    void isAllowedEnforcesModeMatrix() {
        assertTrue(ToolRegistry.isAllowed(RunMode.PLAN, "readFile"));
        assertTrue(ToolRegistry.isAllowed(RunMode.PLAN, "glob"));
        assertTrue(ToolRegistry.isAllowed(RunMode.PLAN, "grep"));
        assertTrue(ToolRegistry.isAllowed(RunMode.PLAN, "exitPlanMode"));
        assertTrue(ToolRegistry.isAllowed(RunMode.PLAN, "skill"));
        assertFalse(ToolRegistry.isAllowed(RunMode.REACT, "exitPlanMode"));
        assertTrue(registry.registeredToolNames().contains("skill"));
        assertTrue(registry.registeredToolNames().contains("writeFile"));
        assertFalse(ToolRegistry.isAllowed(RunMode.PLAN, "writeFile"));
        assertFalse(ToolRegistry.isAllowed(RunMode.PLAN, "deleteFile"));
        assertTrue(ToolRegistry.isAllowed(RunMode.REACT, "writeFile"));
        assertFalse(ToolRegistry.isAllowed(RunMode.REACT, "exitPlanMode"));
    }

    @Test
    void nullModeTreatedAsReact() {
        assertEquals(names(registry.specifications(RunMode.REACT)), names(registry.specifications(null)));
    }

    @Test
    void unknownToolHasNoExecutor() {
        assertEquals(null, registry.executor("noSuchTool"));
    }
}
