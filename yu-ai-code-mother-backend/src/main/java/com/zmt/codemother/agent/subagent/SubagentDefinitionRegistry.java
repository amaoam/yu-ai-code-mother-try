package com.zmt.codemother.agent.subagent;

import com.zmt.codemother.workspace.WorkspaceRoot;
import jakarta.annotation.PostConstruct;
import org.springframework.beans.factory.annotation.Autowired;
import lombok.extern.slf4j.Slf4j;
import org.springframework.core.io.Resource;
import org.springframework.core.io.support.PathMatchingResourcePatternResolver;
import org.springframework.stereotype.Component;

import java.io.IOException;
import java.nio.charset.StandardCharsets;
import java.nio.file.Files;
import java.nio.file.Path;
import java.util.ArrayList;
import java.util.HashMap;
import java.util.LinkedHashMap;
import java.util.List;
import java.util.Map;
import java.util.TreeMap;
import java.util.regex.Pattern;
import java.util.stream.Stream;

/**
 * 子代理定义注册表：内置定义来自 classpath:agents/*.md，项目级定义放在
 * <metaDir>/agents/<name>.md 并可覆盖同名内置定义。
 */
@Slf4j
@Component
public class SubagentDefinitionRegistry {

    private static final String BUILTIN_LOCATION = "classpath*:agents/*.md";
    private static final String PROJECT_AGENTS_DIR = "agents";
    private static final Pattern NAME_PATTERN = Pattern.compile("[a-z0-9][a-z0-9-]{0,63}");

    private final Map<String, SubagentDefinition> builtin = new LinkedHashMap<>();

    @Autowired
    private WorkspaceRoot workspaceRoot;

    @PostConstruct
    public void init() {
        builtin.clear();
        PathMatchingResourcePatternResolver resolver = new PathMatchingResourcePatternResolver();
        try {
            Resource[] resources = resolver.getResources(BUILTIN_LOCATION);
            for (Resource resource : resources) {
                String fileName = resource.getFilename();
                if (fileName == null || !fileName.endsWith(".md")) {
                    continue;
                }
                try {
                    String text = new String(resource.getInputStream().readAllBytes(), StandardCharsets.UTF_8);
                    SubagentDefinition definition = parse(fileName, text);
                    builtin.put(definition.name(), definition);
                } catch (Exception e) {
                    log.error("解析内置子代理定义失败 file={}：{}", fileName, e.getMessage());
                }
            }
        } catch (IOException e) {
            log.error("扫描内置子代理定义失败：{}", e.getMessage());
        }
        log.info("子代理定义注册完成，内置 {} 个: {}", builtin.size(), builtin.keySet());
    }

    /**
     * 指定应用的可用子代理列表（项目级覆盖同名内置定义）
     */
    public List<SubagentDefinition> list(long appId) {
        Map<String, SubagentDefinition> merged = new TreeMap<>(builtin);
        for (SubagentDefinition definition : projectDefinitions(appId)) {
            merged.put(definition.name(), definition);
        }
        return List.copyOf(merged.values());
    }

    /**
     * 查找子代理定义，找不到返回 null
     */
    public SubagentDefinition find(long appId, String name) {
        if (name == null || name.isBlank()) {
            return null;
        }
        String normalized = name.trim();
        for (SubagentDefinition definition : projectDefinitions(appId)) {
            if (definition.name().equals(normalized)) {
                return definition;
            }
        }
        return builtin.get(normalized);
    }

    /**
     * 给模型看的子代理目录（名称 + 描述）
     */
    public String catalog(long appId) {
        List<SubagentDefinition> definitions = list(appId);
        if (definitions.isEmpty()) {
            return "（暂无可用子代理）";
        }
        StringBuilder sb = new StringBuilder();
        for (SubagentDefinition definition : definitions) {
            sb.append("- ").append(definition.name()).append(": ")
                    .append(definition.description()).append('\n');
        }
        return sb.toString().trim();
    }

    private List<SubagentDefinition> projectDefinitions(long appId) {
        if (workspaceRoot == null || appId <= 0) {
            return List.of();
        }
        Path dir = workspaceRoot.metaDir(appId).resolve(PROJECT_AGENTS_DIR);
        if (!Files.isDirectory(dir)) {
            return List.of();
        }
        List<SubagentDefinition> definitions = new ArrayList<>();
        try (Stream<Path> stream = Files.list(dir)) {
            List<Path> files = stream.filter(Files::isRegularFile)
                    .filter(p -> p.getFileName().toString().endsWith(".md"))
                    .sorted()
                    .toList();
            for (Path file : files) {
                try {
                    String text = Files.readString(file, StandardCharsets.UTF_8);
                    definitions.add(parse(file.getFileName().toString(), text));
                } catch (Exception e) {
                    log.warn("跳过非法项目级子代理定义 file={}：{}", file, e.getMessage());
                }
            }
        } catch (IOException e) {
            log.warn("读取项目级子代理定义失败 appId={}：{}", appId, e.getMessage());
        }
        return definitions;
    }

