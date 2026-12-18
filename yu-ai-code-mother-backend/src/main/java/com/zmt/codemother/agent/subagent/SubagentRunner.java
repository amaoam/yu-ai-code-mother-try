package com.zmt.codemother.agent.subagent;

import cn.hutool.core.util.IdUtil;
import cn.hutool.json.JSONArray;
import cn.hutool.json.JSONObject;
import cn.hutool.json.JSONUtil;
import com.zmt.codemother.agent.AgentEmitter;
import com.zmt.codemother.agent.AgentLoop;
import com.zmt.codemother.agent.AgentTask;
import com.zmt.codemother.agent.RunMode;
import com.zmt.codemother.agent.retrieval.CodeIndex;
import com.zmt.codemother.agent.run.RunCancelledException;
import com.zmt.codemother.exception.BusinessException;
import com.zmt.codemother.workspace.WorkspaceRoot;
import dev.langchain4j.agent.tool.ToolExecutionRequest;
import jakarta.annotation.Resource;
import lombok.extern.slf4j.Slf4j;
import org.springframework.beans.factory.annotation.Autowired;
import org.springframework.context.annotation.Lazy;
import org.springframework.stereotype.Service;

import java.io.IOException;
import java.nio.charset.StandardCharsets;
import java.nio.file.FileVisitResult;
import java.nio.file.Files;
import java.nio.file.Path;
import java.nio.file.SimpleFileVisitor;
import java.nio.file.StandardCopyOption;
import java.nio.file.attribute.BasicFileAttributes;
import java.util.ArrayList;
import java.util.HashMap;
import java.util.LinkedHashSet;
import java.util.List;
import java.util.Map;
import java.util.Objects;
import java.util.Set;
import java.util.TreeSet;
import java.util.concurrent.CompletableFuture;
import java.util.concurrent.ExecutionException;
import java.util.concurrent.ExecutorService;
import java.util.concurrent.Executors;
import java.util.concurrent.TimeUnit;
import java.util.concurrent.TimeoutException;
import java.util.concurrent.atomic.AtomicInteger;

/**
 * 子代理执行器：在独立 runId、独立 transcript、独立上下文中运行 agents/<name>.md 定义的任务。
 * 文件改动先写入隔离副本 stagingRoot，结束后产出补丁交回主 Agent 合并。
 */
@Slf4j
@Service
public class SubagentRunner {

    public static final String STATUS_COMPLETED = "COMPLETED";
    public static final String STATUS_FAILED = "FAILED";
    public static final String STATUS_TIMEOUT = "TIMEOUT";
    public static final String STATUS_BUDGET_EXCEEDED = "BUDGET_EXCEEDED";
    public static final String STATUS_MAX_TURNS = "MAX_TURNS";

    public static final String PHASE_STARTED = "started";
    public static final String PHASE_TOOL = "tool";
    public static final String PHASE_FINISHED = "finished";

    /**
     * 子代理禁止使用的工具：不能再派发子代理，也不能直接合并补丁
     */
    private static final Set<String> FORBIDDEN_TOOLS = Set.of("task", "applyPatch");
    private static final int MAX_ATTACHMENT_FILES = 20;
    private static final int MAX_ATTACHMENT_CHARS = 20_000;
    private static final int MAX_TOOL_DETAIL_CHARS = 500;
    private static final int MAX_SUMMARY_CHARS = 400;
    private static final int MAX_FINDINGS = 10;
    private static final int MAX_FINDING_CHARS = 160;
    private static final long CANCEL_GRACE_SECONDS = 5L;
    private static final ExecutorService EXECUTOR = Executors.newVirtualThreadPerTaskExecutor();

    /** 延迟注入，避免 TaskTool → SubagentRunner → AgentLoop → ToolRegistry → TaskTool 的循环依赖 */
    @Lazy
    @Autowired
    private AgentLoop agentLoop;

    @Resource
    private WorkspaceRoot workspaceRoot;

    @Resource
    private SubagentDefinitionRegistry definitionRegistry;

    @Resource
    private PatchStore patchStore;

