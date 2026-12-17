package com.zmt.codemother.agent.retrieval;

import org.springframework.stereotype.Component;

import java.util.ArrayList;
import java.util.Comparator;
import java.util.LinkedHashSet;
import java.util.List;
import java.util.Locale;
import java.util.Map;
import java.util.Set;
import java.util.regex.Matcher;
import java.util.regex.Pattern;

/**
 * 任务开始时的相关文件候选集：只给路径清单、不注入正文，供模型自行决定读哪些文件。
 * 基于 CodeIndex 的文件名/路径/符号做轻量打分，不调用模型、不做向量检索。
 */
@Component
public class RelevantFileSet {

    public static final int DEFAULT_LIMIT = 12;
    private static final Pattern ASCII_TOKEN = Pattern.compile("[A-Za-z][A-Za-z0-9_$]*");
    private static final Pattern CAMEL_PART = Pattern.compile("[A-Z]+(?=[A-Z][a-z])|[A-Z]?[a-z]+|[A-Z]+|[0-9]+");

    private static final Set<String> STOP_WORDS = Set.of(
            "the", "and", "for", "with", "from", "this", "that", "into", "only", "not", "but",
            "file", "files", "code", "project", "src", "app", "vue", "js", "ts", "css", "html", "json",
            "component", "components", "page", "pages", "view", "views", "index", "main",
            "use", "using", "add", "update", "fix", "modify", "change", "create", "delete", "remove", "new",
            "please", "can", "you", "should", "need", "want", "make", "all", "run", "check", "test");

    private static final Map<String, String> ZH_HINTS = Map.ofEntries(
            Map.entry("登录", "login"), Map.entry("注册", "register"), Map.entry("用户", "user"),
            Map.entry("列表", "list"), Map.entry("管理", "manage"), Map.entry("页面", "page"),
            Map.entry("组件", "component"), Map.entry("路由", "router"), Map.entry("接口", "api"),
            Map.entry("样式", "style"), Map.entry("按钮", "button"), Map.entry("表单", "form"),
            Map.entry("弹窗", "modal"), Map.entry("搜索", "search"), Map.entry("详情", "detail"),
            Map.entry("新增", "create"), Map.entry("删除", "delete"), Map.entry("修改", "modify"),
            Map.entry("首页", "home"), Map.entry("头像", "avatar"), Map.entry("菜单", "menu"),
            Map.entry("图表", "chart"), Map.entry("应用", "app"), Map.entry("对话", "chat"),
            Map.entry("记忆", "memory"), Map.entry("计划", "plan"), Map.entry("统计", "stat"));

    private final CodeIndex codeIndex;

    public RelevantFileSet(CodeIndex codeIndex) {
        this.codeIndex = codeIndex;
    }

    public record Selection(List<String> candidates, int totalFiles) {
        public boolean isEmpty() {
            return candidates.isEmpty();
        }
    }

    private record Scored(String path, int score) {
    }

    public Selection select(long appId, String taskText) {
        return select(appId, taskText, DEFAULT_LIMIT);
    }

    public Selection select(long appId, String taskText, int limit) {
        CodeIndex.IndexSnapshot snapshot = codeIndex.snapshot(appId);
        Set<String> tokens = tokens(taskText);
        if (tokens.isEmpty() || snapshot.files().isEmpty()) {
            return new Selection(List.of(), snapshot.files().size());
        }
        List<Scored> scored = new ArrayList<>();
        for (CodeIndex.IndexedFile file : snapshot.files()) {
            int score = score(file, tokens);
            if (score > 0) {
                scored.add(new Scored(file.path(), score));
            }
        }
        scored.sort(Comparator.comparingInt(Scored::score).reversed()
                .thenComparingInt(s -> depth(s.path()))
                .thenComparing(Scored::path));
        int max = Math.max(1, Math.min(limit, 50));
        List<String> candidates = scored.stream().limit(max).map(Scored::path).toList();
        return new Selection(candidates, snapshot.files().size());
    }

    public String renderHint(long appId, String taskText) {
        Selection selection = select(appId, taskText);
        if (selection.isEmpty()) {
            return null;
        }
        StringBuilder sb = new StringBuilder();
        sb.append("[相关文件候选] 以下仅为路径清单（不含文件内容），按相关度排序，共 ")
                .append(selection.candidates().size())
                .append(" 个候选 / 项目共 ").append(selection.totalFiles()).append(" 个文件。\n")
                .append("请先用 glob / grep 定位、只读取完成任务所必需的文件（通常 ≤8 个），不要盲目读取全部候选：\n");
        for (String path : selection.candidates()) {
            sb.append("- ").append(path).append('\n');
        }
        return sb.toString().trim();
    }

    static Set<String> tokens(String text) {
        Set<String> tokens = new LinkedHashSet<>();
        if (text == null || text.isBlank()) {
            return tokens;
        }
        Matcher matcher = ASCII_TOKEN.matcher(text);
        while (matcher.find()) {
            String raw = matcher.group();
            addToken(tokens, raw.toLowerCase(Locale.ROOT));
            for (String part : raw.split("_|\\$")) {
                Matcher camel = CAMEL_PART.matcher(part);
                while (camel.find()) {
                    addToken(tokens, camel.group().toLowerCase(Locale.ROOT));
                }
            }
        }
        for (Map.Entry<String, String> entry : ZH_HINTS.entrySet()) {
            if (text.contains(entry.getKey())) {
                addToken(tokens, entry.getValue());
            }
        }
        return tokens;
    }

    private static void addToken(Set<String> tokens, String token) {
        if (token == null || token.length() < 2 || token.length() > 60 || STOP_WORDS.contains(token)) {
            return;
        }
        if (token.chars().allMatch(Character::isDigit)) {
            return;
        }
        tokens.add(token);
    }

    private static int score(CodeIndex.IndexedFile file, Set<String> tokens) {
        String pathLower = file.path().toLowerCase(Locale.ROOT);
        String nameLower = file.name().toLowerCase(Locale.ROOT);
        int dot = nameLower.lastIndexOf('.');
        String stem = dot > 0 ? nameLower.substring(0, dot) : nameLower;
        String[] segments = pathLower.split("/");
        int score = 0;
        for (String token : tokens) {
            if (stem.equals(token)) {
                score += 10;
            } else if (stem.contains(token)) {
                score += 5;
            } else if (nameLower.contains(token)) {
                score += 4;
            }
            boolean inSegment = false;
            for (String segment : segments) {
                if (segment.equals(token)) {
                    score += 3;
                    inSegment = true;
                    break;
                }
                if (segment.contains(token)) {
                    score += 1;
                    inSegment = true;
                }
            }
            if (!inSegment && pathLower.contains(token)) {
                score += 1;
            }
            for (CodeIndex.Symbol symbol : file.symbols()) {
                String symbolLower = symbol.name().toLowerCase(Locale.ROOT);
                if (symbolLower.equals(token)) {
                    score += 6;
                    break;
                }
                if (symbolLower.contains(token)) {
                    score += 3;
                    break;
                }
            }
        }
        return score;
    }

    private static int depth(String path) {
        int depth = 0;
        for (int i = 0; i < path.length(); i++) {
            if (path.charAt(i) == '/') {
                depth++;
            }
        }
        return depth;
    }
}