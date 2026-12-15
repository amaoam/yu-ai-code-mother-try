package com.zmt.codemother.agent.prompt;

import com.zmt.codemother.agent.RunMode;
import com.zmt.codemother.model.enums.CodeGenTypeEnum;
import org.junit.jupiter.api.BeforeEach;
import org.junit.jupiter.api.Test;

import static org.junit.jupiter.api.Assertions.assertEquals;
import static org.junit.jupiter.api.Assertions.assertFalse;
import static org.junit.jupiter.api.Assertions.assertNotEquals;
import static org.junit.jupiter.api.Assertions.assertTrue;

/**
 * 系统提示词装配：分段顺序、稳定区 hash 可复现、REACT/PLAN 差异。
 */
class SystemPromptAssemblerTest {

    private PromptTemplateRepository repository;
    private PromptVersionRegistry registry;
    private SystemPromptAssembler assembler;

    @BeforeEach
    void setUp() {
        repository = new PromptTemplateRepository();
        repository.init();
        registry = new PromptVersionRegistry(repository);
        assembler = new SystemPromptAssembler(repository, registry);
    }

    @Test
    void assemblesSixSegmentsInFixedOrder() {
        PromptAssembly assembly = assembler.assemble(RunMode.REACT, CodeGenTypeEnum.VUE_PROJECT);
        assertEquals(6, assembly.segmentRefs().size());
        assertTrue(assembly.segmentRefs().get(0).startsWith("core@1.0.0#"));
        assertTrue(assembly.segmentRefs().get(4).startsWith("mode-react@"));
        assertTrue(assembly.segmentRefs().get(5).startsWith("task-vue-project@"));
        assertTrue(assembly.systemPrompt().contains("vue_project"));
        assertEquals(64, assembly.stablePromptHash().length());
        assertEquals(64, assembly.versionHash().length());
    }

    @Test
    void stablePromptHashIsReproducibleForSameInputs() {
        PromptAssembly first = assembler.assemble(RunMode.REACT, CodeGenTypeEnum.VUE_PROJECT);
        PromptAssembly second = assembler.assemble(RunMode.REACT, CodeGenTypeEnum.VUE_PROJECT);
        assertEquals(first.stablePromptHash(), second.stablePromptHash());
        assertEquals(first.versionHash(), second.versionHash());
        assertEquals(first.systemPrompt(), second.systemPrompt());
    }

    @Test
    void reactAndPlanDifferInModeSegmentAndHash() {
        PromptAssembly react = assembler.assemble(RunMode.REACT, CodeGenTypeEnum.VUE_PROJECT);
        PromptAssembly plan = assembler.assemble(RunMode.PLAN, CodeGenTypeEnum.VUE_PROJECT);
        assertNotEquals(react.stablePromptHash(), plan.stablePromptHash());
        assertNotEquals(react.versionHash(), plan.versionHash());
        assertTrue(plan.systemPrompt().contains("exitPlanMode"));
        assertEquals(RunMode.PLAN, plan.mode());
        assertEquals(RunMode.REACT, react.mode());
    }

    @Test
    void nullModeDefaultsToReact() {
        PromptAssembly assembly = assembler.assemble(null, CodeGenTypeEnum.HTML);
        assertEquals(RunMode.REACT, assembly.mode());
        assertTrue(assembly.segmentRefs().stream().anyMatch(ref -> ref.startsWith("mode-react@")));
    }

    @Test
    void stableAreaContainsNoVolatileValues() {
        PromptAssembly assembly = assembler.assemble(RunMode.REACT, CodeGenTypeEnum.VUE_PROJECT);
        // 稳定区不得出现时间戳 / 运行 ID 等每轮变化的内容
        assertFalse(assembly.systemPrompt().matches("(?s).*\\d{4}-\\d{2}-\\d{2}T.*"));
        assertFalse(assembly.systemPrompt().contains("run_"));
    }

    @Test
    void versionRegistryExposesIdToVersionTable() {
        assertEquals("1.0.0", registry.versionTable().get("core"));
        assertTrue(registry.versionTable().containsKey("task-html"));
    }
}