    /**
     * 执行一次子代理任务；定义不存在或任何异常都会返回结构化结果，不向主 Agent 抛异常。
     */
    public SubagentResult run(long appId, String name, String taskPrompt, List<String> attachments,
                              AgentEmitter parentEmitter) {
        long startedAt = System.currentTimeMillis();
        SubagentDefinition definition = definitionRegistry == null ? null : definitionRegistry.find(appId, name);
        if (definition == null) {
            String available = definitionRegistry == null ? "" : definitionRegistry.catalog(appId);
            return SubagentResult.builder()
                    .name(name == null ? "" : name)
                    .status(STATUS_FAILED)
                    .reason("未找到子代理定义: " + name + "；可用子代理: " + available)
                    .summary("未找到子代理定义: " + name)
                    .findings(List.of())
                    .patches(List.of())
                    .denials(List.of())
                    .durationMs(System.currentTimeMillis() - startedAt)
                    .build();
        }
        String subRunId = "sub_" + IdUtil.fastSimpleUUID();
        SubagentRuntime runtime = new SubagentRuntime(subRunId, appId);
        List<String> allowedTools = definition.allowedTools().stream()
                .filter(tool -> !FORBIDDEN_TOOLS.contains(tool))
                .toList();
        Path projectRoot = workspaceRoot.vueProjectDir(appId);
        Path stagingRoot = workspaceRoot.subagentWorkDir(appId, subRunId);
        SubagentScope scope = new SubagentScope(appId, subRunId, definition.name(), stagingRoot,
                allowedTools, definition.allowedPaths());
        SubagentEmitter emitter = new SubagentEmitter(subRunId, definition.name(), parentEmitter);
        String status = STATUS_COMPLETED;
        String reason = null;
        long timeoutSeconds = definition.timeoutSeconds() > 0 ? definition.timeoutSeconds() : 120L;
        boolean stagingReady = false;
        try {
            copyProject(projectRoot, stagingRoot);
            stagingReady = true;
            SubagentScope.enter(scope);
            emit(parentEmitter, SubagentEvent.builder()
                    .subRunId(subRunId).name(definition.name()).phase(PHASE_STARTED).status("RUNNING")
                    .detail("子代理开始执行，允许工具: " + allowedTools + "，允许路径: " + definition.allowedPaths())
                    .findings(List.of()).denials(List.of()).durationMs(0L).toolCount(0)
                    .build());
            AgentTask task = AgentTask.builder()
                    .appId(appId)
                    .mode(RunMode.REACT)
                    .systemPrompt(buildSystemPrompt(definition, allowedTools))
                    .userMessage(buildUserMessage(taskPrompt, attachments, stagingRoot))
                    .toolsEnabled(true)
                    .maxTurns(definition.maxTurns())
                    .runtime(runtime)
                    .subagent(true)
                    .subagentName(definition.name())
                    .subRunId(subRunId)
                    .allowedTools(allowedTools)
                    .tokenBudget(definition.tokenBudget())
                    .build();
            CompletableFuture<Void> future = agentLoop.run(task, emitter);
            try {
                future.get(timeoutSeconds, TimeUnit.SECONDS);
            } catch (TimeoutException e) {
                status = STATUS_TIMEOUT;
                reason = "子代理执行超时（超过 " + timeoutSeconds + " 秒），已终止；主 Agent 可重派或降级为本地执行";
                runtime.cancelToken().requestCancel(reason);
                try {
                    future.get(CANCEL_GRACE_SECONDS, TimeUnit.SECONDS);
                } catch (Exception ignored) {
                    // 取消后的收尾异常无需覆盖超时结论
                }
            } catch (ExecutionException e) {
                Throwable cause = unwrap(e.getCause());
                if (cause instanceof SubagentBudgetExceededException) {
                    status = STATUS_BUDGET_EXCEEDED;
                    reason = cause.getMessage();
                } else if (cause instanceof RunCancelledException) {
                    status = STATUS_FAILED;
                    reason = "子代理执行被取消: " + cause.getMessage();
                } else if (cause instanceof BusinessException
                        && cause.getMessage() != null && cause.getMessage().contains("工具调用轮次超限")) {
                    status = STATUS_MAX_TURNS;
                    reason = cause.getMessage();
                } else {
                    status = STATUS_FAILED;
                    reason = "子代理执行失败: " + messageOf(cause);
                }
            } catch (InterruptedException e) {
                Thread.currentThread().interrupt();
                status = STATUS_FAILED;
                reason = "子代理执行被中断";
                runtime.cancelToken().requestCancel(reason);
            }
        } catch (Exception e) {
            status = STATUS_FAILED;
            reason = "子代理准备阶段失败: " + messageOf(e);
            log.error("子代理准备阶段失败 appId={} name={}", appId, definition.name(), e);
        } finally {
            SubagentScope.exit();
        }

        String rawText = emitter.rawText();
        emitter.parseOutput();
        List<String> findings = emitter.findings();
        String summary = emitter.summary();
        if (summary == null || summary.isBlank()) {
            summary = STATUS_COMPLETED.equals(status)
                    ? (rawText.isBlank() ? "（子代理未返回文本输出）" : tail(rawText.trim(), 800))
                    : (reason == null ? "子代理执行失败" : reason);
        }
        List<PatchInfo> patchInfos = stagingReady
                ? collectPatches(appId, stagingRoot, projectRoot)
                : List.of();
        List<SubagentDenial> denials = scope.denials();
        String transcriptPath = workspaceRoot.subagentTranscriptFile(appId, subRunId).toString();
        long durationMs = System.currentTimeMillis() - startedAt;
        int toolCalls = emitter.toolCount();
        long tokensUsed = runtime.tokensUsed();
        SubagentResult result = SubagentResult.builder()
                .subRunId(subRunId)
                .name(definition.name())
                .status(status)
                .reason(reason)
                .summary(summary)
                .findings(findings)
                .patches(patchInfos)
                .denials(denials)
                .durationMs(durationMs)
                .toolCalls(toolCalls)
                .tokensUsed(tokensUsed)
                .transcriptPath(transcriptPath)
                .build();
        emit(parentEmitter, SubagentEvent.builder()
                .subRunId(subRunId).name(definition.name()).phase(PHASE_FINISHED).status(status)
                .summary(summary).detail(reason)
                .findings(findings)
                .denials(denials.stream().map(SubagentDenial::reason).toList())
                .durationMs(durationMs).toolCount(toolCalls)
                .build());
        log.info("子代理执行结束 appId={} name={} subRunId={} status={} 工具调用={} tokens={} 耗时={}ms 补丁={} 拒绝={}",
                appId, definition.name(), subRunId, status, toolCalls, tokensUsed, durationMs,
                patchInfos.size(), denials.size());
        return result;
    }

