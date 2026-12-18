package com.zmt.codemother.agent.subagent;

import com.zmt.codemother.workspace.WorkspaceRoot;
import org.junit.jupiter.api.AfterEach;
import org.junit.jupiter.api.Test;
import org.junit.jupiter.api.io.TempDir;

import java.nio.file.Files;
import java.nio.file.Path;
import java.util.List;

import static org.junit.jupiter.api.Assertions.assertEquals;
import static org.junit.jupiter.api.Assertions.assertFalse;
import static org.junit.jupiter.api.Assertions.assertThrows;
import static org.junit.jupiter.api.Assertions.assertTrue;

/**
 * 子代理作用域：allowedPaths 匹配、越界拒绝记录、隔离副本根切换。
 */
class SubagentScopeTest {

    @AfterEach
    void tearDown() {
        SubagentScope.exit();
    }

    @Test
    void allowsPatternsAndDirectoryPrefixes(@TempDir Path tmp) {
        SubagentScope scope = new SubagentScope(1L, "sub_x", "explorer", tmp,
                List.of("readFile"), List.of("src/**", "package.json"));
        assertTrue(scope.allows("src/App.vue"));
        assertTrue(scope.allows("src/components/A.vue"));
        assertTrue(scope.allows("package.json"));
        assertTrue(scope.allows("src"));
        assertFalse(scope.allows("README.md"));
        assertFalse(scope.allows("docs/src/a.md"));
        SubagentScope all = new SubagentScope(1L, "sub_y", "explorer", tmp, List.of(), List.of("**"));
        assertTrue(all.allows("anything/at/all.txt"));
        SubagentScope none = new SubagentScope(1L, "sub_z", "explorer", tmp, List.of(), List.of());
        assertFalse(none.allows("a.txt"));
    }

    @Test
    void workspaceRootDenialIsRecordedWithToolAndPath(@TempDir Path tmp) throws Exception {
        WorkspaceRoot workspaceRoot = new WorkspaceRoot(tmp.resolve("code_output"), tmp);
        Path root = workspaceRoot.vueProjectDir(1L);
        Files.createDirectories(root.resolve("src"));
        Files.writeString(root.resolve("package.json"), "{}");
        SubagentScope scope = new SubagentScope(1L, "sub_path", "limited", root,
                List.of("readFile"), List.of("src/**"));
        SubagentScope.enter(scope);
        scope.setCurrentTool("readFile");
        Path allowed = workspaceRoot.resolveInsideProject(root, "src/App.vue");
        assertEquals(root.resolve("src").resolve("App.vue").normalize(), allowed);
        IllegalArgumentException error = assertThrows(IllegalArgumentException.class,
                () -> workspaceRoot.resolveInsideProject(root, "package.json"));
        assertTrue(error.getMessage().contains("路径越界"));
        List<SubagentDenial> denials = scope.denials();
        assertEquals(1, denials.size());
        assertEquals("readFile", denials.get(0).tool());
        assertEquals("package.json", denials.get(0).path());
        assertEquals("PATH", denials.get(0).kind());
        assertFalse(SubagentScope.isPathAllowed("package.json"));
        assertTrue(SubagentScope.isPathAllowed("src/App.vue"));
    }

    @Test
    void effectiveRootUsesStagingInsideScope(@TempDir Path tmp) {
        WorkspaceRoot workspaceRoot = new WorkspaceRoot(tmp.resolve("code_output"), tmp);
        Path staging = workspaceRoot.subagentWorkDir(1L, "sub_root");
        SubagentScope scope = new SubagentScope(1L, "sub_root", "explorer", staging,
                List.of("readFile"), List.of("**"));
        SubagentScope.enter(scope);
        assertEquals(staging, SubagentScope.effectiveProjectRoot(workspaceRoot, 1L));
        assertEquals(workspaceRoot.vueProjectDir(2L), SubagentScope.effectiveProjectRoot(workspaceRoot, 2L));
        SubagentScope.exit();
        assertEquals(workspaceRoot.vueProjectDir(1L), SubagentScope.effectiveProjectRoot(workspaceRoot, 1L));
        assertTrue(SubagentScope.isPathAllowed("anything.txt"));
    }
}
