package com.zmt.codemother.workspace;

import org.junit.jupiter.api.Test;
import org.junit.jupiter.api.io.TempDir;

import java.nio.file.Path;

import static org.junit.jupiter.api.Assertions.assertEquals;
import static org.junit.jupiter.api.Assertions.assertFalse;
import static org.junit.jupiter.api.Assertions.assertThrows;
import static org.junit.jupiter.api.Assertions.assertTrue;

/**
 * workspace 物理边界单测：目录命名约定与路径越界拦截。
 */
class WorkspaceRootTest {

    @TempDir
    Path tempDir;

    private WorkspaceRoot root() {
        return new WorkspaceRoot(tempDir.resolve("projects"), tempDir.resolve("internal"));
    }

    @Test
    void projectDirsFollowNamingConvention() {
        WorkspaceRoot root = root();
        assertEquals(tempDir.resolve("projects").resolve("12").toAbsolutePath().normalize(), root.projectDir(12L));
        assertEquals(tempDir.resolve("projects").resolve("vue_project_12").toAbsolutePath().normalize(), root.vueProjectDir(12L));
        assertEquals(tempDir.resolve("internal").resolve(".meta").resolve("12").toAbsolutePath().normalize(), root.metaDir(12L));
        assertFalse(root.metaDir(12L).startsWith(tempDir.resolve("projects")), "内部目录不能位于项目根下");
        assertEquals(root.metaDir(12L).resolve("MEMORY.md"), root.memoryFile(12L));
    }

    @Test
    void resolveInsideProjectAcceptsNestedRelativePath() {
        WorkspaceRoot root = root();
        Path project = root.vueProjectDir(1L);
        assertEquals(project.resolve("src/App.vue").toAbsolutePath().normalize(),
                root.resolveInsideProject(project, "src/App.vue"));
    }

    @Test
    void resolveInsideProjectRejectsAbsolutePath() {
        WorkspaceRoot root = root();
        Path project = root.vueProjectDir(1L);
        IllegalArgumentException e = assertThrows(IllegalArgumentException.class,
                () -> root.resolveInsideProject(project, "C:/Windows/system32/config"));
        assertTrue(e.getMessage().contains("绝对路径"));
    }

    @Test
    void resolveInsideProjectRejectsParentEscape() {
        WorkspaceRoot root = root();
        Path project = root.vueProjectDir(1L);
        IllegalArgumentException e = assertThrows(IllegalArgumentException.class,
                () -> root.resolveInsideProject(project, "../../etc/passwd"));
        assertTrue(e.getMessage().contains("越界"));
    }

    @Test
    void resolveInsideProjectRejectsBlankPath() {
        WorkspaceRoot root = root();
        Path project = root.vueProjectDir(1L);
        assertThrows(IllegalArgumentException.class, () -> root.resolveInsideProject(project, "   "));
    }

    @Test
    void resolveInsideProjectRejectsSiblingPrefixTrick() {
        WorkspaceRoot root = root();
        Path project = root.vueProjectDir(1L);
        assertThrows(IllegalArgumentException.class, () -> root.resolveInsideProject(project, "../vue_project_12/a.txt"));
    }
}