    private static String truncate(String value, int max) {
        if (value == null || value.length() <= max) {
            return value;
        }
        return value.substring(0, max) + "…";
    }

    private String buildSystemPrompt(SubagentDefinition definition, List<String> allowedTools) {
        return definition.systemPrompt() + "\n\n## 子代理运行规则\n"
                + "- 你是子代理「" + definition.name() + "」，只能看到本次任务提示词与显式附件，看不到主对话历史。\n"
                + "- 允许使用的工具: " + allowedTools + "；允许访问的路径: " + definition.allowedPaths()
                + "。越权调用会被拒绝，拒绝记录会回传给主 Agent。\n"
                + "- 不能派发其他子代理，也不能直接合并补丁；你的文件改动写在隔离副本中，结束后生成补丁交由主 Agent 合并。\n"
                + "- 最终回复必须是一个 JSON 对象：{\"summary\":\"结论摘要\",\"findings\":[\"发现1\",\"发现2\"]}，"
                + "可以放在 ```json 代码块中，不要输出额外说明。\n"
                + "- 结论要紧凑：summary 不超过 300 字；findings 最多 10 条、每条不超过 120 字，按重要度从高到低排序。"
                + "详细分析过程保留在你的 transcript 中，主 Agent 只接收这份精简结果。";
    }

