package com.zmt.codemother.agent.skill;

import cn.hutool.json.JSONObject;
import com.zmt.codemother.agent.context.TokenEstimator;
import com.zmt.codemother.ai.tools.BaseTool;
import com.zmt.codemother.ai.tools.SkillTool;
import com.zmt.codemother.workspace.WorkspaceRoot;
import org.junit.jupiter.api.BeforeEach;
import org.junit.jupiter.api.Test;
import org.junit.jupiter.api.io.TempDir;

import java.lang.reflect.Field;
import java.nio.file.Files;
import java.nio.file.Path;
import java.util.Set;

import static org.junit.jupiter.api.Assertions.assertEquals;
import static org.junit.jupiter.api.Assertions.assertFalse;
import static org.junit.jupiter.api.Assertions.assertTrue;

/**
 * skill 工具：按需加载正文与引用文件，失败返回统一前缀（由 AgentLoop 记为 FAILED）。
 */
class SkillToolTest {

    private static final Set<String> KNOWN_TOOLS = Set.of(
            "readFile", "glob", "grep", "writeFile", "modifyFile", "deleteFile", "exit", "exitPlanMode", "skill");

    @TempDir
    Path tmp;

    private SkillTool tool;

    @BeforeEach
    void setUp() throws Exception {
        WorkspaceRoot workspaceRoot = new WorkspaceRoot(tmp.resolve("code_output"), tmp);
        SkillRegistry registry = new SkillRegistry(workspaceRoot, new TokenEstimator(), () -> KNOWN_TOOLS);
        registry.init();
        Path skillDir = workspaceRoot.projectSkillsDir(1L).resolve("demo-skill");
        Files.createDirectories(skillDir.resolve("references"));
        Files.writeString(skillDir.resolve("SKILL.md"), String.join("\n",
                "---",
                "name: demo-skill",
                "description: 测试技能",
                "whenToUse: 测试时",
                "version: 1.0.0",
                "allowedTools: readFile",
                "---",
                "",
                "# 正文",
                "BODY-TEXT"));
        Files.writeString(skillDir.resolve("references/guide.md"), "GUIDE-CONTENT");
        tool = new SkillTool();
        Field field = SkillTool.class.getDeclaredField("skillRegistry");
        field.setAccessible(true);
        field.set(tool, registry);
    }

    @Test
    void loadsSkillBodyWithReferenceList() {
        String result = tool.skill("demo-skill", null, 1L);
        assertTrue(result.contains("# 技能：demo-skill（v1.0.0）"));
        assertTrue(result.contains("## 可加载的引用文件"));
        assertTrue(result.contains("- references/guide.md"));
        assertTrue(result.contains("## 技能正文"));
        assertTrue(result.contains("BODY-TEXT"));
    }

    @Test
    void loadsSingleReferenceOnDemand() {
        String result = tool.skill("demo-skill", "references/guide.md", 1L);
        assertEquals("# 技能引用：demo-skill / references/guide.md\n\nGUIDE-CONTENT", result);
        assertFalse(result.contains("BODY-TEXT"));
    }

    @Test
    void loadsBuiltinSkill() {
        String result = tool.skill("vue3-scaffold", "references/vite-config.md", 1L);
        assertTrue(result.contains("base: './'"));
        String body = tool.skill("vue3-scaffold", "", 1L);
        assertTrue(body.contains("目录结构"));
    }

    @Test
    void unknownOrInvisibleSkillReturnsFailurePrefix() {
        String notFound = tool.skill("no-such-skill", null, 1L);
        assertTrue(notFound.startsWith(BaseTool.TOOL_FAILURE_PREFIX));
        assertTrue(notFound.contains("错误"));

        // 项目级技能只属于应用 1，应用 2 不可见
        String invisible = tool.skill("demo-skill", null, 2L);
        assertTrue(invisible.startsWith(BaseTool.TOOL_FAILURE_PREFIX));
        assertFalse(invisible.contains("BODY-TEXT"));
    }

    @Test
    void illegalNameAndReferenceReturnFailurePrefix() {
        assertTrue(tool.skill("../demo-skill", null, 1L).startsWith(BaseTool.TOOL_FAILURE_PREFIX));
        assertTrue(tool.skill("demo-skill", "../SKILL.md", 1L).startsWith(BaseTool.TOOL_FAILURE_PREFIX));
        assertTrue(tool.skill("demo-skill", "/etc/passwd", 1L).startsWith(BaseTool.TOOL_FAILURE_PREFIX));
        assertTrue(tool.skill("demo-skill", "references/missing.md", 1L).startsWith(BaseTool.TOOL_FAILURE_PREFIX));
    }

    @Test
    void metadataAndDisplay() {
        assertEquals("skill", tool.getToolName());
        assertEquals("加载技能", tool.getDisplayName());
        JSONObject args = new JSONObject().set("name", "demo-skill");
        assertTrue(tool.generateToolExecutedResult(args).contains("demo-skill"));
        args.set("reference", "references/guide.md");
        assertTrue(tool.generateToolExecutedResult(args).contains("references/guide.md"));
    }
}
