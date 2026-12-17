package com.zmt.codemother.agent.prompt;

import org.junit.jupiter.api.BeforeEach;
import org.junit.jupiter.api.Test;

import java.util.HashMap;
import java.util.List;
import java.util.Map;

import static org.junit.jupiter.api.Assertions.assertEquals;
import static org.junit.jupiter.api.Assertions.assertFalse;
import static org.junit.jupiter.api.Assertions.assertNotNull;
import static org.junit.jupiter.api.Assertions.assertThrows;
import static org.junit.jupiter.api.Assertions.assertTrue;

/**
 * 提示词模板仓库：启动期加载、必需段校验、渲染与缺段即失败。
 */
class PromptTemplateRepositoryTest {

    private PromptTemplateRepository repository;

    @BeforeEach
    void setUp() {
        repository = new PromptTemplateRepository();
        repository.init();
    }

    @Test
    void loadsAllRequiredSegmentsWithVersionAndHash() {
        for (String id : PromptTemplateRepository.REQUIRED_IDS) {
            PromptTemplate template = repository.require(id);
            assertNotNull(template.version());
            assertEquals(64, template.hash().length(), id + " 需要 sha256 hash");
            assertFalse(template.content().isBlank(), id + " 内容不能为空");
        }
        assertEquals("1.1.0", repository.require("core").version());
        assertTrue(repository.all().containsKey("task-vue-project"));
    }

    @Test
    void renderReplacesGivenVariablesOnly() {
        String rendered = repository.render("environment", Map.of("codeGenType", "vue_project"));
        assertTrue(rendered.contains("vue_project"));
        assertFalse(rendered.contains("${codeGenType}"));
        // 未提供的占位符原样保留，避免误替换
        String raw = repository.render("environment", Map.of());
        assertEquals(repository.content("environment"), raw);
    }

    @Test
    void missingRequiredSegmentFailsFast() {
        Map<String, PromptTemplate> loaded = new HashMap<>();
        for (String id : PromptTemplateRepository.REQUIRED_IDS) {
            loaded.put(id, repository.require(id));
        }
        loaded.remove("mode-plan");
        IllegalStateException error = assertThrows(IllegalStateException.class,
                () -> PromptTemplateRepository.validateRequired(loaded, PromptTemplateRepository.REQUIRED_IDS));
        assertTrue(error.getMessage().contains("mode-plan"));
    }

    @Test
    void unknownTemplateIsRejected() {
        assertThrows(IllegalStateException.class, () -> repository.require("not-exists"));
    }

    @Test
    void requiredIdsCoverFiveSystemSegmentsAndModes() {
        assertEquals(List.of("core", "environment", "memory", "skills-catalog", "mode-react", "mode-plan"),
                PromptTemplateRepository.REQUIRED_IDS.subList(0, 6));
    }
}