    private String buildUserMessage(String taskPrompt, List<String> attachments, Path stagingRoot) {
        StringBuilder sb = new StringBuilder("## 任务\n").append(taskPrompt == null ? "" : taskPrompt.trim());
        if (attachments == null || attachments.isEmpty()) {
            return sb.toString();
        }
        sb.append("\n\n## 显式附件\n");
        int count = 0;
        for (String raw : attachments) {
            if (raw == null || raw.isBlank()) {
                continue;
            }
            if (count >= MAX_ATTACHMENT_FILES) {
                sb.append("\n（附件数量超过上限 ").append(MAX_ATTACHMENT_FILES).append("，其余已忽略）\n");
                break;
            }
            String rel = raw.trim().replace('\\', '/');
            try {
                Path file = stagingRoot.resolve(rel).normalize();
                if (!file.startsWith(stagingRoot)) {
                    sb.append("\n### ").append(rel).append("\n（附件路径越界，已忽略）\n");
                    continue;
                }
                if (!Files.isRegularFile(file)) {
                    sb.append("\n### ").append(rel).append("\n（文件不存在，已忽略）\n");
                    continue;
                }
                String content = Files.readString(file, StandardCharsets.UTF_8);
                if (content.length() > MAX_ATTACHMENT_CHARS) {
                    content = content.substring(0, MAX_ATTACHMENT_CHARS) + "\n...（附件内容过长已截断）";
                }
                sb.append("\n### ").append(rel).append("\n\n").append(content).append("\n");
                count++;
            } catch (Exception e) {
                sb.append("\n### ").append(rel).append("\n（读取失败: ").append(e.getMessage()).append("）\n");
            }
        }
        return sb.toString();
    }

    private void copyProject(Path source, Path target) throws IOException {
        if (Files.exists(target)) {
            deleteRecursively(target);
        }
        Files.createDirectories(target);
        if (!Files.isDirectory(source)) {
            return;
        }
        Files.walkFileTree(source, new SimpleFileVisitor<>() {
            @Override
            public FileVisitResult preVisitDirectory(Path dir, BasicFileAttributes attrs) throws IOException {
                if (!dir.equals(source) && CodeIndex.IGNORED_NAMES.contains(dir.getFileName().toString())) {
                    return FileVisitResult.SKIP_SUBTREE;
                }
                Files.createDirectories(target.resolve(source.relativize(dir)));
                return FileVisitResult.CONTINUE;
            }

            @Override
            public FileVisitResult visitFile(Path file, BasicFileAttributes attrs) throws IOException {
                if (CodeIndex.isIgnoredFile(file.getFileName().toString())) {
                    return FileVisitResult.CONTINUE;
                }
                Path dest = target.resolve(source.relativize(file));
                if (dest.getParent() != null) {
                    Files.createDirectories(dest.getParent());
                }
                Files.copy(file, dest, StandardCopyOption.REPLACE_EXISTING);
                return FileVisitResult.CONTINUE;
            }

            @Override
            public FileVisitResult visitFileFailed(Path file, IOException exc) {
                return FileVisitResult.CONTINUE;
            }
        });
    }

    private void deleteRecursively(Path dir) throws IOException {
        try (var walk = Files.walk(dir)) {
            List<Path> paths = walk.sorted(java.util.Comparator.reverseOrder()).toList();
            for (Path path : paths) {
                Files.deleteIfExists(path);
            }
        }
    }

    private List<PatchInfo> collectPatches(long appId, Path stagingRoot, Path projectRoot) {
        Map<String, Path> base = listFiles(projectRoot);
        Map<String, Path> work = listFiles(stagingRoot);
        Set<String> paths = new TreeSet<>();
        paths.addAll(base.keySet());
        paths.addAll(work.keySet());
        List<PatchInfo> result = new ArrayList<>();
        for (String rel : paths) {
            Path basePath = base.get(rel);
            Path newPath = work.get(rel);
            try {
                String baseHash = basePath == null ? null : PatchStore.sha256(Files.readAllBytes(basePath));
                String newHash = newPath == null ? null : PatchStore.sha256(Files.readAllBytes(newPath));
                if (Objects.equals(baseHash, newHash)) {
                    continue;
                }
                if ((basePath != null && !CodeIndex.isTextFile(rel)) || (newPath != null && !CodeIndex.isTextFile(rel))) {
                    log.debug("跳过二进制文件的补丁生成: {}", rel);
                    continue;
                }
                String type = basePath == null ? PatchStore.TYPE_ADDED
                        : (newPath == null ? PatchStore.TYPE_DELETED : PatchStore.TYPE_MODIFIED);
                String baseContent = basePath == null ? null : Files.readString(basePath, StandardCharsets.UTF_8);
                String newContent = newPath == null ? null : Files.readString(newPath, StandardCharsets.UTF_8);
                int[] lineChanges = countLineChanges(baseContent, newContent);
                String patchId = "patch_" + IdUtil.fastSimpleUUID();
                FilePatch patch = FilePatch.builder()
                        .patchId(patchId).appId(appId).path(rel).type(type)
                        .baseHash(baseHash).newHash(newHash)
                        .baseContent(baseContent).newContent(newContent)
                        .linesAdded(lineChanges[0]).linesRemoved(lineChanges[1])
                        .build();
                patchStore.put(patch);
                result.add(PatchInfo.builder()
                        .patchId(patchId).path(rel).type(type)
                        .baseHash(baseHash).newHash(newHash)
                        .linesAdded(lineChanges[0]).linesRemoved(lineChanges[1])
                        .build());
            } catch (Exception e) {
                log.warn("生成补丁失败 path={}：{}", rel, e.getMessage());
            }
        }
        return List.copyOf(result);
    }

