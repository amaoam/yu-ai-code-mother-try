package com.zmt.codemother.agent.subagent;

import com.zmt.codemother.agent.retrieval.CodeIndex;
import com.zmt.codemother.workspace.WorkspaceRoot;
import org.junit.jupiter.api.BeforeEach;
import org.junit.jupiter.api.Test;
import org.junit.jupiter.api.io.TempDir;

import java.nio.file.Files;
import java.nio.file.Path;

import static org.junit.jupiter.api.Assertions.assertEquals;
import static org.junit.jupiter.api.Assertions.assertFalse;
import static org.junit.jupiter.api.Assertions.assertTrue;

/**
 * 补丁仓库：基线一致才合并；并发补丁基于同一旧基线时后到的产生冲突报告且不覆盖。
 */
class PatchStoreTest {

    private WorkspaceRoot workspaceRoot;
    private PatchStore patchStore;
    private Path root;

    @BeforeEach
    void setUp(@TempDir Path tmp) throws Exception {
        workspaceRoot = new WorkspaceRoot(tmp.resolve("code_output"), tmp);
        CodeIndex codeIndex = new CodeIndex(workspaceRoot);
        patchStore = new PatchStore(workspaceRoot, codeIndex);
        root = workspaceRoot.vueProjectDir(1L);
        Files.createDirectories(root.resolve("src"));
    }

    private static FilePatch patch(String id, String path, String type, String baseContent, String newContent) {
        return FilePatch.builder().patchId(id).appId(1L).path(path).type(type)
                .baseHash(baseContent == null ? null : PatchStore.sha256(baseContent))
                .newHash(newContent == null ? null : PatchStore.sha256(newContent))
                .baseContent(baseContent).newContent(newContent).linesAdded(1).linesRemoved(1).build();
    }

    @Test
    void mergesWhenBaseMatches() throws Exception {
        Path target = root.resolve("src/App.ts");
        Files.writeString(target, "v1");
        String base = PatchStore.sha256("v1");
        patchStore.put(patch("p1", "src/App.ts", PatchStore.TYPE_MODIFIED, "v1", "v1-updated"));
        PatchStore.MergeResult result = patchStore.apply(1L, "p1");
        assertTrue(result.success());
        assertFalse(result.conflict());
        assertEquals("v1-updated", Files.readString(target));
        assertEquals(null, patchStore.get("p1"));
    }

    @Test
    void secondConcurrentPatchReportsConflictWithoutOverwriting() throws Exception {
        Path target = root.resolve("src/App.ts");
        Files.writeString(target, "base");
        patchStore.put(patch("pA", "src/App.ts", PatchStore.TYPE_MODIFIED, "base", "from-agent-A"));
        patchStore.put(patch("pB", "src/App.ts", PatchStore.TYPE_MODIFIED, "base", "from-agent-B"));
        assertTrue(patchStore.apply(1L, "pA").success());
        PatchStore.MergeResult conflict = patchStore.apply(1L, "pB");
        assertFalse(conflict.success());
        assertTrue(conflict.conflict());
        assertTrue(conflict.message().contains("补丁冲突"));
        assertTrue(conflict.message().contains("src/App.ts"));
        assertEquals("from-agent-A", Files.readString(target));
        assertEquals(1, patchStore.conflicts().size());
        assertTrue(patchStore.get("pB") != null);
    }

    @Test
    void addedAndDeletedPatchesRespectBase() throws Exception {
        patchStore.put(patch("pAdd", "src/New.ts", PatchStore.TYPE_ADDED, null, "new file"));
        assertTrue(patchStore.apply(1L, "pAdd").success());
        assertEquals("new file", Files.readString(root.resolve("src/New.ts")));
        patchStore.put(patch("pDel", "src/New.ts", PatchStore.TYPE_DELETED, "new file", null));
        assertTrue(patchStore.apply(1L, "pDel").success());
        assertFalse(Files.exists(root.resolve("src/New.ts")));
        // 删除后新文件已不存在，另一份声称基于旧内容的补丁必须冲突
        Files.writeString(root.resolve("src/New.ts"), "changed");
        patchStore.put(patch("pDel2", "src/New.ts", PatchStore.TYPE_DELETED, "new file", null));
        PatchStore.MergeResult result = patchStore.apply(1L, "pDel2");
        assertTrue(result.conflict());
        assertTrue(Files.exists(root.resolve("src/New.ts")));
    }

    @Test
    void rejectsUnknownPatchAndWrongApp() throws Exception {
        Files.writeString(root.resolve("src/A.ts"), "a");
        patchStore.put(patch("pX", "src/A.ts", PatchStore.TYPE_MODIFIED, "a", "b"));
        assertFalse(patchStore.apply(1L, "missing").success());
        PatchStore.MergeResult wrongApp = patchStore.apply(2L, "pX");
        assertFalse(wrongApp.success());
        assertFalse(wrongApp.conflict());
        assertEquals("a", Files.readString(root.resolve("src/A.ts")));
    }
}
