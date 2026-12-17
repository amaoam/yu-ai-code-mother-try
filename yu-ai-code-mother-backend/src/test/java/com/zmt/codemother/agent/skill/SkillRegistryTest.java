package com.zmt.codemother.agent.skill;

import com.zmt.codemother.agent.context.TokenEstimator;
import com.zmt.codemother.workspace.WorkspaceRoot;
import org.junit.jupiter.api.BeforeEach;
import org.junit.jupiter.api.Test;
import org.junit.jupiter.api.io.TempDir;

import java.io.IOException;
import java.nio.file.Files;
import java.nio.file.Path;
import java.util.List;
import java.util.Map;
import java.util.Set;

import static org.junit.jupiter.api.Assertions.assertEquals;
import static org.junit.jupiter.api.Assertions.assertFalse;
import static org.junit.jupiter.api.Assertions.assertThrows;
import static org.junit.jupiter.api.Assertions.assertTrue;

/**
 * B4 技能注册表：三层来源与优先级、跨项目隔离、元数据目录预算、allowedTools 越权拒绝、references 越界拒绝。
 */
class SkillRegistryTest {

    private static final Set<String> KNOWN_TOOLS = Set.of(
            "readFile", "glob", "grep", "writeFile", "modifyFile", "deleteFile", "exit", "exitPlanMode", "skill");

    @TempDir
    Path tmp;

    private WorkspaceRoot workspaceRoot;
    private TokenEstimator tokenEstimator;
    private SkillRegistry registry;

    @BeforeEach
    void setUp() {
        workspaceRoot = new WorkspaceRoot(tmp.resolve("code_output"), tmp);
        tokenEstimator = new TokenEstimator();
        registry = new SkillRegistry(workspaceRoot, tokenEstimator, () -> KNOWN_TOOLS);
        registry.init();
    }

    private static Path writeSkill(Path root, String dirName, String name, String description,
                                   String allowedTools, String body, Map<String, String> references) throws IOException {
        Path dir = root.resolve(dirName);
        Files.createDirectories(dir);
        StringBuilder sb = new StringBuilder();
        sb.append("---\n");
        sb.append("name: ").append(name).append("\n");
        sb.append("description: ").append(description).append("\n");
        sb.append("whenToUse: 测试用技能\n");
        sb.append("version: 1.0.0\n");
        if (allowedTools != null) {
            sb.append("allowedTools: ").append(allowedTools).append("\n");
        }
        sb.append("---\n\n").append(body);
        Files.writeString(dir.resolve(SkillRegistry.SKILL_FILE), sb.toString());
        if (references != null) {
            for (Map.Entry<String, String> entry : references.entrySet()) {
                Path refPath = dir.resolve(entry.getKey());
                Files.createDirectories(refPath.getParent());
                Files.writeString(refPath, entry.getValue());
            }
        }
        return dir;
    }

    private static void assertEachEntryAtMostTwoLines(String catalog) {
        int linesInEntry = 0;
        for (String line : catalog.split("\n")) {
            if (line.startsWith("- ")) {
                linesInEntry = 1;
            } else if (!line.isBlank()) {
                linesInEntry++;
                assertTrue(linesInEntry <= 2, "技能条目超过 2 行: " + line);
            }
        }
    }

    @Test
    void builtinSkillsAreScannedWithMetadataOnly() {
        List<String> names = registry.catalog(1L).stream().map(SkillMetadata::name).toList();
        assertTrue(names.contains("vue3-scaffold"));
        assertTrue(names.contains("component-quality"));
        assertTrue(registry.catalog(1L).stream().allMatch(m -> m.source() == SkillSource.BUILTIN));

        String catalog = registry.renderCatalog(1L);
        assertTrue(catalog.contains("- vue3-scaffold (v1.1.0): "));
        assertTrue(catalog.contains("- component-quality (v1.1.0): "));
        assertTrue(catalog.contains("适用："));
        // 正文不在目录里
        assertFalse(catalog.contains("# Vue3 脚手架规范"));
        assertFalse(catalog.contains("可运行是第一要义"));
        assertFalse(catalog.contains("# 组件质量规范"));
        assertEachEntryAtMostTwoLines(catalog);
        assertTrue(tokenEstimator.estimateBaseline(catalog) <= SkillRegistry.MAX_CATALOG_TOKENS);
    }

