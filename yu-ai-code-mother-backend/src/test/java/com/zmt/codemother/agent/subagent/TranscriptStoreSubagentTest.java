package com.zmt.codemother.agent.subagent;

import com.zmt.codemother.agent.context.AgentMessage;
import com.zmt.codemother.agent.context.Role;
import com.zmt.codemother.agent.context.TextBlock;
import com.zmt.codemother.agent.context.TranscriptStore;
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
 * 子代理 transcript 与主对话物理隔离：独立文件、独立序号、互不可见。
 */
class TranscriptStoreSubagentTest {

    @Test
    void subagentTranscriptIsIsolatedFromMain(@TempDir Path tmp) throws Exception {
        WorkspaceRoot workspaceRoot = new WorkspaceRoot(tmp.resolve("code_output"), tmp);
        TranscriptStore store = new TranscriptStore(workspaceRoot);
        store.append(1L, "run_main", Role.USER, List.of(new TextBlock("主对话的私密历史")));
        store.appendSubagent(1L, "sub_1", Role.USER, List.of(new TextBlock("子代理任务")));
        store.appendSubagent(1L, "sub_1", Role.ASSISTANT, List.of(new TextBlock("子代理结论")));

        List<AgentMessage> main = store.allMessages(1L);
        assertEquals(1, main.size());
        assertEquals("run_main", main.get(0).runId());
        assertEquals("主对话的私密历史", ((TextBlock) main.get(0).blocks().get(0)).text());

        List<AgentMessage> sub = store.allSubagentMessages(1L, "sub_1");
        assertEquals(2, sub.size());
        assertEquals("sub_1", sub.get(0).runId());
        assertEquals(0L, sub.get(0).seq());
        assertEquals(1L, sub.get(1).seq());
        assertEquals(Role.USER, store.activeMessagesOfSubagent(1L, "sub_1").get(0).role());
        assertFalse(store.activeMessages(1L).stream().anyMatch(m -> "子代理任务".equals(
                m.blocks().get(0) instanceof TextBlock t ? t.text() : null)));
        assertEquals(0L, store.activeMessages(1L).get(0).seq());

        Path mainFile = workspaceRoot.metaDir(1L).resolve("transcript.jsonl");
        Path subFile = workspaceRoot.subagentTranscriptFile(1L, "sub_1");
        assertTrue(Files.exists(mainFile));
        assertTrue(Files.exists(subFile));
        assertTrue(subFile.getParent().startsWith(workspaceRoot.metaDir(1L).resolve("subagents")));
        String mainContent = Files.readString(mainFile);
        String subContent = Files.readString(subFile);
        assertTrue(mainContent.contains("主对话的私密历史"));
        assertFalse(mainContent.contains("子代理任务"));
        assertFalse(subContent.contains("主对话的私密历史"));
        assertTrue(subContent.contains("子代理任务"));
    }
}
