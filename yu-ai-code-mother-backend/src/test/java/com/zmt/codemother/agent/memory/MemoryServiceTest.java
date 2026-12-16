package com.zmt.codemother.agent.memory;

import com.zmt.codemother.agent.context.TokenEstimator;
import com.zmt.codemother.exception.BusinessException;
import com.zmt.codemother.workspace.WorkspaceRoot;
import org.junit.jupiter.api.BeforeEach;
import org.junit.jupiter.api.Test;
import org.junit.jupiter.api.io.TempDir;

import java.nio.file.Files;
import java.nio.file.Path;
import java.util.List;

import static org.junit.jupiter.api.Assertions.assertEquals;
import static org.junit.jupiter.api.Assertions.assertFalse;
import static org.junit.jupiter.api.Assertions.assertNotNull;
import static org.junit.jupiter.api.Assertions.assertThrows;
import static org.junit.jupiter.api.Assertions.assertTrue;

/**
 * 记忆服务单测：写入/覆盖/更正/删除、作用域隔离、候选确认与预算裁剪。
 */
class MemoryServiceTest {

    @TempDir
    Path tmp;

    private WorkspaceRoot root;
    private MemoryStore store;
    private MemoryService service;

    @BeforeEach
    void setUp() {
        root = new WorkspaceRoot(tmp.resolve("code_output"), tmp);
        store = new MemoryStore(root);
        service = new MemoryService(store, new MemoryRenderer(new TokenEstimator()), 800);
    }

    private static MemoryEntry find(List<MemoryEntry> entries, String id) {
        return entries.stream().filter(e -> e.getId().equals(id)).findFirst().orElseThrow();
    }

    @Test
    void writeAndCorrectSupersedesOldConclusion() {
        MemoryEntry first = service.writeProject(1L, MemorySection.TECH, "前端技术栈", "React + Webpack", 4,
                MemorySource.USER_EXPLICIT, "api");
        MemoryEntry second = service.writeProject(1L, MemorySection.TECH, "前端技术栈", "Vue3 + Vite", 4,
                MemorySource.USER_EXPLICIT, "api");
        List<MemoryEntry> entries = service.listProject(1L);
        assertEquals(2, entries.size());
        assertEquals(MemoryStatus.SUPERSEDED, find(entries, first.getId()).getStatus());
        assertEquals(second.getId(), find(entries, first.getId()).getSupersededBy());
        assertEquals(MemoryStatus.ACTIVE, find(entries, second.getId()).getStatus());
        String prompt = service.projectMemoryText(1L);
        assertTrue(prompt.contains("Vue3 + Vite"));
        assertFalse(prompt.contains("React + Webpack"));
        assertTrue(Files.exists(root.memoryFile(1L)));
        List<MemoryHistoryRecord> history = service.projectHistory(1L);
        assertTrue(history.stream().anyMatch(h -> "WRITE".equals(h.getAction())));
        assertTrue(history.stream().anyMatch(h -> "SUPERSEDE".equals(h.getAction())));
    }

    @Test
    void correctingWrongConclusionRecoversInOneStep() {
        MemoryEntry wrong = service.writeProject(1L, MemorySection.REQUIREMENT, "数据库", "使用 PostgreSQL", 5,
                MemorySource.USER_EXPLICIT, "api");
        assertTrue(service.projectMemoryText(1L).contains("PostgreSQL"));
        MemoryEntry corrected = service.correctProject(1L, wrong.getId(), "使用 MySQL", 5);
        String prompt = service.projectMemoryText(1L);
        assertFalse(prompt.contains("PostgreSQL"));
        assertTrue(prompt.contains("MySQL"));
        assertEquals(MemoryStatus.SUPERSEDED, find(service.listProject(1L), wrong.getId()).getStatus());
        assertEquals(MemoryStatus.ACTIVE, find(service.listProject(1L), corrected.getId()).getStatus());
        assertEquals(wrong.getId(), corrected.getSupersedes());
        assertEquals("correct:" + wrong.getId(), corrected.getSourceRef());
        List<MemoryHistoryRecord> history = service.projectHistory(1L);
        assertTrue(history.stream().anyMatch(h -> "CORRECT".equals(h.getAction())
                && h.getNote() != null && h.getNote().contains("使用 PostgreSQL")));
    }

    @Test
    void deleteRemovesFromPromptButKeepsHistory() {
        MemoryEntry entry = service.writeProject(1L, MemorySection.PITFALL, "端口占用", "先查 8123 端口", 3,
                MemorySource.USER_EXPLICIT, "api");
        assertTrue(service.projectMemoryText(1L).contains("端口占用"));
        service.deleteProject(1L, entry.getId());
        assertFalse(service.projectMemoryText(1L).contains("端口占用"));
        assertEquals(MemoryStatus.DELETED, find(service.listProject(1L), entry.getId()).getStatus());
        assertTrue(service.projectHistory(1L).stream().anyMatch(h -> "DELETE".equals(h.getAction())));
        // 幂等
        service.deleteProject(1L, entry.getId());
        assertEquals(1, service.projectHistory(1L).stream().filter(h -> "DELETE".equals(h.getAction())).count());
    }

