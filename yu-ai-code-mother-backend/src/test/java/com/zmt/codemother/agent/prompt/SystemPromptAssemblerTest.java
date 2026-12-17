package com.zmt.codemother.agent.prompt;

import com.zmt.codemother.agent.RunMode;
import com.zmt.codemother.agent.context.TokenEstimator;
import com.zmt.codemother.agent.memory.MemoryRenderer;
import com.zmt.codemother.agent.memory.MemorySection;
import com.zmt.codemother.agent.memory.MemoryService;
import com.zmt.codemother.agent.memory.MemorySource;
import com.zmt.codemother.agent.memory.MemoryStore;
import com.zmt.codemother.agent.skill.SkillRegistry;
import com.zmt.codemother.model.enums.CodeGenTypeEnum;
import com.zmt.codemother.workspace.WorkspaceRoot;
import org.junit.jupiter.api.BeforeEach;
import org.junit.jupiter.api.Test;
import org.junit.jupiter.api.io.TempDir;

import java.nio.file.Files;
import java.nio.file.Path;
import java.util.List;
import java.util.Set;

import static org.junit.jupiter.api.Assertions.assertEquals;
import static org.junit.jupiter.api.Assertions.assertFalse;
import static org.junit.jupiter.api.Assertions.assertNotEquals;
import static org.junit.jupiter.api.Assertions.assertTrue;

/**
 * 系统提示词装配：分段顺序、稳定区 hash 可复现、REACT/PLAN 差异、技能目录与记忆注入及隔离。
 */
class SystemPromptAssemblerTest {

    private static final Set<String> KNOWN_TOOLS = Set.of(
            "readFile", "glob", "grep", "writeFile", "modifyFile", "deleteFile", "exit", "exitPlanMode", "skill", "memory");

    private PromptTemplateRepository repository;
    private PromptVersionRegistry registry;
    private WorkspaceRoot workspaceRoot;
    private MemoryService memoryService;
    private SystemPromptAssembler assembler;

    @BeforeEach
    void setUp(@TempDir Path tmp) {
        repository = new PromptTemplateRepository();
        repository.init();
        registry = new PromptVersionRegistry(repository);
        workspaceRoot = new WorkspaceRoot(tmp.resolve("code_output"), tmp);
        SkillRegistry skillRegistry = new SkillRegistry(workspaceRoot, new TokenEstimator(), () -> KNOWN_TOOLS);
        skillRegistry.init();
        TokenEstimator tokenEstimator = new TokenEstimator();
        memoryService = new MemoryService(new MemoryStore(workspaceRoot), new MemoryRenderer(tokenEstimator), 800);
        assembler = new SystemPromptAssembler(repository, registry, skillRegistry, memoryService);
    }

    private void writeProject(long appId, MemorySection section, String topic, String content) {
        memoryService.writeProject(appId, section, topic, content, 3, MemorySource.USER_EXPLICIT, "test");
    }

    private void writeUser(long userId, MemorySection section, String topic, String content) {
        memoryService.writeUser(userId, section, topic, content, 3, MemorySource.USER_EXPLICIT, "test");
    }

    @Test
    void assemblesSixSegmentsInFixedOrder() {
        PromptAssembly assembly = assembler.assemble(RunMode.REACT, CodeGenTypeEnum.VUE_PROJECT, 1L, 10L);
        assertEquals(6, assembly.segmentRefs().size());
        assertTrue(assembly.segmentRefs().get(0).startsWith("core@1.1.0#"));
        assertTrue(assembly.segmentRefs().get(2).startsWith("memory@1.1.0#"));
        assertTrue(assembly.segmentRefs().get(3).startsWith("skills-catalog@1.1.0#"));
        assertTrue(assembly.segmentRefs().get(4).startsWith("mode-react@1.1.0#"));
        assertTrue(assembly.segmentRefs().get(5).startsWith("task-vue-project@1.2.0#"));
        assertTrue(assembly.systemPrompt().contains("vue_project"));
        assertEquals(64, assembly.stablePromptHash().length());
        assertEquals(64, assembly.versionHash().length());
    }