    private Map<String, Path> listFiles(Path root) {
        Map<String, Path> result = new HashMap<>();
        if (root == null || !Files.isDirectory(root)) {
            return result;
        }
        try {
            Files.walkFileTree(root, new SimpleFileVisitor<>() {
                @Override
                public FileVisitResult preVisitDirectory(Path dir, BasicFileAttributes attrs) {
                    if (!dir.equals(root) && CodeIndex.IGNORED_NAMES.contains(dir.getFileName().toString())) {
                        return FileVisitResult.SKIP_SUBTREE;
                    }
                    return FileVisitResult.CONTINUE;
                }

                @Override
                public FileVisitResult visitFile(Path file, BasicFileAttributes attrs) {
                    String name = file.getFileName().toString();
                    if (!CodeIndex.isIgnoredFile(name)) {
                        String rel = root.relativize(file).toString().replace('\\', '/');
                        result.put(rel, file);
                    }
                    return FileVisitResult.CONTINUE;
                }

                @Override
                public FileVisitResult visitFileFailed(Path file, IOException exc) {
                    return FileVisitResult.CONTINUE;
                }
            });
        } catch (IOException e) {
            log.warn("扫描目录失败 {}：{}", root, e.getMessage());
        }
        return result;
    }

    private static int[] countLineChanges(String baseContent, String newContent) {
        List<String> baseLines = baseContent == null ? List.of() : splitLines(baseContent);
        List<String> newLines = newContent == null ? List.of() : splitLines(newContent);
        Map<String, Integer> baseCount = new HashMap<>();
        for (String line : baseLines) {
            baseCount.merge(line, 1, Integer::sum);
        }
        Map<String, Integer> newCount = new HashMap<>();
        for (String line : newLines) {
            newCount.merge(line, 1, Integer::sum);
        }
        int added = 0;
        int removed = 0;
        for (Map.Entry<String, Integer> entry : newCount.entrySet()) {
            int baseOccurrences = baseCount.getOrDefault(entry.getKey(), 0);
            if (entry.getValue() > baseOccurrences) {
                added += entry.getValue() - baseOccurrences;
            }
        }
        for (Map.Entry<String, Integer> entry : baseCount.entrySet()) {
            int newOccurrences = newCount.getOrDefault(entry.getKey(), 0);
            if (entry.getValue() > newOccurrences) {
                removed += entry.getValue() - newOccurrences;
            }
        }
        return new int[]{added, removed};
    }

    private static List<String> splitLines(String text) {
        List<String> lines = new ArrayList<>();
        for (String line : text.split("\n", -1)) {
            lines.add(line);
        }
        return lines;
    }

    private static void emit(AgentEmitter parentEmitter, SubagentEvent event) {
        if (parentEmitter == null) {
            return;
        }
        try {
            parentEmitter.onSubagentEvent(event);
        } catch (Exception e) {
            log.warn("推送子代理事件失败 subRunId={}：{}", event.getSubRunId(), e.getMessage());
        }
    }

    private static Throwable unwrap(Throwable error) {
        if ((error instanceof java.util.concurrent.CompletionException || error instanceof ExecutionException)
                && error.getCause() != null) {
            return unwrap(error.getCause());
        }
        return error;
    }

    private static String messageOf(Throwable error) {
        if (error == null) {
            return "未知错误";
        }
        return error.getMessage() == null || error.getMessage().isBlank()
                ? error.getClass().getSimpleName()
                : error.getMessage();
    }

