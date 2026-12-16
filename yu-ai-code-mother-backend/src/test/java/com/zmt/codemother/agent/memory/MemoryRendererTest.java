package com.zmt.codemother.agent.memory;

import com.zmt.codemother.agent.context.TokenEstimator;
import org.junit.jupiter.api.Test;

import java.time.LocalDateTime;
import java.util.ArrayList;
import java.util.List;

import static org.junit.jupiter.api.Assertions.assertEquals;
import static org.junit.jupiter.api.Assertions.assertFalse;
import static org.junit.jupiter.api.Assertions.assertTrue;

/**
 * 记忆渲染单测：只渲染 ACTIVE、确定顺序、token 预算裁剪、无易变字段。
 */
class MemoryRendererTest {

    private final MemoryRenderer renderer = new MemoryRenderer(new TokenEstimator());

    private static MemoryEntry entry(String id, MemorySection section, String topic, String content, int importance,
                                     MemoryStatus status) {
        return MemoryEntry.builder().id(id).scope(MemoryScope.PROJECT).section(section).topic(topic)
                .content(content).importance(importance).source(MemorySource.USER_EXPLICIT).sourceRef("test")
                .status(status).createdAt(LocalDateTime.now()).updatedAt(LocalDateTime.now()).build();
    }

    @Test
    void rendersOnlyActiveEntriesInDeterministicOrder() {
        List<MemoryEntry> entries = new ArrayList<>();
        entries.add(entry("mem_a", MemorySection.TECH, "前端技术栈", "Vue3", 3, MemoryStatus.ACTIVE));
        entries.add(entry("mem_b", MemorySection.REQUIREMENT, "数据库", "MySQL", 5, MemoryStatus.ACTIVE));
        entries.add(entry("mem_c", MemorySection.TECH, "旧结论", "React", 4, MemoryStatus.SUPERSEDED));
        entries.add(entry("mem_d", MemorySection.TECH, "候选", "Angular", 4, MemoryStatus.PENDING));
        String first = renderer.renderForPrompt(entries, 800);
        String second = renderer.renderForPrompt(entries, 800);
        assertEquals(first, second);
        assertTrue(first.contains("### 技术栈与约定\n- 前端技术栈：Vue3"));
        assertTrue(first.contains("### 用户显式要求\n- 数据库：MySQL"));
        assertTrue(first.indexOf("技术栈与约定") < first.indexOf("用户显式要求"));
        assertFalse(first.contains("React"));
        assertFalse(first.contains("Angular"));
        assertFalse(first.contains("mem_"));
        assertFalse(first.contains("T"));
    }

    @Test
    void returnsPlaceholderWhenNoActiveEntry() {
        assertEquals(MemoryRenderer.EMPTY, renderer.renderForPrompt(List.of(), 800));
        assertEquals(MemoryRenderer.EMPTY, renderer.renderForPrompt(List.of(
                entry("mem_x", MemorySection.TECH, "主题", "内容", 3, MemoryStatus.PENDING)), 800));
        assertEquals(MemoryRenderer.EMPTY, renderer.renderForPrompt(List.of(
                entry("mem_y", MemorySection.TECH, "主题", "内容", 3, MemoryStatus.ACTIVE)), 0));
    }

    @Test
    void budgetKeepsHighImportanceAndDropsLowImportance() {
        List<MemoryEntry> entries = new ArrayList<>();
        for (int i = 0; i < 10; i++) {
            entries.add(entry("mem_low" + i, MemorySection.TECH, "低重要度" + i, "y".repeat(60), 1,
                    MemoryStatus.ACTIVE));
        }
        entries.add(entry("mem_high", MemorySection.REQUIREMENT, "核心约束", "必须保留", 5, MemoryStatus.ACTIVE));
        String prompt = renderer.renderForPrompt(entries, 120);
        assertTrue(prompt.contains("必须保留"));
        assertTrue(new TokenEstimator().estimateBaseline(prompt) <= 120);
        assertTrue(prompt.length() < entries.size() * 70);
    }

    @Test
    void promptLineDedupesTopicAlreadyIncludedInContent() {
        MemoryEntry entry = entry("mem_t", MemorySection.TECH, "数据库", "数据库：不要动 user 表", 4, MemoryStatus.ACTIVE);
        String prompt = renderer.renderForPrompt(List.of(entry), 800);
        assertEquals("### 技术栈与约定\n- 数据库：不要动 user 表", prompt);
    }

    @Test
    void markdownListsActiveAndPending() {
        List<MemoryEntry> entries = List.of(
                entry("mem_active", MemorySection.TECH, "包管理器", "pnpm", 4, MemoryStatus.ACTIVE),
                entry("mem_pending", MemorySection.REQUIREMENT, "数据库", "数据库：不要动 user 表", 4, MemoryStatus.PENDING));
        String md = renderer.renderMarkdown(MemoryScope.PROJECT, 1L, entries);
        assertTrue(md.startsWith("# 项目记忆（1）"));
        assertTrue(md.contains("- 包管理器：pnpm"));
        assertTrue(md.contains("## 待确认候选（来自压缩摘要，确认后才会生效）"));
        assertTrue(md.contains("- [mem_pending] [用户显式要求] 数据库：不要动 user 表"));
        assertFalse(md.contains("[用户显式要求] - 数据库"));
        String userMd = renderer.renderMarkdown(MemoryScope.USER, 10L, List.of());
        assertTrue(userMd.startsWith("# 用户偏好（10）"));
        assertTrue(userMd.contains("（暂无生效记忆）"));
    }
}
