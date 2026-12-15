package com.zmt.codemother.agent.context;

import com.zmt.codemother.agent.PromptLoader;
import com.zmt.codemother.model.entity.CompactionRecord;
import com.zmt.codemother.workspace.WorkspaceRoot;
import org.junit.jupiter.api.Test;
import org.junit.jupiter.api.io.TempDir;

import java.nio.file.Path;
import java.util.ArrayList;
import java.util.List;

import static org.junit.jupiter.api.Assertions.assertEquals;
import static org.junit.jupiter.api.Assertions.assertNotNull;
import static org.junit.jupiter.api.Assertions.assertNull;
import static org.junit.jupiter.api.Assertions.assertTrue;

/**
 * Compactor 单测：微观折叠、自动压缩落盘与二次压缩滚并。
 */
class CompactorTest {

    @TempDir
    Path tempDir;

    private final List<CompactionRecord> records = new ArrayList<>();

    private WorkspaceRoot root() {
        return new WorkspaceRoot(tempDir.resolve("projects"), tempDir.resolve("internal"));
    }

    private Compactor compactor(TranscriptStore store, int keepRecentTurns) {
        ContextBudget budget = new ContextBudget();
        budget.setKeepRecentTurns(keepRecentTurns);
        budget.setMicroCompactKeepTurns(1);
        budget.setMicroCompactMinChars(50);
        CompactionRecorder recorder = new CompactionRecorder() {
            @Override
            public void record(CompactionRecord record) {
                records.add(record);
            }
        };
        CompactionSummarizer summarizer = (sys, text) ->
                "## 用户目标\n做一个待办应用\n## 硬性约束\n不要动 user 表\n## 未完成的待办\n删除功能";
        return new Compactor(store, new TokenEstimator(), budget, recorder, summarizer, new PromptLoader());
    }

    @Test
    void microCompactFoldsOldLargeToolResult() {
        TranscriptStore store = new TranscriptStore(root());
        store.append(1L, "run_1", Role.USER, List.of(new TextBlock("第一轮")));
        store.append(1L, "run_1", Role.ASSISTANT, List.of(new ToolUseBlock("call_1", "file_read", "{}")));
        store.append(1L, "run_1", Role.TOOL,
                List.of(ToolResultBlock.fresh("call_1", "file_read", "x".repeat(300), false, "tool_invocation#1")));
        store.append(1L, "run_1", Role.USER, List.of(new TextBlock("第二轮")));
        store.append(1L, "run_1", Role.ASSISTANT, List.of(new TextBlock("好的")));
        List<AgentMessage> active = store.activeMessages(1L);
        List<AgentMessage> compacted = compactor(store, 1).microCompact(active);
        ToolResultBlock folded = (ToolResultBlock) compacted.get(2).blocks().get(0);
        assertNull(folded.content());
        assertEquals("tool_invocation#1", folded.resultRef());
        assertNotNull(folded.digest());
        assertTrue(folded.digest().contains("300 chars"));
        ToolResultBlock original = (ToolResultBlock) active.get(2).blocks().get(0);
        assertNotNull(original.content());
        assertEquals(5, store.allMessages(1L).size());
    }

    @Test
    void autoCompactAppendsSummaryAndRecords() {
        TranscriptStore store = new TranscriptStore(root());
        store.append(2L, "run_1", Role.USER, List.of(new TextBlock("做一个待办应用")));
        store.append(2L, "run_1", Role.ASSISTANT, List.of(new TextBlock("好的")));
        store.append(2L, "run_1", Role.USER, List.of(new TextBlock("加删除功能")));
        store.append(2L, "run_1", Role.ASSISTANT, List.of(new TextBlock("已添加")));
        store.append(2L, "run_1", Role.USER, List.of(new TextBlock("加筛选功能")));
        List<AgentMessage> active = store.activeMessages(2L);
        CompactionOutcome outcome = compactor(store, 1).autoCompact(2L, "run_1", active, "sys", 0.85, 999999);
        assertNotNull(outcome);
        assertEquals(0, outcome.fromSeq());
        assertEquals(3, outcome.toSeq());
        assertTrue(outcome.summary().contains("用户目标"));
        assertEquals(1, records.size());
        assertEquals(3, records.get(0).getToSeq());
        assertEquals(outcome.summaryMessage().seq(), records.get(0).getSummarySeq());
        assertEquals("pipeline", records.get(0).getModel());
        assertTrue(records.get(0).getTokensAfter() < records.get(0).getTokensBefore());
        List<AgentMessage> after = store.activeMessages(2L);
        assertEquals(2, after.size());
        assertEquals(Role.SUMMARY, after.get(0).role());
        assertEquals("加筛选功能", ((TextBlock) after.get(1).blocks().get(0)).text());
    }

    @Test
    void autoCompactReturnsNullWithSingleTurn() {
        TranscriptStore store = new TranscriptStore(root());
        store.append(3L, "run_1", Role.USER, List.of(new TextBlock("只有一轮")));
        CompactionOutcome outcome = compactor(store, 1).autoCompact(3L, "run_1",
                store.activeMessages(3L), "sys", 0.9, 100);
        assertNull(outcome);
        assertTrue(records.isEmpty());
    }

    @Test
    void secondCompactionRollsUpPreviousSummary() {
        TranscriptStore store = new TranscriptStore(root());
        store.append(4L, "run_1", Role.USER, List.of(new TextBlock("第一轮")));
        store.append(4L, "run_1", Role.ASSISTANT, List.of(new TextBlock("回复一")));
        store.append(4L, "run_1", Role.USER, List.of(new TextBlock("第二轮")));
        Compactor compactor = compactor(store, 1);
        assertNotNull(compactor.autoCompact(4L, "run_1", store.activeMessages(4L), "sys", 0.9, 900000));
        store.append(4L, "run_2", Role.USER, List.of(new TextBlock("第三轮")));
        CompactionOutcome outcome = compactor.autoCompact(4L, "run_2", store.activeMessages(4L), "sys", 0.9, 900000);
        assertNotNull(outcome);
        assertEquals(2, outcome.fromSeq());
        List<AgentMessage> active = store.activeMessages(4L);
        assertEquals(Role.SUMMARY, active.get(0).role());
        assertTrue(active.size() >= 2);
    }
}