    private static String tail(String text, int maxLength) {
        if (text == null || text.length() <= maxLength) {
            return text == null ? "" : text;
        }
        return "…" + text.substring(text.length() - maxLength);
    }

    /**
     * 子代理 emitter：收集最终回复文本，把工具调用过程转成过程事件推给前端。
     */
    private static final class SubagentEmitter implements AgentEmitter {

        private final String subRunId;
        private final String name;
        private final AgentEmitter parent;
        private final StringBuilder text = new StringBuilder();
        private final AtomicInteger toolCount = new AtomicInteger();
        private List<String> parsedFindings = List.of();
        private String parsedSummary = "";

        private SubagentEmitter(String subRunId, String name, AgentEmitter parent) {
            this.subRunId = subRunId;
            this.name = name;
            this.parent = parent;
        }

        @Override
        public synchronized void onResponseChunk(String chunk) {
            if (chunk != null) {
                text.append(chunk);
            }
        }

        @Override
        public synchronized void onToolRequest(ToolExecutionRequest request) {
            // 工具调用前的文本不是最终结论，清空缓冲只保留最后一轮回复
            text.setLength(0);
            String detail = "[选择工具] " + request.name();
            emit(parent, SubagentEvent.builder()
                    .subRunId(subRunId).name(name).phase(PHASE_TOOL).status("RUNNING")
                    .detail(detail).findings(List.of()).denials(List.of())
                    .durationMs(null).toolCount(toolCount.get()).build());
        }

        @Override
        public void onToolExecuted(ToolExecutionRequest request, String result) {
            int count = toolCount.incrementAndGet();
            String preview = result == null ? "" : tail(result, MAX_TOOL_DETAIL_CHARS);
            emit(parent, SubagentEvent.builder()
                    .subRunId(subRunId).name(name).phase(PHASE_TOOL).status("RUNNING")
                    .detail("[工具结果] " + request.name() + ": " + preview)
                    .findings(List.of()).denials(List.of())
                    .durationMs(null).toolCount(count).build());
        }

        @Override
        public void onSubagentEvent(SubagentEvent event) {
            // 子代理不允许再嵌套子代理，事件直接忽略
        }

        private synchronized String rawText() {
            return text.toString();
        }

        private int toolCount() {
            return toolCount.get();
        }

        private void parseOutput() {
            String raw = rawText().trim();
            String json = extractLastJsonObject(raw);
            if (json != null) {
                try {
                    JSONObject obj = JSONUtil.parseObj(json);
                    String summary = obj.getStr("summary");
                    if (summary != null) {
                        parsedSummary = truncate(summary.trim(), MAX_SUMMARY_CHARS);
                    }
                    JSONArray findings = obj.getJSONArray("findings");
                    if (findings != null) {
                        List<String> list = new ArrayList<>();
                        for (Object item : findings) {
                            if (list.size() >= MAX_FINDINGS) {
                                break;
                            }
                            if (item != null && !String.valueOf(item).isBlank()) {
                                list.add(truncate(String.valueOf(item).trim(), MAX_FINDING_CHARS));
                            }
                        }
                        parsedFindings = List.copyOf(list);
                    }
                } catch (Exception e) {
                    log.debug("解析子代理 JSON 输出失败 subRunId={}：{}", subRunId, e.getMessage());
                }
            }
        }

        private List<String> findings() {
            return parsedFindings;
        }

        private String summary() {
            return parsedSummary;
        }

        private static String extractLastJsonObject(String raw) {
            int closingFence = raw.lastIndexOf("```");
            if (closingFence > 0) {
                int openingFence = raw.lastIndexOf("```", closingFence - 1);
                if (openingFence >= 0) {
                    String block = raw.substring(openingFence + 3, closingFence);
                    int newline = block.indexOf('\n');
                    if (newline >= 0) {
                        block = block.substring(newline + 1);
                    }
                    block = block.trim();
                    if (block.startsWith("{") && block.endsWith("}")) {
                        return block;
                    }
                    int start = block.indexOf('{');
                    int end = block.lastIndexOf('}');
                    if (start >= 0 && end > start) {
                        return block.substring(start, end + 1);
                    }
                }
            }
            int start = raw.lastIndexOf('{');
            int end = raw.lastIndexOf('}');
            if (start >= 0 && end > start) {
                return raw.substring(start, end + 1);
            }
            return null;
        }
    }
}