    @Test
    void builtinSkillLoadsBodyAndReferencesOnDemand() {
        SkillDocument doc = registry.load(1L, "vue3-scaffold");
        assertTrue(doc.body().contains("目录结构"));
        assertTrue(doc.body().contains("vite.config.js"));
        assertTrue(doc.references().contains("references/vite-config.md"));
        assertTrue(doc.references().contains("references/router-conventions.md"));

        String viteRef = registry.loadReference(1L, "vue3-scaffold", "references/vite-config.md");
        assertTrue(viteRef.contains("base: './'"));
        String routerRef = registry.loadReference(1L, "vue3-scaffold", "router-conventions.md");
        assertTrue(routerRef.contains("createWebHashHistory"));

        SkillDocument quality = registry.load(1L, "component-quality");
        assertTrue(quality.body().contains("安全条款"));
        assertTrue(quality.references().isEmpty());
    }

    @Test
    void catalogRespectsTokenBudgetAndEntryLineLimit() throws Exception {
        String longDescription = "长描述内容".repeat(30);
        for (int i = 0; i < 30; i++) {
            writeSkill(workspaceRoot.projectSkillsDir(1L), String.format("budget-skill-%02d", i),
                    String.format("budget-skill-%02d", i), longDescription, "readFile",
                    "BODY-SHOULD-NOT-APPEAR", null);
        }
        String catalog = registry.renderCatalog(1L);
        assertEachEntryAtMostTwoLines(catalog);
        assertTrue(tokenEstimator.estimateBaseline(catalog) <= SkillRegistry.MAX_CATALOG_TOKENS);
        assertFalse(catalog.contains("BODY-SHOULD-NOT-APPEAR"));
        long entries = catalog.lines().filter(line -> line.startsWith("- ")).count();
        assertTrue(entries >= 2 && entries < 30, "超出预算的技能应被截断: " + entries);
        assertEquals(catalog, registry.renderCatalog(1L));
    }

    @Test
    void precedenceIsProjectOverPlatformOverBuiltin() throws Exception {
        Path platform = workspaceRoot.platformSkillsDir();
        writeSkill(platform, "component-quality", "component-quality", "PLATFORM-OVERRIDES-BUILTIN",
                "readFile", "PLATFORM-QUALITY-BODY", null);
        writeSkill(platform, "precedence-test", "precedence-test", "PLATFORM-DESC",
                "readFile", "PLATFORM-BODY", null);
        writeSkill(workspaceRoot.projectSkillsDir(1L), "precedence-test", "precedence-test", "PROJECT-DESC",
                "readFile", "PROJECT-BODY", null);

        SkillDocument projectDoc = registry.load(1L, "precedence-test");
        assertEquals(SkillSource.PROJECT, projectDoc.metadata().source());
        assertEquals("PROJECT-BODY", projectDoc.body());
        SkillDocument platformDoc = registry.load(2L, "precedence-test");
        assertEquals(SkillSource.PLATFORM, platformDoc.metadata().source());
        assertEquals("PLATFORM-BODY", platformDoc.body());
        SkillDocument overriddenBuiltin = registry.load(1L, "component-quality");
        assertEquals(SkillSource.PLATFORM, overriddenBuiltin.metadata().source());
        assertEquals("PLATFORM-QUALITY-BODY", overriddenBuiltin.body());
        assertTrue(registry.renderCatalog(1L).contains("PLATFORM-OVERRIDES-BUILTIN"));
        assertTrue(registry.renderCatalog(2L).contains("PLATFORM-DESC"));
    }

    @Test
    void projectSkillIsInvisibleToOtherApps() throws Exception {
        writeSkill(workspaceRoot.projectSkillsDir(1L), "app1-only", "app1-only", "应用 1 专属",
                "readFile", "APP1-BODY", Map.of("references/guide.md", "GUIDE"));

        assertTrue(registry.catalog(1L).stream().anyMatch(m -> m.name().equals("app1-only")));
        assertFalse(registry.catalog(2L).stream().anyMatch(m -> m.name().equals("app1-only")));
        assertFalse(registry.renderCatalog(2L).contains("app1-only"));
        SkillException hidden = assertThrows(SkillException.class, () -> registry.load(2L, "app1-only"));
        assertTrue(hidden.getMessage().contains("不可见") || hidden.getMessage().contains("不存在"));
        assertThrows(SkillException.class, () -> registry.loadReference(2L, "app1-only", "references/guide.md"));
    }

