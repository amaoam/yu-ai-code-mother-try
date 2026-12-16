package com.zmt.codemother.agent.memory;

import org.junit.jupiter.api.Test;

import java.util.List;

import static org.junit.jupiter.api.Assertions.assertEquals;
import static org.junit.jupiter.api.Assertions.assertTrue;

/**
 * 压缩摘要候选抽取纯函数单测。
 */
class MemoryCandidateParserTest {

    @Test
    void extractsOnlyConstraintAndTechSections() {
        String summary = String.join("\n",
                "## 用户目标",
                "做一个待办应用",
                "## 硬性约束",
                "- 数据库：不要动 user 表",
                "- 接口统一返回 BaseResponse",
                "## 技术栈与工程约定",
                "1. 后端：Spring Boot 3 + MyBatis-Plus",
                "## 未完成的待办",
                "- 删除功能");
        List<MemoryCandidateParser.Candidate> candidates = MemoryCandidateParser.parse(summary);
        assertEquals(3, candidates.size());
        MemoryCandidateParser.Candidate first = candidates.get(0);
        assertEquals(MemorySection.REQUIREMENT, first.section());
        assertEquals("数据库", first.topic());
        assertEquals("数据库：不要动 user 表", first.content());
        assertEquals(4, first.importance());
        MemoryCandidateParser.Candidate tech = candidates.get(2);
        assertEquals(MemorySection.TECH, tech.section());
        assertEquals("后端", tech.topic());
        assertEquals(3, tech.importance());
        assertTrue(candidates.stream().noneMatch(c -> c.content().contains("删除功能")));
    }

    @Test
    void skipsEmptyAndPlaceholderLinesAndDedupes() {
        String summary = String.join("\n",
                "## 硬性约束",
                "- 无",
                "- （无）",
                "",
                "不要动 user 表",
                "- 不要动 user 表",
                "## 技术栈",
                "：冒号开头不切主题");
        List<MemoryCandidateParser.Candidate> candidates = MemoryCandidateParser.parse(summary);
        assertEquals(2, candidates.size());
        assertEquals("不要动 user 表", candidates.get(0).topic());
        assertEquals("冒号开头不切主题", candidates.get(1).topic());
        assertTrue(MemoryCandidateParser.parse(null).isEmpty());
        assertTrue(MemoryCandidateParser.parse("   ").isEmpty());
    }
}
