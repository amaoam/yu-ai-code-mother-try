package com.zmt.codemother.ai.tools;

import com.zmt.codemother.agent.retrieval.CodeIndex;
import com.zmt.codemother.workspace.WorkspaceRoot;
import org.junit.jupiter.api.BeforeEach;
import org.junit.jupiter.api.Test;
import org.junit.jupiter.api.io.TempDir;

import java.lang.reflect.Field;
import java.nio.file.Files;
import java.nio.file.Path;

import static org.junit.jupiter.api.Assertions.assertEquals;
import static org.junit.jupiter.api.Assertions.assertFalse;
import static org.junit.jupiter.api.Assertions.assertTrue;

/**
 * B6 GrepTool：正则+文件过滤+路径限定+上下文+分页截断提示；文件修改后检索可见新内容。
 */
class GrepToolTest {

    @TempDir
    Path tmp;

    private WorkspaceRoot workspaceRoot;
    private CodeIndex codeIndex;
    private GrepTool tool;
    private Path project;

    @BeforeEach
    void setUp() throws Exception {
        workspaceRoot = new WorkspaceRoot(tmp.resolve("code_output"), tmp.resolve("internal"));
        codeIndex = new CodeIndex(workspaceRoot);
        tool = new GrepTool();
        setField(tool, "workspaceRoot", workspaceRoot);
        setField(tool, "codeIndex", codeIndex);
        project = workspaceRoot.vueProjectDir(1L);
        write("src/views/UserList.vue", String.join("\n",
                "<template>",
                "  <h1>User List</h1>",
                "</template>",
                "<script setup>",
                "const users = ref([])",
                "function loadUsers() { return api.get('/user') }",
                "</script>"));
        write("src/utils/api.ts", String.join("\n",
                "const API_ENDPOINT = '/api'",
                "export function getUser() { return fetch(API_ENDPOINT) }"));
        write("src/utils/userHelper.ts", String.join("\n",
                "export function getUserName() {}",
                "export function formatUser() {}"));
        write("src/utils/change.ts", "export const color = 'blue'");
        write("README.md", String.join("\n", "# User docs", "this user manual has user notes"));
        write("node_modules/pkg/index.js", "function user() { return 'shouldNotMatchIgnored' }");
    }

    private static void setField(Object target, String name, Object value) throws Exception {
        Field field = target.getClass().getDeclaredField(name);
        field.setAccessible(true);
        field.set(target, value);
    }

    private void write(String rel, String content) throws Exception {
        Path path = project.resolve(rel);
        Files.createDirectories(path.getParent());
        Files.writeString(path, content);
    }

    @Test
    void regexMatchReturnsPathLineAndText() {
        String result = tool.grep("loadUsers", null, null, null, null, null, 1L);
        assertTrue(result.startsWith("[grep] pattern=loadUsers 共 1 条命中，本页显示第 1-1 条："), result);
        assertTrue(result.contains("src/views/UserList.vue:6: function loadUsers() { return api.get('/user') }"), result);
    }

    @Test
    void globPathAndCaseInsensitiveFilters() {
        String vueOnly = tool.grep("loadUsers", "*.vue", null, null, null, null, 1L);
        assertTrue(vueOnly.contains("src/views/UserList.vue:6:"), vueOnly);
        String tsOnly = tool.grep("loadUsers", "*.ts", null, null, null, null, 1L);
        assertTrue(tsOnly.startsWith("未找到匹配内容"), tsOnly);
        String underDir = tool.grep("getUser", null, "src/utils", null, null, null, 1L);
        assertTrue(underDir.contains("src/utils/api.ts:2:"), underDir);
        assertTrue(underDir.contains("src/utils/userHelper.ts:1:"), underDir);
        String singleFile = tool.grep("API_ENDPOINT", null, "src/utils/api.ts", null, null, null, 1L);
        assertTrue(singleFile.contains("共 2 条命中"), singleFile);
        assertFalse(singleFile.contains("userHelper.ts"), singleFile);
        String insensitive = tool.grep("(?i)USER LIST", null, "src/views/UserList.vue", null, null, null, 1L);
        assertTrue(insensitive.contains("src/views/UserList.vue:2:   <h1>User List</h1>"), insensitive);
    }

    @Test
    void contextLinesUseDashSeparatorAroundHit() {
        String result = tool.grep("loadUsers", null, "src/views/UserList.vue", 1, null, null, 1L);
        assertTrue(result.contains("src/views/UserList.vue-5- const users = ref([])"), result);
        assertTrue(result.contains("src/views/UserList.vue:6: function loadUsers()"), result);
        assertTrue(result.contains("src/views/UserList.vue-7- </script>"), result);
        int before = result.indexOf("UserList.vue-5-");
        int hit = result.indexOf("UserList.vue:6:");
        int after = result.indexOf("UserList.vue-7-");
        assertTrue(before < hit && hit < after, result);
        String noCtx = tool.grep("loadUsers", null, "src/views/UserList.vue", null, null, null, 1L);
        assertFalse(noCtx.contains("UserList.vue-5-"), noCtx);
    }

