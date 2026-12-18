package com.zmt.codemother.agent.subagent;

import com.zmt.codemother.workspace.WorkspaceRoot;
import org.junit.jupiter.api.BeforeEach;
import org.junit.jupiter.api.Test;
import org.junit.jupiter.api.io.TempDir;

import java.lang.reflect.Field;
import java.nio.file.Files;
import java.nio.file.Path;
import java.util.List;

import static org.junit.jupiter.api.Assertions.assertEquals;
import static org.junit.jupiter.api.Assertions.assertFalse;
import static org.junit.jupiter.api.Assertions.assertNotNull;
import static org.junit.jupiter.api.Assertions.assertNull;
import static org.junit.jupiter.api.Assertions.assertThrows;
import static org.junit.jupiter.api.Assertions.assertTrue;

/**
 * 子代理定义注册表：内置定义加载、frontmatter 解析、项目级覆盖与非法定义校验。
 */
class SubagentDefinitionRegistryTest {

    private SubagentDefinitionRegistry registry;
    private WorkspaceRoot workspaceRoot;

    @BeforeEach
    void setUp(@TempDir Path tmp) throws Exception {
        workspaceRoot = new WorkspaceRoot(tmp.resolve("code_output"), tmp);
        registry = new SubagentDefinitionRegistry();
        setField(registry, "workspaceRoot", workspaceRoot);
        registry.init();
    }

    private static void setField(Object target, String name, Object value) throws Exception {
        Field field = target.getClass().getDeclaredField(name);
        field.setAccessible(true);
        field.set(target, value);
    }

    @Test
    void builtinDefinitionsAreLoaded() {
        List<String> names = registry.list(0L).stream().map(SubagentDefinition::name).toList();
        assertTrue(names.contains("explorer"));
        assertTrue(names.contains("reviewer"));
        assertTrue(names.contains("implementer"));
        SubagentDefinition explorer = registry.find(0L, "explorer");
        assertNotNull(explorer);
        assertTrue(explorer.allowedTools().contains("readFile"));
        assertTrue(explorer.allowedTools().contains("grep"));
        assertFalse(explorer.allowedTools().contains("writeFile"));
        assertTrue(explorer.allowedPaths().contains("**"));
        assertEquals(120L, explorer.timeoutSeconds());
        assertTrue(registry.catalog(0L).contains("explorer"));
    }

    @Test
    void parsesFrontmatterFields() {
        String text = String.join("\n",
                "---",
                "description: \"测试定义\"",
                "allowedTools: [readFile, glob]",
                "allowedPaths: src/**, {}",
                "maxTurns: 7",
                "timeout: 2m",
                "tokenBudget: 12345",
                "---",
                "",
                "你是一个测试子代理。");
        SubagentDefinition definition = SubagentDefinitionRegistry.parse("probe.md", text);
        assertEquals("probe", definition.name());
        assertEquals("测试定义", definition.description());
        assertEquals(List.of("readFile", "glob"), definition.allowedTools());
        assertEquals(List.of("src/**", "{}"), definition.allowedPaths());
        assertEquals(7, definition.maxTurns());
        assertEquals(120L, definition.timeoutSeconds());
        assertEquals(12345L, definition.tokenBudget());
        assertEquals("你是一个测试子代理。", definition.systemPrompt());
    }

    @Test
    void appliesDefaultsWhenFieldsMissing() {
        String text = String.join("\n", "---", "description: 只有描述", "---", "正文");
        SubagentDefinition definition = SubagentDefinitionRegistry.parse("defaults.md", text);
        assertEquals(List.of(), definition.allowedTools());
        assertEquals(List.of("**"), definition.allowedPaths());
        assertEquals(12, definition.maxTurns());
        assertEquals(120L, definition.timeoutSeconds());
        assertEquals(30000L, definition.tokenBudget());
    }

    @Test
    void rejectsInvalidDefinitions() {
        assertThrows(IllegalArgumentException.class,
                () -> SubagentDefinitionRegistry.parse("Bad_Name.md", "---\ndescription: x\n---\nbody"));
        assertThrows(IllegalArgumentException.class,
                () -> SubagentDefinitionRegistry.parse("no-front.md", "body only"));
        assertThrows(IllegalArgumentException.class,
                () -> SubagentDefinitionRegistry.parse("empty-body.md", "---\ndescription: x\n---\n"));
        assertThrows(IllegalArgumentException.class,
                () -> SubagentDefinitionRegistry.parse("bad-turns.md",
                        "---\nmaxTurns: zero\n---\nbody"));
    }

    @Test
    void projectDefinitionOverridesBuiltinOnlyForItsApp() throws Exception {
        Path dir = workspaceRoot.metaDir(1L).resolve("agents");
        Files.createDirectories(dir);
        Files.writeString(dir.resolve("explorer.md"), String.join("\n",
                "---",
                "description: 项目定制的探索者",
                "allowedTools: readFile, grep",
                "allowedPaths: src/**",
                "maxTurns: 5",
                "timeout: 30s",
                "tokenBudget: 8000",
                "---",
                "",
                "只允许读 src。"));
        Files.writeString(dir.resolve("broken.md"), "no frontmatter");
        SubagentDefinition custom = registry.find(1L, "explorer");
        assertNotNull(custom);
        assertEquals(5, custom.maxTurns());
        assertEquals(List.of("readFile", "grep"), custom.allowedTools());
        assertEquals(List.of("src/**"), custom.allowedPaths());
        assertEquals("只允许读 src。", custom.systemPrompt());
        assertEquals(12, registry.find(2L, "explorer").maxTurns());
        assertNull(registry.find(1L, "broken"));
        assertNull(registry.find(1L, "no-such-agent"));
    }
}