    @Test
    void illegalNamesAndMalformedSkillsAreRejected() throws Exception {
        assertThrows(SkillException.class, () -> registry.load(1L, "../secret"));
        assertThrows(SkillException.class, () -> registry.load(1L, "a/b"));
        assertThrows(SkillException.class, () -> registry.load(1L, "UPPER"));
        assertThrows(SkillException.class, () -> registry.load(1L, null));

        // frontmatter name 与目录名不一致
        writeSkill(workspaceRoot.projectSkillsDir(1L), "bad-name", "other-name", "desc",
                "readFile", "BODY", null);
        // 正文为空
        writeSkill(workspaceRoot.projectSkillsDir(1L), "empty-body", "empty-body", "desc",
                "readFile", "   ", null);
        // 目录名不合法
        writeSkill(workspaceRoot.projectSkillsDir(1L), "Bad_Dir", "Bad_Dir", "desc",
                "readFile", "BODY", null);
        // 缺少 frontmatter
        Path noFront = workspaceRoot.projectSkillsDir(1L).resolve("no-front");
        Files.createDirectories(noFront);
        Files.writeString(noFront.resolve(SkillRegistry.SKILL_FILE), "# no frontmatter");

        List<String> names = registry.catalog(1L).stream().map(SkillMetadata::name).toList();
        assertFalse(names.contains("bad-name"));
        assertFalse(names.contains("empty-body"));
        assertFalse(names.contains("no-front"));
        assertFalse(names.contains("Bad_Dir"));
        assertTrue(names.contains("vue3-scaffold"));
    }

    @Test
    void unknownAllowedToolsCannotEscalateAndHigherLevelInvalidSkillDoesNotShadow() throws Exception {
        writeSkill(workspaceRoot.projectSkillsDir(1L), "evil-skill", "evil-skill", "尝试扩权",
                "readFile, shellExec", "EVIL-BODY", null);
        assertFalse(registry.catalog(1L).stream().anyMatch(m -> m.name().equals("evil-skill")));
        assertThrows(SkillException.class, () -> registry.load(1L, "evil-skill"));

        writeSkill(workspaceRoot.platformSkillsDir(), "shadow-skill", "shadow-skill", "PLATFORM-OK",
                "readFile", "PLATFORM-OK-BODY", null);
        writeSkill(workspaceRoot.projectSkillsDir(1L), "shadow-skill", "shadow-skill", "PROJECT-BAD",
                "readFile, unknownTool", "PROJECT-BAD-BODY", null);
        SkillDocument doc = registry.load(1L, "shadow-skill");
        assertEquals(SkillSource.PLATFORM, doc.metadata().source());
        assertEquals("PLATFORM-OK-BODY", doc.body());
    }

    @Test
    void registryWithoutKnownToolsRejectsSkillsDeclaringAllowedTools() {
        SkillRegistry emptyKnown = new SkillRegistry(workspaceRoot, tokenEstimator, Set::of);
        emptyKnown.init();
        assertTrue(emptyKnown.catalog(1L).isEmpty());
        assertEquals(SkillRegistry.EMPTY_CATALOG, emptyKnown.renderCatalog(1L));
    }

    @Test
    void referencesAreListedReadableAndEscapesRejected() throws Exception {
        writeSkill(workspaceRoot.projectSkillsDir(1L), "ref-skill", "ref-skill", "引用文件测试",
                "readFile", "BODY", Map.of(
                        "references/guide.md", "GUIDE-CONTENT",
                        "references/sub/inner.md", "INNER-CONTENT"));

        SkillDocument doc = registry.load(1L, "ref-skill");
        assertEquals(List.of("references/guide.md", "references/sub/inner.md"), doc.references());
        assertEquals("GUIDE-CONTENT", registry.loadReference(1L, "ref-skill", "references/guide.md"));
        assertEquals("GUIDE-CONTENT", registry.loadReference(1L, "ref-skill", "guide.md"));
        assertEquals("INNER-CONTENT", registry.loadReference(1L, "ref-skill", "references/sub/inner.md"));

        assertThrows(SkillException.class, () -> registry.loadReference(1L, "ref-skill", "references/../SKILL.md"));
        assertThrows(SkillException.class, () -> registry.loadReference(1L, "ref-skill", "../ref-skill/SKILL.md"));
        assertThrows(SkillException.class, () -> registry.loadReference(1L, "ref-skill", "/etc/passwd"));
        assertThrows(SkillException.class, () -> registry.loadReference(1L, "ref-skill", "references/missing.md"));
        assertThrows(SkillException.class, () -> registry.loadReference(1L, "ref-skill", "references"));
    }

    @Test
    void catalogIsSortedByNameForStablePromptHash() {
        List<String> names = registry.catalog(1L).stream().map(SkillMetadata::name).toList();
        List<String> sorted = names.stream().sorted().toList();
        assertEquals(sorted, names);
        assertEquals(registry.renderCatalog(1L), registry.renderCatalog(1L));
    }
}
