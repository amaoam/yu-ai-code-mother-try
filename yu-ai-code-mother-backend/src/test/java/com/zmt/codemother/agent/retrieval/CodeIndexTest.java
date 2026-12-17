package com.zmt.codemother.agent.retrieval;

import com.zmt.codemother.workspace.WorkspaceRoot;
import org.junit.jupiter.api.BeforeEach;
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
 * B6 三级索引：目录/文件名/符号、忽略规则、glob 语义、指纹变化与显式失效。
 */
class CodeIndexTest {

    @TempDir
    Path tmp;

    private WorkspaceRoot workspaceRoot;
    private CodeIndex codeIndex;
    private Path project;

    @BeforeEach
    void setUp() throws Exception {
        workspaceRoot = new WorkspaceRoot(tmp.resolve("code_output"), tmp.resolve("internal"));
        codeIndex = new CodeIndex(workspaceRoot);
        project = workspaceRoot.vueProjectDir(100L);
        Files.createDirectories(project.resolve("src/views"));
        Files.createDirectories(project.resolve("src/utils"));
        Files.createDirectories(project.resolve("src/java"));
        Files.createDirectories(project.resolve("dist"));
        Files.writeString(project.resolve("src/views/UserList.vue"), String.join("\n",
                "<template><div/></template>",
                "<script setup>",
                "const UserCard = defineComponent({ name: 'UserCard' })",
                "function loadUsers() { return [] }",
                "</script>"));
        Files.writeString(project.resolve("src/utils/userHelper.ts"), String.join("\n",
                "export function getUserName(id: number) {",
                "  return String(id)",
                "}",
                "export const formatUser = (name: string) => name.trim()"));
        Files.writeString(project.resolve("src/java/UserService.java"), String.join("\n",
                "package demo;",
                "public class UserService {",
                "    public String findUser(Long id) {",
                "        return null;",
                "    }",
                "}"));
        Files.writeString(project.resolve("README.md"), "# demo");
        Files.createDirectories(project.resolve("node_modules/pkg"));
        Files.writeString(project.resolve("node_modules/pkg/index.js"), "export function ignored() {}");
        Files.writeString(project.resolve("debug.log"), "should be ignored");
        Files.writeString(project.resolve("dist/bundle.js"), "should be ignored");
    }

    @Test
    void buildsDirectoryFileAndSymbolLevels() {
        CodeIndex.IndexSnapshot snapshot = codeIndex.snapshot(100L);
        assertTrue(snapshot.directories().contains("src"));
        assertTrue(snapshot.directories().contains("src/views"));
        assertTrue(snapshot.directories().contains("src/utils"));
        List<String> paths = snapshot.filePaths();
        assertTrue(paths.contains("src/views/UserList.vue"));
        assertTrue(paths.contains("src/utils/userHelper.ts"));
        assertFalse(paths.contains("node_modules/pkg/index.js"));
        assertFalse(paths.contains("debug.log"));
        assertFalse(paths.contains("dist/bundle.js"));
        assertEquals(paths.stream().sorted().toList(), paths, "文件名索引应稳定排序");

        CodeIndex.IndexedFile vue = snapshot.files().stream()
                .filter(f -> f.path().equals("src/views/UserList.vue")).findFirst().orElseThrow();
        assertTrue(vue.symbols().stream().anyMatch(s -> s.name().equals("UserList") && s.kind().equals("component")));
        assertTrue(vue.symbols().stream().anyMatch(s -> s.name().equals("loadUsers") && s.kind().equals("function")));
        assertTrue(vue.symbols().stream().anyMatch(s -> s.name().equals("UserCard") && s.kind().equals("component")));

        CodeIndex.IndexedFile ts = snapshot.files().stream()
                .filter(f -> f.path().equals("src/utils/userHelper.ts")).findFirst().orElseThrow();
        assertTrue(ts.symbols().stream().anyMatch(s -> s.name().equals("getUserName") && s.kind().equals("function")));
        assertTrue(ts.symbols().stream().anyMatch(s -> s.name().equals("formatUser") && s.kind().equals("function")));

        CodeIndex.IndexedFile java = snapshot.files().stream()
                .filter(f -> f.path().equals("src/java/UserService.java")).findFirst().orElseThrow();
        assertTrue(java.symbols().stream().anyMatch(s -> s.name().equals("UserService") && s.kind().equals("class")));
        assertTrue(java.symbols().stream().anyMatch(s -> s.name().equals("findUser") && s.kind().equals("function")));

        List<CodeIndex.SymbolHit> hits = codeIndex.findSymbols(100L, "userService");
        assertTrue(hits.stream().anyMatch(h -> h.path().equals("src/java/UserService.java")));
    }

