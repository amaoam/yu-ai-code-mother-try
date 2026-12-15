package com.zmt.codemother.agent.context;

import com.zmt.codemother.workspace.WorkspaceRoot;
import org.junit.jupiter.api.Test;
import org.junit.jupiter.api.io.TempDir;

import java.nio.file.Files;
import java.nio.file.Path;
import java.util.List;

import static org.junit.jupiter.api.Assertions.assertEquals;
import static org.junit.jupiter.api.Assertions.assertFalse;
import static org.junit.jupiter.api.Assertions.assertTrue;

/**
 * TranscriptStore 单测：seq 递增、落盘恢复、摘要覆盖范围。
 */
class TranscriptStoreTest {

    @TempDir
    Path tempDir;

    private WorkspaceRoot root() {
        return new WorkspaceRoot(tempDir.resolve("projects"), tempDir.resolve("internal"));
    }

    @Test
    void appendAssignsIncreasingSeqAndWritesFile() throws Exception {
        WorkspaceRoot root = root();
        TranscriptStore store = new TranscriptStore(root);
        AgentMessage first = store.append(1L, "run_1", Role.USER, List.of(new TextBlock("你好")));
        AgentMessage second = store.append(1L, "run_1", Role.ASSISTANT, List.of(new TextBlock("在的")));
        assertEquals(0, first.seq());
        assertEquals(1, second.seq());
        assertEquals(1, store.lastSeq(1L));
        Path file = root.metaDir(1L).resolve("transcript.jsonl");
        assertTrue(Files.exists(file));
        assertTrue(Files.readAllLines(file).size() == 2);
    }

    @Test
    void activeMessagesKeepsSummaryAndMessagesAfterCoveredRange() {
        WorkspaceRoot root = root();
        TranscriptStore store = new TranscriptStore(root);
        store.append(2L, "run_1", Role.USER, List.of(new TextBlock("第一轮")));
        store.append(2L, "run_1", Role.ASSISTANT, List.of(new TextBlock("第一轮回复")));
        AgentMessage kept = store.append(2L, "run_1", Role.USER, List.of(new TextBlock("第二轮")));
        AgentMessage summary = store.append(2L, "run_1", Role.SUMMARY,
                List.of(new SummaryBlock("## 用户目标\n做待办应用", 0, 1)));
        List<AgentMessage> active = store.activeMessages(2L);
        assertEquals(2, active.size());
        assertEquals(Role.SUMMARY, active.get(0).role());
        assertEquals(summary.seq(), active.get(0).seq());
        assertEquals(Role.USER, active.get(1).role());
        assertEquals(kept.seq(), active.get(1).seq());
    }

    @Test
    void reloadFromDiskRestoresMessagesAndSeq() throws Exception {
        WorkspaceRoot root = root();
        TranscriptStore store = new TranscriptStore(root);
        store.append(3L, "run_1", Role.USER, List.of(new TextBlock("hi")));
        store.append(3L, "run_1", Role.ASSISTANT, List.of(new ToolUseBlock("call_1", "file_write", "{}")));
        TranscriptStore reloaded = new TranscriptStore(root);
        List<AgentMessage> all = reloaded.allMessages(3L);
        assertEquals(2, all.size());
        assertEquals(1, reloaded.lastSeq(3L));
        AgentMessage toolUse = all.get(1);
        assertTrue(toolUse.blocks().get(0) instanceof ToolUseBlock);
        AgentMessage next = reloaded.append(3L, "run_2", Role.TOOL,
                List.of(ToolResultBlock.fresh("call_1", "file_write", "ok", false, "tool_invocation#1")));
        assertEquals(2, next.seq());
    }

    @Test
    void badLineIsSkippedOnLoad() throws Exception {
        WorkspaceRoot root = root();
        Path file = root.metaDir(4L).resolve("transcript.jsonl");
        Files.createDirectories(file.getParent());
        TranscriptStore store = new TranscriptStore(root);
        store.append(4L, "run_1", Role.USER, List.of(new TextBlock("ok")));
        Files.writeString(file, Files.readString(file) + "{bad json\n");
        TranscriptStore reloaded = new TranscriptStore(root);
        assertEquals(1, reloaded.allMessages(4L).size());
        assertFalse(reloaded.allMessages(4L).isEmpty());
    }
}
