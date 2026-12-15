package com.zmt.codemother.agent.context;

import cn.hutool.json.JSONUtil;
import dev.langchain4j.agent.tool.ToolExecutionRequest;
import dev.langchain4j.data.message.AiMessage;
import dev.langchain4j.data.message.ChatMessage;
import dev.langchain4j.data.message.ToolExecutionResultMessage;
import dev.langchain4j.data.message.UserMessage;
import org.springframework.stereotype.Component;

import java.util.ArrayList;
import java.util.LinkedHashMap;
import java.util.List;
import java.util.Map;

/**
 * 把活跃的 AgentMessage 列表装配成模型可接受的 ChatMessage 列表。
 * 不变式：每个 tool_use 必然紧跟一个 tool_result；孤立结果丢弃；连续 user 合并。
 */
@Component
public class ContextBuilder {

    public static final String SUMMARY_OPEN = "<conversation_summary>";
    public static final String SUMMARY_CLOSE = "</conversation_summary>";
    public static final String MISSING_TOOL_RESULT = "工具调用未完成（运行中断）";

    public PromptBundle build(String systemPrompt, List<AgentMessage> activeMessages, ContextUsage usage) {
        List<AgentMessage> messages = activeMessages == null ? List.of() : activeMessages;
        List<ChatMessage> out = new ArrayList<>();
        StringBuilder pendingUser = new StringBuilder();
        int i = 0;
        while (i < messages.size()) {
            AgentMessage message = messages.get(i);
            switch (message.role()) {
                case USER -> {
                    appendUserText(pendingUser, joinText(message.blocks(), "\n"));
                    i++;
                }
                case SUMMARY -> {
                    flushUser(out, pendingUser);
                    String summary = findSummary(message);
                    if (summary != null && !summary.isBlank()) {
                        out.add(UserMessage.from(SUMMARY_OPEN + "\n" + summary + "\n" + SUMMARY_CLOSE));
                    }
                    i++;
                }
                case ASSISTANT -> {
                    flushUser(out, pendingUser);
                    out.add(toAiMessage(message));
                    List<ToolUseBlock> uses = toolUses(message);
                    if (!uses.isEmpty()) {
                        // 收集紧随其后的 TOOL 消息，按 toolUseId 配对
                        Map<String, ToolResultBlock> results = new LinkedHashMap<>();
                        int j = i + 1;
                        while (j < messages.size() && messages.get(j).role() == Role.TOOL) {
                            for (ContentBlock block : messages.get(j).blocks()) {
                                if (block instanceof ToolResultBlock r) {
                                    results.putIfAbsent(r.toolUseId(), r);
                                }
                            }
                            j++;
                        }
                        for (ToolUseBlock use : uses) {
                            ToolResultBlock result = results.get(use.id());
                            if (result == null) {
                                // 运行中断导致结果缺失，补一条合成错误结果，保证配对完整
                                out.add(ToolExecutionResultMessage.from(use.id(), use.name(), MISSING_TOOL_RESULT));
                            } else {
                                out.add(ToolExecutionResultMessage.from(use.id(), use.name(), renderResult(result)));
                            }
                        }
                        i = j;
                    } else {
                        i++;
                    }
                }
                // 前面没有对应 tool_use 的孤立工具结果直接丢弃
                case TOOL -> i++;
            }
        }
        flushUser(out, pendingUser);
        return new PromptBundle(systemPrompt, out, usage);
    }

    private AiMessage toAiMessage(AgentMessage message) {
        String text = joinText(message.blocks(), "");
        List<ToolExecutionRequest> requests = new ArrayList<>();
        for (ContentBlock block : message.blocks()) {
            if (block instanceof ToolUseBlock u) {
                requests.add(ToolExecutionRequest.builder()
                        .id(u.id())
                        .name(u.name())
                        .arguments(u.arguments() == null ? "{}" : u.arguments())
                        .build());
            }
        }
        return AiMessage.from(text == null ? "" : text, requests);
    }

    private List<ToolUseBlock> toolUses(AgentMessage message) {
        List<ToolUseBlock> uses = new ArrayList<>();
        for (ContentBlock block : message.blocks()) {
            if (block instanceof ToolUseBlock u) {
                uses.add(u);
            }
        }
        return uses;
    }

    private String findSummary(AgentMessage message) {
        for (ContentBlock block : message.blocks()) {
            if (block instanceof SummaryBlock s) {
                return s.summary();
            }
        }
        return null;
    }

    private String renderResult(ToolResultBlock result) {
        if (result.folded()) {
            Map<String, Object> ref = new LinkedHashMap<>();
            ref.put("type", "result_ref");
            ref.put("ref", result.resultRef());
            ref.put("digest", result.digest());
            return JSONUtil.toJsonStr(ref);
        }
        return result.content() == null ? "" : result.content();
    }

    private String joinText(List<ContentBlock> blocks, String separator) {
        StringBuilder sb = new StringBuilder();
        for (ContentBlock block : blocks) {
            if (block instanceof TextBlock t && t.text() != null) {
                if (sb.length() > 0) {
                    sb.append(separator);
                }
                sb.append(t.text());
            }
        }
        return sb.toString();
    }

    private void appendUserText(StringBuilder pendingUser, String text) {
        if (text == null || text.isEmpty()) {
            return;
        }
        if (pendingUser.length() > 0) {
            pendingUser.append("\n\n");
        }
        pendingUser.append(text);
    }

    private void flushUser(List<ChatMessage> out, StringBuilder pendingUser) {
        if (pendingUser.length() > 0) {
            out.add(UserMessage.from(pendingUser.toString()));
            pendingUser.setLength(0);
        }
    }
}