package com.zmt.codemother.ai.tools;

import com.zmt.codemother.workspace.WorkspaceRoot;
import org.junit.jupiter.api.BeforeEach;
import org.junit.jupiter.api.Test;
import org.junit.jupiter.api.io.TempDir;

import java.lang.reflect.Field;
import java.nio.file.Files;
import java.nio.file.Path;
import java.util.stream.Collectors;
import java.util.stream.IntStream;

import static org.junit.jupiter.api.Assertions.assertEquals;
import static org.junit.jupiter.api.Assertions.assertFalse;
import static org.junit.jupiter.api.Assertions.assertTrue;

/**
 * B6 FileReadTool：小文件原文、大文件引用化、按行范围分段读取与边界校验。
 */
class FileReadToolTest {

    @TempDir
    Path tmp;

    private WorkspaceRoot workspaceRoot;
    private FileReadTool tool;
    private Path project;

    @BeforeEach
    void setUp() throws Exception {
        workspaceRoot = new WorkspaceRoot(tmp.resolve("code_output"), tmp.resolve("internal"));
        tool = new FileReadTool();
        setField(tool, "workspaceRoot", workspaceRoot);
        project = workspaceRoot.vueProjectDir(1L);
        Files.createDirectories(project);
    }

    private static void setField(Object target, String name, Object value) throws Exception {
        Field field = target.getClass().getDeclaredField(name);
        field.setAccessible(true);
        field.set(target, value);
    }

    private Path writeLines(String rel, int count) throws Exception {
        Path path = project.resolve(rel);
        Files.createDirectories(path.getParent());
        String content = IntStream.rangeClosed(1, count)
                .mapToObj(i -> "line-" + i)
                .collect(Collectors.joining("\n"));
        Files.writeString(path, content);
        return path;
    }

    @Test
    void smallFileWithoutRangeReturnsRawContent() throws Exception {
        String content = "hello\nworld\n";
        Files.createDirectories(project.resolve("src"));
        Files.writeString(project.resolve("src/hello.txt"), content);
        assertEquals(content, tool.readFile("src/hello.txt", null, null, 1L));
    }

    @Test
    void largeFileWithoutRangeReturnsReferenceInsteadOfFullContent() throws Exception {
        writeLines("big.txt", 2600);
        String result = tool.readFile("big.txt", null, null, 1L);
        assertTrue(result.startsWith("[文件引用] big.txt"), result);
        assertTrue(result.contains("总行数: 2600"), result);
        assertTrue(result.contains("未返回全文"), result);
        assertTrue(result.contains("startLine=1, endLine=500"), result);
        assertFalse(result.contains("line-1500"), "大文件引用不应注入全文");
    }

    @Test
    void rangedReadReturnsExactSliceAndNextSegmentHint() throws Exception {
        writeLines("notes.txt", 12);
        String result = tool.readFile("notes.txt", 3, 5, 1L);
        assertTrue(result.startsWith("[文件: notes.txt 第 3-5 行 / 共 12 行]"), result);
        assertTrue(result.contains("\nline-3\nline-4\nline-5\n"), result);
        assertFalse(result.contains("line-2"), result);
        assertFalse(result.contains("line-6"), result);
        assertTrue(result.contains("[未到文件末尾：下一段请调用 readFile(relativeFilePath=\"notes.txt\", startLine=6, endLine=12)]"), result);
    }

    @Test
    void readingBeyondEofIsClampedAndNotesRequestedEnd() throws Exception {
        writeLines("notes.txt", 12);
        String result = tool.readFile("notes.txt", 10, 20, 1L);
        assertTrue(result.startsWith("[文件: notes.txt 第 10-12 行 / 共 12 行（请求结束行 20 超出文件末尾，已截到 12）]"), result);
        assertTrue(result.contains("line-12"), result);
        assertTrue(result.endsWith("[已读到文件末尾]"), result);
    }

    @Test
    void rangeLongerThanMaxIsClampedTo500Lines() throws Exception {
        writeLines("big.txt", 2600);
        String result = tool.readFile("big.txt", 1, 2000, 1L);
        assertTrue(result.startsWith("[文件: big.txt 第 1-500 行 / 共 2600 行（请求结束行 2000，每段最多 500 行，已截断）]"), result);
        assertTrue(result.contains("line-1\n"), result);
        assertTrue(result.contains("line-500\n"), result);
        assertFalse(result.contains("\nline-501\n"), result);
        assertTrue(result.contains("startLine=501"), result);
    }

    @Test
    void onlyStartLineDefaultsTo500Lines() throws Exception {
        writeLines("big.txt", 2600);
        String result = tool.readFile("big.txt", 2001, null, 1L);
        assertTrue(result.startsWith("[文件: big.txt 第 2001-2500 行 / 共 2600 行]"), result);
        assertTrue(result.contains("line-2500\n[未到文件末尾"), result);
    }

    @Test
    void invalidRangesReturnFailurePrefix() throws Exception {
        writeLines("notes.txt", 12);
        assertTrue(tool.readFile("notes.txt", 0, 5, 1L).startsWith("工具执行失败: readFile, 错误:"));
        assertTrue(tool.readFile("notes.txt", 99, 100, 1L).startsWith("工具执行失败: readFile, 错误:"));
        assertTrue(tool.readFile("notes.txt", 8, 3, 1L).startsWith("工具执行失败: readFile, 错误:"));
        assertTrue(tool.readFile("notes.txt", null, 0, 1L).startsWith("工具执行失败: readFile, 错误:"));
    }

    @Test
    void emptyFileHandling() throws Exception {
        Files.writeString(project.resolve("empty.txt"), "");
        assertEquals("", tool.readFile("empty.txt", null, null, 1L));
        assertEquals("[文件: empty.txt 第 0-0 行 / 共 0 行（空文件）]", tool.readFile("empty.txt", 1, 10, 1L));
    }

    @Test
    void byteThresholdAloneTriggersReference() throws Exception {
        String longLine = "x".repeat(70_000);
        Files.writeString(project.resolve("wide.txt"), longLine);
        String noRange = tool.readFile("wide.txt", null, null, 1L);
        assertTrue(noRange.startsWith("[文件引用] wide.txt"), noRange);
        assertTrue(noRange.contains("总行数: 1"), noRange);
        assertFalse(noRange.contains(longLine), "超过 64KB 不应注入全文");
        String ranged = tool.readFile("wide.txt", 1, 1, 1L);
        assertTrue(ranged.startsWith("[文件: wide.txt 第 1-1 行 / 共 1 行]"), ranged);
        assertTrue(ranged.contains(longLine), "显式按范围读取应返回该段内容");
    }

    @Test
    void missingFileKeepsOriginalMessage() {
        assertEquals("错误：文件不存在或不是文件 - nope.txt", tool.readFile("nope.txt", null, null, 1L));
    }
}