    @Test
    void paginationWithOffsetAndTruncationHint() throws Exception {
        String lines = String.join("\n",
                "needle 1", "other", "needle 2", "needle 3", "needle 4", "needle 5", "needle 6",
                "needle 7", "needle 8", "needle 9", "needle 10", "needle 11", "needle 12");
        write("src/utils/many.txt", lines);
        String page1 = tool.grep("needle", null, "src/utils/many.txt", null, null, 5, 1L);
        assertTrue(page1.contains("共 12 条命中，本页显示第 1-5 条"), page1);
        assertTrue(page1.contains("many.txt:1: needle 1"), page1);
        assertTrue(page1.contains("many.txt:5: needle 4"), page1);
        assertTrue(page1.contains("[结果已截断]"), page1);
        assertTrue(page1.contains("offset=5"), page1);
        assertTrue(page1.contains("继续策略"), page1);
        String page2 = tool.grep("needle", null, null, null, 5, 5, 1L);
        assertTrue(page2.contains("本页显示第 6-10 条"), page2);
        assertTrue(page2.contains("offset=10"), page2);
        String page3 = tool.grep("needle", null, null, null, 10, 5, 1L);
        assertTrue(page3.contains("本页显示第 11-12 条"), page3);
        assertFalse(page3.contains("[结果已截断]"), page3);
        String outOfRange = tool.grep("needle", null, null, null, 20, 5, 1L);
        assertTrue(outOfRange.startsWith("offset 超出范围：共 12 条命中"), outOfRange);
        assertTrue(outOfRange.contains("0-11"), outOfRange);
    }

    @Test
    void invalidParametersReturnFailurePrefix() {
        assertTrue(tool.grep("(", null, null, null, null, null, 1L).startsWith("工具执行失败: grep, 错误: 正则表达式无效"));
        assertTrue(tool.grep(" ", null, null, null, null, null, 1L).startsWith("工具执行失败: grep, 错误: pattern 不能为空"));
        assertTrue(tool.grep("user", null, null, 5, null, null, 1L).startsWith("工具执行失败: grep, 错误: contextLines"));
        assertTrue(tool.grep("user", null, null, null, -1, null, 1L).startsWith("工具执行失败: grep, 错误: offset"));
        assertTrue(tool.grep("user", null, "missing-dir", null, null, null, 1L).startsWith("工具执行失败: grep, 错误: 路径不存在"));
    }

    @Test
    void noMatchMessageAndIgnoredDirsAreNotScanned() {
        String none = tool.grep("ZZZ_NOT_EXIST", null, null, null, null, null, 1L);
        assertTrue(none.startsWith("未找到匹配内容（pattern=ZZZ_NOT_EXIST）"), none);
        assertTrue(none.contains("可放宽正则"), none);
        String ignored = tool.grep("shouldNotMatchIgnored", null, null, null, null, null, 1L);
        assertTrue(ignored.startsWith("未找到匹配内容"), ignored);
    }

    @Test
    void longLinesAreTruncatedWithMarker() throws Exception {
        write("src/utils/long.txt", "needle" + "x".repeat(600));
        String result = tool.grep("needle", null, "src/utils/long.txt", null, null, null, 1L);
        assertTrue(result.contains("needle" + "x".repeat(400 - 6) + "…（行过长已截断）"), result);
        assertFalse(result.contains("x".repeat(401)), "超长行应截到 400 字符加标记");
    }

    @Test
    void modifyInvalidatesIndexAndNextSearchSeesNewContent() throws Exception {
        String before = tool.grep("blue", null, "src/utils/change.ts", null, null, null, 1L);
        assertTrue(before.contains("change.ts:1: export const color = 'blue'"), before);
        FileModifyTool modifyTool = new FileModifyTool();
        setField(modifyTool, "workspaceRoot", workspaceRoot);
        setField(modifyTool, "codeIndex", codeIndex);
        assertEquals("文件修改成功: src/utils/change.ts",
                modifyTool.modifyFile("src/utils/change.ts", "'blue'", "'green'", 1L));
        String oldGone = tool.grep("blue", null, "src/utils/change.ts", null, null, null, 1L);
        assertTrue(oldGone.startsWith("未找到匹配内容"), oldGone);
        String newFound = tool.grep("green", null, "src/utils/change.ts", null, null, null, 1L);
        assertTrue(newFound.contains("change.ts:1: export const color = 'green'"), newFound);
        // 直接改磁盘文件（不经过工具显式失效）也依赖指纹刷新看到新内容
        write("src/utils/change.ts", "export const color = 'red'");
        String direct = tool.grep("red", null, "src/utils/change.ts", null, null, null, 1L);
        assertTrue(direct.contains("change.ts:1: export const color = 'red'"), direct);
    }
}