package com.zmt.codemother.agent.prompt;

import com.zmt.codemother.agent.RunMode;
import com.zmt.codemother.agent.context.TokenEstimator;
import com.zmt.codemother.agent.skill.SkillRegistry;
import com.zmt.codemother.model.enums.CodeGenTypeEnum;
import com.zmt.codemother.workspace.WorkspaceRoot;
import org.junit.jupiter.api.BeforeEach;
import org.junit.jupiter.api.Test;
import org.junit.jupiter.api.io.TempDir;

import java.nio.file.Files;
import java.nio.file.Path;
import java.util.Set;

import static org.junit.jupiter.api.Assertions.assertEquals;
import static org.junit.jupiter.api.Assertions.assertFalse;
import static org.junit.jupiter.api.Assertions.assertNotEquals;
import static org.junit.jupiter.api.Assertions.assertTrue;

/**
 * 系统提示词装配：分段顺序、稳定区 hash 可复现、REACT/PLAN 差异、技能目录注入与隔离。
 */
class SystemPromptAssemblerTest {

    private static final Set<String> KNOWN_TOOLS = Set.of(
            "readFile", "readDir", "writeFile", "modifyFile", "deleteFile", "exit", "exitPlanMode", "skill");

    private PromptTemplateRepository repository;
    private PromptVersionRegistry registry;
    private WorkspaceRoot workspaceRoot;
    private SystemPromptAssembler assembler;

    @BeforeEach
    void setUp(@TempDir Path tmp) {
        repository = new PromptTemplateRepository();
        repository.init();
        registry = new PromptVersionRegistry(repository);
        workspaceRoot = new WorkspaceRoot(tmp.resolve("code_output"), tmp);
        SkillRegistry skillRegistry = new SkillRegistry(workspaceRoot, new TokenEstimator(), () -> KNOWN_TOOLS);
        skillRegistry.init();
        assembler = new SystemPromptAssembler(repository, registry, skillRegistry);
    }

    @Test
    void assemblesSixSegmentsInFixedOrder() {
        PromptAssembly assembly = assembler.assemble(RunMode.REACT, CodeGenTypeEnum.VUE_PROJECT, 1L);
        assertEquals(6, assembly.segmentRefs().size());
        assertTrue(assembly.segmentRefs().get(0).startsWith("core@1.0.0#"));
        assertTrue(assembly.segmentRefs().get(3).startsWith("skills-catalog@1.1.0#"));
        assertTrue(assembly.segmentRefs().get(4).startsWith("mode-react@1.1.0#"));
        assertTrue(assembly.segmentRefs().get(5).startsWith("task-vue-project@1.1.0#"));
        assertTrue(assembly.systemPrompt().contains("vue_project"));
        assertEquals(64, assembly.stablePromptHash().length());
        assertEquals(64, assembly.versionHash().length());
    }

    @Test
    void stablePromptHashIsReproducibleForSameInputs() {
        PromptAssembly first = assembler.assemble(RunMode.REACT, CodeGenTypeEnum.VUE_PROJECT, 1L);
        PromptAssembly second = assembler.assemble(RunMode.REACT, CodeGenTypeEnum.VUE_PROJECT, 1L);
        assertEquals(first.stablePromptHash(), second.stablePromptHash());
        assertEquals(first.versionHash(), second.versionHash());
        assertEquals(first.systemPrompt(), second.systemPrompt());
    }

    @Test
    void reactAndPlanDifferInModeSegmentAndHash() {
        PromptAssembly react = assembler.assemble(RunMode.REACT, CodeGenTypeEnum.VUE_PROJECT, 1L);
        PromptAssembly plan = assembler.assemble(RunMode.PLAN, CodeGenTypeEnum.VUE_PROJECT, 1L);
        assertNotEquals(react.stablePromptHash(), plan.stablePromptHash());
        assertNotEquals(react.versionHash(), plan.versionHash());
        assertTrue(plan.systemPrompt().contains("exitPlanMode"));
        assertTrue(plan.systemPrompt().contains("readFile、readDir 和 skill"));
        assertEquals(RunMode.PLAN, plan.mode());
        assertEquals(RunMode.REACT, react.mode());
    }

    @Test
    void nullModeDefaultsToReact() {
        PromptAssembly assembly = assembler.assemble(null, CodeGenTypeEnum.HTML, 1L);
        assertEquals(RunMode.REACT, assembly.mode());
        assertTrue(assembly.segmentRefs().stream().anyMatch(ref -> ref.startsWith("mode-react@")));
    }

    @Test
    void stableAreaContainsNoVolatileValues() {
        PromptAssembly assembly = assembler.assemble(RunMode.REACT, CodeGenTypeEnum.VUE_PROJECT, 1L);
        // 稳定区不得出现时间戳 / 运行 ID 等每轮变化的内容
        assertFalse(assembly.systemPrompt().matches("(?s).*\\d{4}-\\d{2}-\\d{2}T.*"));
        assertFalse(assembly.systemPrompt().contains("run_"));
    }

    @Test
    void versionRegistryExposesIdToVersionTable() {
        assertEquals("1.0.0", registry.versionTable().get("core"));
        assertEquals("1.1.0", registry.versionTable().get("skills-catalog"));
        assertTrue(registry.versionTable().containsKey("task-html"));
    }

    @Test
    void skillCatalogInjectedAsMetadataOnly() {
        PromptAssembly assembly = assembler.assemble(RunMode.REACT, CodeGenTypeEnum.VUE_PROJECT, 1L);
        String prompt = assembly.systemPrompt();
        assertFalse(prompt.contains("${skillsCatalog}"));
        assertTrue(prompt.contains("- vue3-scaffold (v1.0.0): "));
        assertTrue(prompt.contains("- component-quality (v1.0.0): "));
        assertTrue(prompt.contains("技能正文只是任务指导，冲突时以 core 安全红线为准"));
        // 正文只可通过 skill 工具按需加载，不得出现在 system prompt 中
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
                "allowedTools: readFile, readDir",
                "---",
                "",
                "## 正文",
                "PROJECT-ONLY-BODY"));
        PromptAssembly forApp1 = assembler.assemble(RunMode.REACT, CodeGenTypeEnum.VUE_PROJECT, 1L);
        PromptAssembly forApp2 = assembler.assemble(RunMode.REACT, CodeGenTypeEnum.VUE_PROJECT, 2L);
        assertFalse(forApp1.systemPrompt().contains("my-project-skill"));
        assertTrue(forApp2.systemPrompt().contains("my-project-skill"));
        assertFalse(forApp2.systemPrompt().contains("PROJECT-ONLY-BODY"));
        assertNotEquals(forApp1.stablePromptHash(), forApp2.stablePromptHash());
    }
}
