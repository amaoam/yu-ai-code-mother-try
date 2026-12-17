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
 * B6 GlobTool：通配符查找、path 限定、忽略规则、截断提示与索引新鲜度。
 */
class GlobToolTest {

    @TempDir
    Path tmp;

    private WorkspaceRoot workspaceRoot;
    private CodeIndex codeIndex;
    private GlobTool tool;
    private Path project;

    @BeforeEach
    void setUp() throws Exception {
        workspaceRoot = new WorkspaceRoot(tmp.resolve("code_output"), tmp.resolve("internal"));
        codeIndex = new CodeIndex(workspaceRoot);
        tool = new GlobTool();
        setField(tool, "workspaceRoot", workspaceRoot);
        setField(tool, "codeIndex", codeIndex);
        project = workspaceRoot.vueProjectDir(1L);
        write("src/views/UserList.vue", "<template/>");
        write("src/views/OrderList.vue", "<template/>");
        write("src/components/UserCard.vue", "<template/>");
        write("src/utils/format.ts", "export function format() {}");
        write("src/main.ts", "createApp({})");
        write("README.md", "# demo");
        write("node_modules/pkg/index.js", "export function ignored() {}");
        write("debug.log", "noise");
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
    void fileNamePatternMatchesAcrossDirectoriesAndSkipsIgnored() {
        String result = tool.glob("*.vue", null, null, 1L);
        assertTrue(result.contains("匹配到 3 个文件"), result);
        assertTrue(result.contains("- src/views/UserList.vue"), result);
        assertTrue(result.contains("- src/views/OrderList.vue"), result);
        assertTrue(result.contains("- src/components/UserCard.vue"), result);
        assertFalse(result.contains("node_modules"), result);
        assertFalse(result.contains("debug.log"), result);
    }

    @Test
    void pathPatternAndPathFilterNarrowResults() {
        String ts = tool.glob("src/**/*.ts", null, null, 1L);
        assertTrue(ts.contains("- src/utils/format.ts"), ts);
        assertTrue(ts.contains("- src/main.ts"), ts);
        assertFalse(ts.contains(".vue"), ts);
        String scoped = tool.glob("*.vue", "src/views", null, 1L);
        assertTrue(scoped.contains("匹配到 2 个文件"), scoped);
        assertTrue(scoped.contains("UserList.vue"), scoped);
        assertFalse(scoped.contains("UserCard.vue"), scoped);
        String single = tool.glob("*.vue", "src/components/UserCard.vue", null, 1L);
        assertTrue(single.contains("匹配到 1 个文件"), single);
    }

    @Test
    void noMatchAndEmptyProjectMessages() {
        assertTrue(tool.glob("*.py", null, null, 1L).startsWith("未找到匹配文件: pattern=*.py"));
        assertEquals("项目目录为空，尚无任何文件", tool.glob("*.vue", null, null, 999L));
    }

    @Test
    void invalidArgumentsReturnFailurePrefix() {
        assertTrue(tool.glob(" ", null, null, 1L).startsWith("工具执行失败: glob, 错误:"));
        assertTrue(tool.glob("*.vue", "not-exist", null, 1L).startsWith("工具执行失败: glob, 错误: 路径不存在"));
        assertTrue(tool.glob("*.vue", "../", null, 1L).startsWith("工具执行失败: glob, 错误:"));
    }

    @Test
    void truncationHintListsContinuationStrategies() throws Exception {
        for (int i = 0; i < 15; i++) {
            write("src/many/file" + i + ".js", "export const n = " + i + ";");
        }
        String result = tool.glob("*.js", null, 5, 1L);
        assertTrue(result.contains("匹配到 15 个文件"), result);
        assertTrue(result.contains("[结果已截断] 共 15 个匹配，仅显示前 5 个"), result);
        assertTrue(result.contains("继续策略"), result);
        assertTrue(result.contains("用 path 限定子目录"), result);
        assertEquals(5, result.lines().filter(l -> l.startsWith("- ")).count());
    }

    @Test
    void newFileIsVisibleOnNextSearch() throws Exception {
        assertFalse(tool.glob("*.ts", null, null, 1L).contains("date.ts"));
        write("src/utils/date.ts", "export const now = () => new Date();");
        String after = tool.glob("*.ts", null, null, 1L);
        assertTrue(after.contains("- src/utils/date.ts"), after);
        String reuse = tool.glob("*.ts", null, null, 1L);
        assertTrue(reuse.contains("- src/utils/date.ts"), reuse);
    }
}