package com.zmt.codemother.agent.context;

import dev.langchain4j.data.message.AiMessage;
import dev.langchain4j.data.message.ChatMessage;
import dev.langchain4j.data.message.ToolExecutionResultMessage;
import dev.langchain4j.data.message.UserMessage;
import org.junit.jupiter.api.Test;

import java.io.ByteArrayOutputStream;
import java.nio.charset.StandardCharsets;
import java.security.MessageDigest;
import java.util.Arrays;
import java.util.HexFormat;
import java.util.List;

import static org.junit.jupiter.api.Assertions.assertEquals;
import static org.junit.jupiter.api.Assertions.assertFalse;
import static org.junit.jupiter.api.Assertions.assertTrue;

/**
 * ContextBuilder 单测：消息合并、工具调用配对、缺失补齐与折叠渲染。
 */
class ContextBuilderTest {

    private final ContextBuilder builder = new ContextBuilder();
    private final ContextUsage usage = new ContextUsage(10, 1000, 0.01);

    private AgentMessage msg(long seq, Role role, ContentBlock... blocks) {
        return new AgentMessage(seq, "run_1", role, List.of(blocks), 0L);
    }

    @Test
    void mergesAdjacentUserMessages() {
        PromptBundle bundle = builder.build("sys", List.of(
                msg(0, Role.USER, new TextBlock("第一句")),
                msg(1, Role.USER, new TextBlock("第二句"))), usage);
        assertEquals(1, bundle.messages().size());
        UserMessage user = (UserMessage) bundle.messages().get(0);
        assertEquals("第一句\n\n第二句", user.singleText());
        assertEquals("sys", bundle.systemPrompt());
    }

    @Test
    void pairsToolUseWithToolResult() {
        PromptBundle bundle = builder.build("sys", List.of(
                msg(0, Role.USER, new TextBlock("改文件")),
                msg(1, Role.ASSISTANT, new TextBlock("好的"), new ToolUseBlock("call_1", "file_write", "{\"x\":1}")),
                msg(2, Role.TOOL, ToolResultBlock.fresh("call_1", "file_write", "写入成功", false, "tool_invocation#9"))), usage);
        assertEquals(3, bundle.messages().size());
        AiMessage ai = (AiMessage) bundle.messages().get(1);
        assertEquals("好的", ai.text());
        assertEquals(1, ai.toolExecutionRequests().size());
        ToolExecutionResultMessage result = (ToolExecutionResultMessage) bundle.messages().get(2);
        assertEquals("call_1", result.id());
        assertEquals("写入成功", result.text());
    }

    @Test
    void fillsMissingToolResult() {
        PromptBundle bundle = builder.build("sys", List.of(
                msg(0, Role.USER, new TextBlock("跑一下")),
                msg(1, Role.ASSISTANT, new ToolUseBlock("call_x", "file_read", "{}"))), usage);
        assertEquals(3, bundle.messages().size());
        ToolExecutionResultMessage result = (ToolExecutionResultMessage) bundle.messages().get(2);
        assertEquals(ContextBuilder.MISSING_TOOL_RESULT, result.text());
    }

    @Test
    void rendersFoldedResultAsResultRef() {
        ToolResultBlock folded = new ToolResultBlock("call_1", "file_read", null, false,
                "tool_invocation#7", "摘要 (500 chars)");
        PromptBundle bundle = builder.build("sys", List.of(
                msg(0, Role.USER, new TextBlock("读")),
                msg(1, Role.ASSISTANT, new ToolUseBlock("call_1", "file_read", "{}")),
                msg(2, Role.TOOL, folded)), usage);
        ToolExecutionResultMessage result = (ToolExecutionResultMessage) bundle.messages().get(2);
        assertTrue(result.text().contains("tool_invocation#7"));
        assertTrue(result.text().contains("result_ref"));
    }

    @Test
    void dropsOrphanToolMessage() {
        PromptBundle bundle = builder.build("sys", List.of(
                msg(0, Role.TOOL, ToolResultBlock.fresh("call_9", "file_read", "孤儿", false, null))), usage);
        assertTrue(bundle.messages().isEmpty());
    }

    @Test
    void summaryIsWrappedAsUserMessage() {
        PromptBundle bundle = builder.build("sys", List.of(
                msg(0, Role.SUMMARY, new SummaryBlock("## 用户目标\n做待办", 0, 3)),
                msg(4, Role.USER, new TextBlock("继续"))), usage);
        assertEquals(2, bundle.messages().size());
        UserMessage summary = (UserMessage) bundle.messages().get(0);
        assertTrue(summary.singleText().startsWith(ContextBuilder.SUMMARY_OPEN));
        assertTrue(summary.singleText().contains("做待办"));
    }

    /**
     * 稳定前缀断言：同一次 Run 内，后一轮的 systemPrompt 与前面消息序列化后的字节，
     * 必须以第一轮的字节序列为前缀（哈希一致），保证上游 KV 缓存可以命中。
     */
    @Test
    void prefixStaysByteStableAcrossTurnsWithinRun() throws Exception {
        List<AgentMessage> firstTurn = List.of(msg(0, Role.USER, new TextBlock("第一个需求")));
        List<AgentMessage> secondTurn = List.of(
                msg(0, Role.USER, new TextBlock("第一个需求")),
                msg(1, Role.ASSISTANT, new TextBlock("已写入"), new ToolUseBlock("call_1", "writeFile", "{}")),
                msg(2, Role.TOOL, ToolResultBlock.fresh("call_1", "writeFile", "成功", false, "tool_invocation#1")),
                msg(3, Role.USER, new TextBlock("第二个需求")));
        byte[] first = serializePrefix(builder.build("sys", firstTurn, usage));
        byte[] second = serializePrefix(builder.build("sys", secondTurn, usage));
        assertTrue(second.length > first.length);
        assertTrue(Arrays.equals(first, Arrays.copyOf(second, first.length)));
        assertEquals(sha256(first), sha256(Arrays.copyOf(second, first.length)));
        // 同一输入重复装配，前缀哈希必须完全一致
        assertEquals(sha256(first), sha256(serializePrefix(builder.build("sys", firstTurn, usage))));
        // 反向验证：systemPrompt 变化必须改变前缀哈希
        assertFalse(sha256(first).equals(sha256(serializePrefix(builder.build("sys2", firstTurn, usage)))));
    }

    private byte[] serializePrefix(PromptBundle bundle) throws Exception {
        ByteArrayOutputStream out = new ByteArrayOutputStream();
        out.write(bundle.systemPrompt().getBytes(StandardCharsets.UTF_8));
        for (ChatMessage message : bundle.messages()) {
            out.write(0);
            out.write(message.toString().getBytes(StandardCharsets.UTF_8));
        }
        return out.toByteArray();
    }

    private String sha256(byte[] bytes) throws Exception {
        return HexFormat.of().formatHex(MessageDigest.getInstance("SHA-256").digest(bytes));
    }
}