    static SubagentDefinition parse(String fileName, String text) {
        String name = fileName.endsWith(".md") ? fileName.substring(0, fileName.length() - 3) : fileName;
        if (!NAME_PATTERN.matcher(name).matches()) {
            throw new IllegalArgumentException("子代理名称不合法（只允许小写字母、数字、连字符）: " + name);
        }
        String normalized = text.replace("\r\n", "\n").replace("\r", "\n");
        if (!normalized.startsWith("---")) {
            throw new IllegalArgumentException("缺少 frontmatter（首行必须是 ---）: " + name);
        }
        int firstLineEnd = normalized.indexOf('\n');
        if (firstLineEnd < 0) {
            throw new IllegalArgumentException("frontmatter 未闭合: " + name);
        }
        int closing = normalized.indexOf("\n---", firstLineEnd);
        if (closing < 0) {
            throw new IllegalArgumentException("frontmatter 未闭合: " + name);
        }
        String front = normalized.substring(firstLineEnd + 1, closing);
        int bodyStart = closing + 4;
        if (bodyStart < normalized.length() && normalized.charAt(bodyStart) == '\n') {
            bodyStart++;
        }
        String body = normalized.substring(Math.min(bodyStart, normalized.length())).trim();
        if (body.isEmpty()) {
            throw new IllegalArgumentException("子代理定义正文为空: " + name);
        }
        Map<String, String> meta = new HashMap<>();
        for (String line : front.split("\n")) {
            String trimmed = line.trim();
            if (trimmed.isEmpty() || trimmed.startsWith("#")) {
                continue;
            }
            int idx = trimmed.indexOf(':');
            if (idx <= 0) {
                continue;
            }
            meta.put(trimmed.substring(0, idx).trim(), stripQuotes(trimmed.substring(idx + 1).trim()));
        }
        List<String> allowedTools = splitList(meta.get("allowedTools"));
        List<String> allowedPaths = splitList(meta.get("allowedPaths"));
        if (allowedPaths.isEmpty()) {
            allowedPaths = List.of("**");
        }
        int maxTurns = parseInt(meta.get("maxTurns"), 12, 1, 100, "maxTurns", name);
        long timeoutSeconds = parseTimeoutSeconds(meta.get("timeout"), name);
        long tokenBudget = parseLong(meta.get("tokenBudget"), 30000L, 0L, 10_000_000L, "tokenBudget", name);
        return new SubagentDefinition(name, meta.getOrDefault("description", ""), body,
                allowedTools, allowedPaths, maxTurns, timeoutSeconds, tokenBudget);
    }

    private static List<String> splitList(String raw) {
        if (raw == null || raw.isBlank()) {
            return List.of();
        }
        String s = raw.trim();
        if ((s.startsWith("[") && s.endsWith("]")) || (s.startsWith("(") && s.endsWith(")"))) {
            s = s.substring(1, s.length() - 1).trim();
        }
        List<String> result = new ArrayList<>();
        StringBuilder current = new StringBuilder();
        int depth = 0;
        for (int i = 0; i < s.length(); i++) {
            char c = s.charAt(i);
            if (c == '{' || c == '[' || c == '(') {
                depth++;
            } else if (c == '}' || c == ']' || c == ')') {
                depth = Math.max(0, depth - 1);
            }
            if ((c == ',' || c == ';' || c == '\n') && depth == 0) {
                addListValue(result, current);
                current.setLength(0);
            } else {
                current.append(c);
            }
        }
        addListValue(result, current);
        return List.copyOf(result);
    }

    private static void addListValue(List<String> result, StringBuilder current) {
        String value = stripQuotes(current.toString().trim());
        if (!value.isEmpty()) {
            result.add(value);
        }
    }

    private static String stripQuotes(String value) {
        if (value.length() >= 2) {
            char first = value.charAt(0);
            char last = value.charAt(value.length() - 1);
            if ((first == '"' && last == '"') || (first == '\'' && last == '\'')) {
                return value.substring(1, value.length() - 1).trim();
            }
        }
        return value;
    }

    private static int parseInt(String raw, int defaultValue, int min, int max, String key, String name) {
        if (raw == null || raw.isBlank()) {
            return defaultValue;
        }
        try {
            int value = Integer.parseInt(raw.trim());
            if (value < min || value > max) {
                throw new IllegalArgumentException(key + " 超出范围 [" + min + ", " + max + "]");
            }
            return value;
        } catch (NumberFormatException e) {
            throw new IllegalArgumentException(name + " 的 " + key + " 不是整数: " + raw);
        }
    }

    private static long parseLong(String raw, long defaultValue, long min, long max, String key, String name) {
        if (raw == null || raw.isBlank()) {
            return defaultValue;
        }
        try {
            long value = Long.parseLong(raw.trim());
            if (value < min || value > max) {
                throw new IllegalArgumentException(key + " 超出范围 [" + min + ", " + max + "]");
            }
            return value;
        } catch (NumberFormatException e) {
            throw new IllegalArgumentException(name + " 的 " + key + " 不是整数: " + raw);
        }
    }

    private static long parseTimeoutSeconds(String raw, String name) {
        if (raw == null || raw.isBlank()) {
            return 120L;
        }
        String s = raw.trim().toLowerCase();
        try {
            long value;
            if (s.endsWith("ms")) {
                value = Math.max(1L, Long.parseLong(s.substring(0, s.length() - 2).trim()) / 1000L);
            } else if (s.endsWith("s")) {
                value = Long.parseLong(s.substring(0, s.length() - 1).trim());
            } else if (s.endsWith("m")) {
                value = Long.parseLong(s.substring(0, s.length() - 1).trim()) * 60L;
            } else if (s.endsWith("h")) {
                value = Long.parseLong(s.substring(0, s.length() - 1).trim()) * 3600L;
            } else {
                value = Long.parseLong(s);
            }
            if (value <= 0 || value > 3600) {
                throw new IllegalArgumentException("timeout 超出范围 (0, 3600] 秒");
            }
            return value;
        } catch (NumberFormatException e) {
            throw new IllegalArgumentException(name + " 的 timeout 格式无效: " + raw);
        }
    }
}