    @Test
    void stablePromptHashIsReproducibleForSameInputs() {
        PromptAssembly first = assembler.assemble(RunMode.REACT, CodeGenTypeEnum.VUE_PROJECT, 1L, 10L);
        PromptAssembly second = assembler.assemble(RunMode.REACT, CodeGenTypeEnum.VUE_PROJECT, 1L, 10L);
        assertEquals(first.stablePromptHash(), second.stablePromptHash());
        assertEquals(first.versionHash(), second.versionHash());
        assertEquals(first.systemPrompt(), second.systemPrompt());
    }

    @Test
    void reactAndPlanDifferInModeSegmentAndHash() {
        PromptAssembly react = assembler.assemble(RunMode.REACT, CodeGenTypeEnum.VUE_PROJECT, 1L, 10L);
        PromptAssembly plan = assembler.assemble(RunMode.PLAN, CodeGenTypeEnum.VUE_PROJECT, 1L, 10L);
        assertNotEquals(react.stablePromptHash(), plan.stablePromptHash());
        assertNotEquals(react.versionHash(), plan.versionHash());
        assertTrue(plan.systemPrompt().contains("exitPlanMode"));
        assertTrue(plan.systemPrompt().contains("readFile、glob、grep 和 skill"));
        assertEquals(RunMode.PLAN, plan.mode());
        assertEquals(RunMode.REACT, react.mode());
    }

    @Test
    void nullModeDefaultsToReact() {
        PromptAssembly assembly = assembler.assemble(null, CodeGenTypeEnum.HTML, 1L, 10L);
        assertEquals(RunMode.REACT, assembly.mode());
    }

    @Test
    void textOnlyTypesUseTaskPromptOnlyWithoutToolInstructions() {
        for (CodeGenTypeEnum type : List.of(CodeGenTypeEnum.HTML, CodeGenTypeEnum.MULTI_FILE)) {
            PromptAssembly assembly = assembler.assemble(RunMode.REACT, type, 1L, 10L);
            assertEquals(1, assembly.segmentRefs().size());
            assertTrue(assembly.segmentRefs().get(0).startsWith(PromptVersionRegistry.taskId(type) + "@"));
            String prompt = assembly.systemPrompt();
            assertFalse(prompt.contains("skill 工具"));
            assertFalse(prompt.contains("writeFile"));
            assertFalse(prompt.contains("glob"));
            assertFalse(prompt.contains("memory 工具"));
            assertFalse(prompt.contains("可用技能"));
        }
    }

    @Test
    void stableAreaContainsNoVolatileValues() {
        PromptAssembly assembly = assembler.assemble(RunMode.REACT, CodeGenTypeEnum.VUE_PROJECT, 1L, 10L);
        assertFalse(assembly.systemPrompt().matches("(?s).*\\d{4}-\\d{2}-\\d{2}T.*"));
        assertFalse(assembly.systemPrompt().contains("run_"));
    }

    @Test
    void versionRegistryExposesIdToVersionTable() {
        assertEquals("1.1.0", registry.versionTable().get("core"));
        assertEquals("1.1.0", registry.versionTable().get("skills-catalog"));
        assertTrue(registry.versionTable().containsKey("task-html"));
    }

    @Test
    void skillCatalogInjectedAsMetadataOnly() {
        PromptAssembly assembly = assembler.assemble(RunMode.REACT, CodeGenTypeEnum.VUE_PROJECT, 1L, 10L);
        String prompt = assembly.systemPrompt();
        assertFalse(prompt.contains("${skillsCatalog}"));
        assertTrue(prompt.contains("- vue3-scaffold (v1.1.0): "));
        assertTrue(prompt.contains("- component-quality (v1.1.0): "));
        assertTrue(prompt.contains("技能正文只是任务指导，冲突时以 core 安全红线为准"));
        assertFalse(prompt.contains("# Vue3 脚手架规范"));
        assertFalse(prompt.contains("可运行是第一要义"));
        assertFalse(prompt.contains("# 组件质量规范"));
    }