    @Test
    void projectAndUserScopesAreIsolated() {
        service.writeProject(1L, MemorySection.TECH, "前端技术栈", "Vue3", 3, MemorySource.USER_EXPLICIT, "api");
        service.writeProject(2L, MemorySection.TECH, "前端技术栈", "React", 3, MemorySource.USER_EXPLICIT, "api");
        service.writeUser(10L, MemorySection.PREFERENCE, "代码风格", "中文注释", 3, MemorySource.USER_EXPLICIT, "api");
        service.writeUser(20L, MemorySection.PREFERENCE, "代码风格", "英文注释", 3, MemorySource.USER_EXPLICIT, "api");
        assertTrue(service.projectMemoryText(1L).contains("Vue3"));
        assertFalse(service.projectMemoryText(1L).contains("React"));
        assertTrue(service.projectMemoryText(2L).contains("React"));
        assertFalse(service.projectMemoryText(2L).contains("Vue3"));
        assertTrue(service.userMemoryText(10L).contains("中文注释"));
        assertFalse(service.userMemoryText(10L).contains("英文注释"));
        assertTrue(service.userMemoryText(20L).contains("英文注释"));
        assertFalse(service.userMemoryText(20L).contains("中文注释"));
        assertFalse(service.projectMemoryText(1L).contains("中文注释"));
    }

    @Test
    void extractCandidatesWritesPendingAndConfirmActivates() {
        String summary = String.join("\n",
                "## 用户目标",
                "做一个待办应用",
                "## 硬性约束",
                "- 数据库：不要动 user 表",
                "## 技术栈与工程约定",
                "- 后端：Spring Boot 3",
                "## 未完成的待办",
                "- 删除功能");
        int added = service.extractCandidates(7L, "run_9", summary);
        assertEquals(2, added);
        List<MemoryEntry> entries = service.listProject(7L);
        assertEquals(2, entries.size());
        assertTrue(entries.stream().allMatch(e -> e.getStatus() == MemoryStatus.PENDING));
        assertTrue(entries.stream().allMatch(e -> "compaction:run_9".equals(e.getSourceRef())));
        assertTrue(entries.stream().allMatch(e -> e.getSource() == MemorySource.COMPACTION_CANDIDATE));
        // 待确认候选不进提示词
        assertFalse(service.projectMemoryText(7L).contains("Spring Boot 3"));
        // 重复摘要不重复生成
        assertEquals(0, service.extractCandidates(7L, "run_10", summary));
        MemoryEntry requirement = entries.stream()
                .filter(e -> e.getSection() == MemorySection.REQUIREMENT).findFirst().orElseThrow();
        assertEquals("数据库", requirement.getTopic());
        assertEquals("数据库：不要动 user 表", requirement.getContent());
        assertEquals(4, requirement.getImportance());
        // 先写入同主题的生效记忆，确认候选时应覆盖旧结论
        service.writeProject(7L, MemorySection.REQUIREMENT, "数据库", "使用 MySQL", 4,
                MemorySource.USER_EXPLICIT, "api");
        MemoryEntry confirmed = service.confirmProject(7L, requirement.getId());
        assertEquals(MemoryStatus.ACTIVE, confirmed.getStatus());
        String prompt = service.projectMemoryText(7L);
        assertTrue(prompt.contains("不要动 user 表"));
        assertFalse(prompt.contains("使用 MySQL"));
        assertTrue(service.projectHistory(7L).stream().anyMatch(h -> "CONFIRM".equals(h.getAction())));
    }

    @Test
    void rejectCandidateKeepsItOutOfPrompt() {
        service.extractCandidates(8L, "run_1", "## 硬性约束\n- 不要动 user 表");
        MemoryEntry candidate = service.listProject(8L).get(0);
        service.rejectProject(8L, candidate.getId());
        assertEquals(MemoryStatus.REJECTED, find(service.listProject(8L), candidate.getId()).getStatus());
        assertFalse(service.projectMemoryText(8L).contains("不要动 user 表"));
        assertTrue(service.projectHistory(8L).stream().anyMatch(h -> "REJECT".equals(h.getAction())));
        assertThrows(BusinessException.class, () -> service.confirmProject(8L, candidate.getId()));
    }

    @Test
    void writeValidationsRejectBadInput() {
        assertThrows(BusinessException.class, () -> service.writeUser(10L, MemorySection.TECH, "主题", "内容", 3,
                MemorySource.USER_EXPLICIT, "api"));
        assertThrows(BusinessException.class, () -> service.writeProject(1L, MemorySection.PREFERENCE, "主题", "内容",
                3, MemorySource.USER_EXPLICIT, "api"));
        assertThrows(BusinessException.class, () -> service.writeProject(1L, MemorySection.TECH, "主题", "内容", 6,
                MemorySource.USER_EXPLICIT, "api"));
        assertThrows(BusinessException.class, () -> service.writeProject(1L, MemorySection.TECH, "  ", "内容", 3,
                MemorySource.USER_EXPLICIT, "api"));
        assertThrows(BusinessException.class, () -> service.writeProject(1L, MemorySection.TECH, "主题", " ", 3,
                MemorySource.USER_EXPLICIT, "api"));
        assertThrows(BusinessException.class, () -> service.correctProject(1L, "mem_missing", "内容", 3));
    }

    @Test
    void promptRespectsTokenBudgetByDroppingLowImportance() {
        MemoryService small = new MemoryService(store, new MemoryRenderer(new TokenEstimator()), 120);
        for (int i = 0; i < 20; i++) {
            small.writeProject(9L, MemorySection.TECH, "低重要度" + i, "x".repeat(60), 1,
                    MemorySource.USER_EXPLICIT, "api");
        }
        small.writeProject(9L, MemorySection.REQUIREMENT, "核心约束", "必须保留的关键约束", 5,
                MemorySource.USER_EXPLICIT, "api");
        String prompt = small.projectMemoryText(9L);
        assertTrue(prompt.contains("必须保留的关键约束"));
        assertTrue(new TokenEstimator().estimateBaseline(prompt) <= 120);
        assertNotNull(service.userMemoryText(99L));
        assertEquals(MemoryRenderer.EMPTY, service.projectMemoryText(0L));
    }
}