    @Test
    void fingerprintChangeRebuildsIndexAndShowsNewContent() throws Exception {
        CodeIndex.IndexSnapshot before = codeIndex.snapshot(100L);
        assertFalse(before.filePaths().contains("src/utils/timeFormat.ts"));
        Files.writeString(project.resolve("src/utils/timeFormat.ts"), "export function formatDateTime() {}");
        CodeIndex.IndexSnapshot after = codeIndex.snapshot(100L);
        assertTrue(after.filePaths().contains("src/utils/timeFormat.ts"));
        assertTrue(after.files().stream().filter(f -> f.path().equals("src/utils/timeFormat.ts"))
                .flatMap(f -> f.symbols().stream())
                .anyMatch(s -> s.name().equals("formatDateTime")));

        // 修改已有文件（大小变化）后无需显式失效，下一次 snapshot 也能看到新符号
        Files.writeString(project.resolve("src/utils/userHelper.ts"),
                "export function getUserName() {}\nexport function renameUser() {}\n");
        CodeIndex.IndexSnapshot modified = codeIndex.snapshot(100L);
        assertTrue(modified.files().stream().filter(f -> f.path().equals("src/utils/userHelper.ts"))
                .flatMap(f -> f.symbols().stream())
                .anyMatch(s -> s.name().equals("renameUser")));

        codeIndex.invalidate(100L);
        assertTrue(codeIndex.snapshot(100L).filePaths().contains("src/utils/timeFormat.ts"));
    }

    @Test
    void globSemanticsCoverFileAndPathModes() {
        assertTrue(GlobPattern.matches("*.vue", "src/views/UserList.vue"));
        assertTrue(GlobPattern.matches("User*.vue", "src/views/UserList.vue"));
        assertTrue(GlobPattern.matches("src/**/*.ts", "src/utils/userHelper.ts"));
        assertTrue(GlobPattern.matches("src/**/*.ts", "src/main.ts"));
        assertFalse(GlobPattern.matches("src/*.ts", "src/utils/userHelper.ts"));
        assertTrue(GlobPattern.matches("src/views/*.{vue,tsx}", "src/views/UserList.vue"));
        assertTrue(GlobPattern.matches("src/**/User?ist.vue", "src/views/UserList.vue"));
        assertTrue(GlobPattern.matches("src/[a-z]*/UserList.vue", "src/views/UserList.vue"));
        assertTrue(GlobPattern.matches("src\\**\\*.ts", "src/utils/userHelper.ts"));
        assertThrows(IllegalArgumentException.class, () -> GlobPattern.compile(" "));
    }

    @Test
    void underPrefixAndFileClassification() {
        assertTrue(CodeIndex.underPrefix("src/views/UserList.vue", ""));
        assertTrue(CodeIndex.underPrefix("src/views/UserList.vue", "src"));
        assertTrue(CodeIndex.underPrefix("src/views/UserList.vue", "src/views"));
        assertTrue(CodeIndex.underPrefix("src/views", "src/views"));
        assertFalse(CodeIndex.underPrefix("src2/UserList.vue", "src"));
        assertTrue(CodeIndex.isTextFile("App.vue"));
        assertFalse(CodeIndex.isTextFile("logo.png"));
        assertTrue(CodeIndex.isIgnoredFile("debug.log"));
        assertFalse(CodeIndex.isIgnoredFile("App.vue"));
    }

    @Test
    void missingProjectYieldsEmptySnapshot() {
        CodeIndex.IndexSnapshot empty = codeIndex.snapshot(999L);
        assertTrue(empty.files().isEmpty());
        assertTrue(empty.directories().isEmpty());
    }
}