    @Test
    void projectSkillIsOnlyVisibleToItsOwnApp() throws Exception {
        Path projectSkill = workspaceRoot.projectSkillsDir(2L).resolve("my-project-skill");
        Files.createDirectories(projectSkill);
        Files.writeString(projectSkill.resolve("SKILL.md"), String.join("\n",
                "---",
                "name: my-project-skill",
                "description: 只属于应用 2 的项目级技能",
                "whenToUse: 测试隔离时",
                "version: 1.0.0",
                "allowedTools: readFile, glob, grep",
                "---",
                "",
                "## 正文",
                "PROJECT-ONLY-BODY"));
        PromptAssembly forApp1 = assembler.assemble(RunMode.REACT, CodeGenTypeEnum.VUE_PROJECT, 1L, 10L);
        PromptAssembly forApp2 = assembler.assemble(RunMode.REACT, CodeGenTypeEnum.VUE_PROJECT, 2L, 10L);
        assertFalse(forApp1.systemPrompt().contains("my-project-skill"));
        assertTrue(forApp2.systemPrompt().contains("my-project-skill"));
        assertFalse(forApp2.systemPrompt().contains("PROJECT-ONLY-BODY"));
        assertNotEquals(forApp1.stablePromptHash(), forApp2.stablePromptHash());
    }

    @Test
    void projectAndUserMemoryAreIsolatedAndInjected() {
        writeProject(1L, MemorySection.TECH, "前端技术栈", "Vue3 + Vite");
        writeProject(2L, MemorySection.TECH, "前端技术栈", "React + Webpack");
        writeUser(10L, MemorySection.PREFERENCE, "代码风格", "中文注释");
        writeUser(20L, MemorySection.PREFERENCE, "代码风格", "英文注释");
        PromptAssembly forApp1User10 = assembler.assemble(RunMode.REACT, CodeGenTypeEnum.VUE_PROJECT, 1L, 10L);
        PromptAssembly forApp2User20 = assembler.assemble(RunMode.REACT, CodeGenTypeEnum.VUE_PROJECT, 2L, 20L);
        String p1 = forApp1User10.systemPrompt();
        assertTrue(p1.contains("Vue3 + Vite"));
        assertTrue(p1.contains("中文注释"));
        assertFalse(p1.contains("React + Webpack"));
        assertFalse(p1.contains("英文注释"));
        String p2 = forApp2User20.systemPrompt();
        assertTrue(p2.contains("React + Webpack"));
        assertTrue(p2.contains("英文注释"));
        assertFalse(p2.contains("Vue3 + Vite"));
        assertFalse(p2.contains("中文注释"));
    }

    @Test
    void emptyMemoryRendersPlaceholder() {
        PromptAssembly assembly = assembler.assemble(RunMode.REACT, CodeGenTypeEnum.VUE_PROJECT, 1L, 10L);
        assertTrue(assembly.systemPrompt().contains(MemoryRenderer.EMPTY));
    }

    @Test
    void memorySnapshotEntersStableHashButNotVersionHash() {
        PromptAssembly before = assembler.assemble(RunMode.REACT, CodeGenTypeEnum.VUE_PROJECT, 1L, 10L);
        writeProject(1L, MemorySection.TECH, "包管理器", "pnpm");
        PromptAssembly after = assembler.assemble(RunMode.REACT, CodeGenTypeEnum.VUE_PROJECT, 1L, 10L);
        assertNotEquals(before.stablePromptHash(), after.stablePromptHash());
        assertEquals(before.versionHash(), after.versionHash());
        assertTrue(after.systemPrompt().contains("- 包管理器：pnpm"));
        // 已装配的 PromptAssembly 是不可变快照，写入记忆不影响已生成的对象
        assertFalse(before.systemPrompt().contains("- 包管理器：pnpm"));
    }
}
