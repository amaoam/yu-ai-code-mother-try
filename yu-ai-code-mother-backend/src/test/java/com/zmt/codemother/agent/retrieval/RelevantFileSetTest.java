package com.zmt.codemother.agent.retrieval;

import com.zmt.codemother.workspace.WorkspaceRoot;
import org.junit.jupiter.api.BeforeEach;
import org.junit.jupiter.api.Test;
import org.junit.jupiter.api.io.TempDir;

import java.nio.file.Files;
import java.nio.file.Path;

import static org.junit.jupiter.api.Assertions.assertEquals;
import static org.junit.jupiter.api.Assertions.assertFalse;
import static org.junit.jupiter.api.Assertions.assertNotNull;
import static org.junit.jupiter.api.Assertions.assertNull;
import static org.junit.jupiter.api.Assertions.assertTrue;

/**
 * B6 RelevantFileSet：任务开始时只给候选路径清单，不含正文，按相关度排序且数量受限。
 */
class RelevantFileSetTest {

    @TempDir
    Path tmp;

    private WorkspaceRoot workspaceRoot;
    private RelevantFileSet relevantFileSet;
    private Path project;

    @BeforeEach
    void setUp() throws Exception {
        workspaceRoot = new WorkspaceRoot(tmp.resolve("code_output"), tmp.resolve("internal"));
        CodeIndex codeIndex = new CodeIndex(workspaceRoot);
        relevantFileSet = new RelevantFileSet(codeIndex);
        project = workspaceRoot.vueProjectDir(200L);
        Files.createDirectories(project.resolve("src/views"));
        Files.createDirectories(project.resolve("src/components"));
        Files.createDirectories(project.resolve("src/utils"));
        Files.writeString(project.resolve("src/views/OrderList.vue"),
                "<template><div>ORDER-LIST-BODY</div></template>\n<script setup>\nconst orders = []\n</script>");
        Files.writeString(project.resolve("src/components/UserCard.vue"),
                "<template><div>USER-CARD-BODY</div></template>");
        Files.writeString(project.resolve("src/utils/format.ts"), "export function formatPrice() {}");
        Files.writeString(project.resolve("src/main.ts"), "import { createApp } from 'vue'; createApp({}).mount('#app')");
        Files.writeString(project.resolve("src/router.ts"), "export const routes = []");
        Files.writeString(project.resolve("src/api/order.ts").normalize().toString().isEmpty() ? project.resolve("src/api.ts") : project.resolve("src/api.ts"),
                "export function fetchOrders() {}");
        for (int i = 0; i < 15; i++) {
            Files.writeString(project.resolve("src/utils/noise" + i + ".ts"), "export const noise" + i + " = " + i + ";");
        }
    }

    @Test
    void ranksOrderListFirstForOrderListTaskAndReturnsPathsOnly() {
        RelevantFileSet.Selection selection = relevantFileSet.select(200L, "给订单列表页面加上搜索功能");
        assertFalse(selection.isEmpty());
        assertEquals("src/views/OrderList.vue", selection.candidates().get(0));
        assertTrue(selection.totalFiles() >= 20);
        assertTrue(selection.candidates().size() <= RelevantFileSet.DEFAULT_LIMIT);
        String hint = relevantFileSet.renderHint(200L, "给订单列表页面加上搜索功能");
        assertNotNull(hint);
        assertTrue(hint.startsWith("[相关文件候选]"));
        assertTrue(hint.contains("不含文件内容"));
        assertTrue(hint.contains("- src/views/OrderList.vue"));
        assertTrue(hint.contains("项目共 " + selection.totalFiles() + " 个文件"));
        assertTrue(hint.contains("≤8"));
        assertFalse(hint.contains("ORDER-LIST-BODY"));
        assertFalse(hint.contains("export function formatPrice"));
    }

    @Test
    void englishIdentifiersMatchComponentsByNameAndSymbol() {
        RelevantFileSet.Selection selection = relevantFileSet.select(200L, "modify UserCard and fetchOrders");
        assertTrue(selection.candidates().contains("src/components/UserCard.vue"));
        assertTrue(selection.candidates().contains("src/api.ts"));
        int userCardIndex = selection.candidates().indexOf("src/components/UserCard.vue");
        assertEquals(0, userCardIndex, "精确匹配文件名的候选应排最前");
    }

    @Test
    void candidateCountIsBoundedByLimitAndEmptyTaskReturnsNoHint() {
        RelevantFileSet.Selection limited = relevantFileSet.select(200L, "order UserCard format main router noise", 2);
        assertEquals(2, limited.candidates().size());
        assertNull(relevantFileSet.renderHint(200L, "   "));
        assertNull(relevantFileSet.renderHint(999L, "订单列表"));
        RelevantFileSet.Selection noMatch = relevantFileSet.select(200L, "zzzzzzNotExistingWord");
        assertTrue(noMatch.isEmpty());
        assertNull(relevantFileSet.renderHint(200L, "zzzzzzNotExistingWord"));
    }

    @Test
    void tokensSplitCamelCaseAndFilterStopWords() {
        assertTrue(RelevantFileSet.tokens("modify UserListPanel").contains("user"));
        assertTrue(RelevantFileSet.tokens("modify UserListPanel").contains("list"));
        assertTrue(RelevantFileSet.tokens("modify UserListPanel").contains("panel"));
        assertFalse(RelevantFileSet.tokens("modify UserListPage").contains("page"), "停用词 page 应被过滤");
        assertFalse(RelevantFileSet.tokens("please modify").contains("please"));
        assertFalse(RelevantFileSet.tokens("please modify").contains("modify"));
        assertTrue(RelevantFileSet.tokens("用户登录").contains("login"));
    }
}
