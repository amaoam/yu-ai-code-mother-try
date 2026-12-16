package com.zmt.codemother.agent.memory;

import cn.hutool.core.util.StrUtil;

import java.util.ArrayList;
import java.util.LinkedHashMap;
import java.util.List;
import java.util.Map;
import java.util.regex.Pattern;

/**
 * 从上下文压缩摘要中抽取记忆候选（纯函数）。
 * <p>
 * 只抽取两节：
 * <ul>
 *   <li>「硬性约束」→ REQUIREMENT（重要度 4）</li>
 *   <li>「技术栈与工程约定」→ TECH（重要度 3）</li>
 * </ul>
 * 候选只写入 PENDING 状态，必须经确认才生效，避免模型误判被固化。
 */
public final class MemoryCandidateParser {

    private static final Pattern BULLET = Pattern.compile("^\\s*(?:[-*•]|\\d+[.、)])\\s*");

    private static final int MAX_TOPIC_CHARS = 40;

    private static final int MAX_CONTENT_CHARS = 500;

    private MemoryCandidateParser() {
    }

    public record Candidate(MemorySection section, String topic, String content, int importance) {
    }

    public static List<Candidate> parse(String summary) {
        if (StrUtil.isBlank(summary)) {
            return List.of();
        }
        Map<String, Candidate> byKey = new LinkedHashMap<>();
        MemorySection current = null;
        int importance = 3;
        for (String rawLine : summary.split("\\r?\\n")) {
            String line = rawLine.trim();
            if (line.startsWith("#")) {
                String heading = line.replaceFirst("^#+\\s*", "");
                if (heading.contains("硬性约束")) {
                    current = MemorySection.REQUIREMENT;
                    importance = 4;
                } else if (heading.contains("技术栈")) {
                    current = MemorySection.TECH;
                    importance = 3;
                } else {
                    current = null;
                }
                continue;
            }
            if (current == null || line.isEmpty()) {
                continue;
            }
            String content = BULLET.matcher(line).replaceFirst("").trim();
            if (content.isEmpty() || content.equals("无") || content.startsWith("（无") || content.startsWith("(无")) {
                continue;
            }
            if (content.length() > MAX_CONTENT_CHARS) {
                content = content.substring(0, MAX_CONTENT_CHARS);
            }
            String topic = extractTopic(content);
            String key = current.name() + "|" + topic + "|" + content;
            byKey.putIfAbsent(key, new Candidate(current, topic, content, importance));
        }
        return new ArrayList<>(byKey.values());
    }

    private static String extractTopic(String content) {
        int idx = -1;
        int cn = content.indexOf('：');
        int en = content.indexOf(':');
        int semi = content.indexOf("——");
        if (cn >= 0) {
            idx = cn;
        } else if (en >= 0) {
            idx = en;
        } else if (semi >= 0) {
            idx = semi;
        }
        String topic = idx > 0 ? content.substring(0, idx).trim() : content;
        topic = topic.replaceAll("^[：:，,。.；;！!？?\\s]+", "")
                .replaceAll("[：:，,。.；;！!？?\\s]+$", "").trim();
        if (topic.isEmpty()) {
            topic = content;
        }
        if (topic.length() > MAX_TOPIC_CHARS) {
            topic = topic.substring(0, MAX_TOPIC_CHARS);
        }
        return topic;
    }
}
