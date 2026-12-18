package com.zmt.codemother.agent.subagent;

import cn.hutool.json.JSONObject;
import cn.hutool.json.JSONUtil;
import com.zmt.codemother.agent.AgentEmitter;
import com.zmt.codemother.agent.AgentLoop;
import com.zmt.codemother.agent.AgentTask;
import com.zmt.codemother.agent.RunMode;
import com.zmt.codemother.agent.ToolRegistry;
import com.zmt.codemother.agent.context.AgentMessage;
import com.zmt.codemother.agent.context.Compactor;
import com.zmt.codemother.agent.context.ContextBudget;
import com.zmt.codemother.agent.context.ContextBuilder;
import com.zmt.codemother.agent.context.ContextManager;
import com.zmt.codemother.agent.context.Role;
import com.zmt.codemother.agent.context.TextBlock;
import com.zmt.codemother.agent.context.TokenEstimator;
import com.zmt.codemother.agent.context.ToolUseBlock;
import com.zmt.codemother.agent.context.TranscriptStore;
import com.zmt.codemother.agent.retrieval.CodeIndex;
import com.zmt.codemother.agent.run.ToolInvocationRecorder;
import com.zmt.codemother.ai.tools.ApplyPatchTool;
import com.zmt.codemother.ai.tools.BaseTool;
import com.zmt.codemother.ai.tools.FileDeleteTool;
import com.zmt.codemother.ai.tools.FileModifyTool;
import com.zmt.codemother.ai.tools.FileReadTool;
import com.zmt.codemother.ai.tools.FileWriteTool;
import com.zmt.codemother.ai.tools.GlobTool;
import com.zmt.codemother.ai.tools.GrepTool;
import com.zmt.codemother.ai.tools.TaskTool;
import com.zmt.codemother.ai.tools.ToolManager;
import com.zmt.codemother.utils.SpringContextUtil;
import com.zmt.codemother.workspace.WorkspaceRoot;
import dev.langchain4j.agent.tool.ToolExecutionRequest;
import dev.langchain4j.data.message.AiMessage;
import dev.langchain4j.data.message.ChatMessage;
import dev.langchain4j.model.chat.StreamingChatModel;
import dev.langchain4j.model.chat.request.ChatRequest;
import dev.langchain4j.model.chat.response.ChatResponse;
import dev.langchain4j.model.chat.response.StreamingChatResponseHandler;
import dev.langchain4j.model.output.TokenUsage;
import org.junit.jupiter.api.AfterEach;
import org.junit.jupiter.api.BeforeEach;
import org.junit.jupiter.api.Test;
import org.junit.jupiter.api.io.TempDir;
import org.springframework.context.ApplicationContext;

import java.lang.reflect.Field;
import java.lang.reflect.Proxy;
import java.nio.file.Files;
import java.nio.file.Path;
import java.util.ArrayList;
import java.util.List;
import java.util.Map;
import java.util.concurrent.CopyOnWriteArrayList;
import java.util.concurrent.ExecutorService;
import java.util.concurrent.Executors;
import java.util.concurrent.Future;
import java.util.concurrent.atomic.AtomicInteger;
import java.util.function.Function;

import static org.junit.jupiter.api.Assertions.assertEquals;
import static org.junit.jupiter.api.Assertions.assertFalse;
import static org.junit.jupiter.api.Assertions.assertNotEquals;
import static org.junit.jupiter.api.Assertions.assertNotNull;
import static org.junit.jupiter.api.Assertions.assertTrue;

/**
 * B7 子代理端到端（无 Spring 容器、无真实模型）：
 * 独立 transcript、路径/工具越权拒绝、并发补丁冲突、超时后主 Agent 继续、20 文件审查主上下文增量。
 */
class SubagentRunnerTest {

    private static final long APP_ID = 1L;

    @TempDir
    Path tmp;
    private WorkspaceRoot workspaceRoot;
    private CodeIndex codeIndex;
    private TranscriptStore transcriptStore;
    private TokenEstimator tokenEstimator;
    private ToolRegistry toolRegistry;
    private ToolManager toolManager;
    private AgentLoop agentLoop;
    private SubagentDefinitionRegistry definitionRegistry;
    private PatchStore patchStore;
    private SubagentRunner runner;
    private TaskTool taskTool;
    private Path projectRoot;

    @BeforeEach
    void setUp() throws Exception {
        workspaceRoot = new WorkspaceRoot(tmp.resolve("code_output"), tmp);
        projectRoot = workspaceRoot.vueProjectDir(APP_ID);
        Files.createDirectories(projectRoot);
        codeIndex = new CodeIndex(workspaceRoot);
        tokenEstimator = new TokenEstimator();
        transcriptStore = new TranscriptStore(workspaceRoot);

        FileReadTool readTool = new FileReadTool();
        setField(readTool, "workspaceRoot", workspaceRoot);
        FileWriteTool writeTool = new FileWriteTool();
        setField(writeTool, "workspaceRoot", workspaceRoot);
        setField(writeTool, "codeIndex", codeIndex);
        FileModifyTool modifyTool = new FileModifyTool();
        setField(modifyTool, "workspaceRoot", workspaceRoot);
        setField(modifyTool, "codeIndex", codeIndex);
        FileDeleteTool deleteTool = new FileDeleteTool();
        setField(deleteTool, "workspaceRoot", workspaceRoot);
        setField(deleteTool, "codeIndex", codeIndex);
        GlobTool globTool = new GlobTool();
        setField(globTool, "workspaceRoot", workspaceRoot);
        setField(globTool, "codeIndex", codeIndex);
        GrepTool grepTool = new GrepTool();
        setField(grepTool, "workspaceRoot", workspaceRoot);
        setField(grepTool, "codeIndex", codeIndex);

        toolManager = new ToolManager();
        setField(toolManager, "tools", new BaseTool[]{readTool, writeTool, modifyTool, deleteTool, globTool, grepTool});
        toolManager.initTools();
        toolRegistry = new ToolRegistry();
        setField(toolRegistry, "toolManager", toolManager);
        toolRegistry.init();

        ContextBudget budget = new ContextBudget();
        Compactor compactor = new Compactor(transcriptStore, tokenEstimator, budget, null, null, null, null);
        ContextManager contextManager = new ContextManager(transcriptStore, new ContextBuilder(), compactor,
                tokenEstimator, budget, toolRegistry);

        agentLoop = new AgentLoop();
        setField(agentLoop, "toolRegistry", toolRegistry);
        setField(agentLoop, "toolInvocationRecorder", new ToolInvocationRecorder());
        setField(agentLoop, "transcriptStore", transcriptStore);
        setField(agentLoop, "contextManager", contextManager);
        setField(agentLoop, "tokenEstimator", tokenEstimator);

        definitionRegistry = new SubagentDefinitionRegistry();
        setField(definitionRegistry, "workspaceRoot", workspaceRoot);
        definitionRegistry.init();
        patchStore = new PatchStore(workspaceRoot, codeIndex);

        taskTool = new TaskTool();
        setField(taskTool, "definitionRegistry", definitionRegistry);

        runner = new SubagentRunner();
        setField(runner, "agentLoop", agentLoop);
        setField(runner, "workspaceRoot", workspaceRoot);
        setField(runner, "definitionRegistry", definitionRegistry);
        setField(runner, "patchStore", patchStore);
        setField(taskTool, "subagentRunner", runner);
    }

    @AfterEach
    void tearDown() throws Exception {
        SubagentScope.exit();
        Field field = SpringContextUtil.class.getDeclaredField("applicationContext");
        field.setAccessible(true);
        field.set(null, null);
    }

    private static void setField(Object target, String name, Object value) throws Exception {
        Field field = target.getClass().getDeclaredField(name);
        field.setAccessible(true);
        field.set(target, value);
    }

    private static ChatResponse textResponse(String text) {
        return ChatResponse.builder().aiMessage(AiMessage.from(text))
                .tokenUsage(new TokenUsage(100, 50)).build();
    }

    private static ChatResponse toolResponse(ToolExecutionRequest... requests) {
        return ChatResponse.builder().aiMessage(AiMessage.from(List.of(requests)))
                .tokenUsage(new TokenUsage(100, 50)).build();
    }

    private static ToolExecutionRequest toolCall(String id, String name, Object... kv) {
        Map<String, Object> args = new java.util.LinkedHashMap<>();
        for (int i = 0; i + 1 < kv.length; i += 2) {
            args.put(String.valueOf(kv[i]), kv[i + 1]);
        }
        return ToolExecutionRequest.builder().id(id).name(name)
                .arguments(JSONUtil.toJsonStr(args)).build();
    }

    private void useModel(Function<ChatRequest, ChatResponse> responder) throws Exception {
        StreamingChatModel model = new StreamingChatModel() {
            @Override
            public void chat(ChatRequest request, StreamingChatResponseHandler handler) {
                Thread.ofVirtual().start(() -> {
                    try {
                        ChatResponse response = responder.apply(request);
                        if (response.aiMessage().text() != null) {
                            handler.onPartialResponse(response.aiMessage().text());
                        }
                        handler.onCompleteResponse(response);
                    } catch (Throwable t) {
                        handler.onError(t);
                    }
                });
            }
        };
        ApplicationContext context = (ApplicationContext) Proxy.newProxyInstance(
                ApplicationContext.class.getClassLoader(), new Class[]{ApplicationContext.class},
                (proxy, method, args) -> {
                    if ("getBean".equals(method.getName()) && args != null && args.length >= 1
                            && "streamingChatModelPrototype".equals(args[0])) {
                        return model;
                    }
                    return null;
                });
        Field field = SpringContextUtil.class.getDeclaredField("applicationContext");
        field.setAccessible(true);
        field.set(null, context);
    }

    private static String flatten(ChatRequest request) {
        StringBuilder sb = new StringBuilder();
        for (ChatMessage message : request.messages()) {
            sb.append(message.toString()).append('\n');
        }
        return sb.toString();
    }

    private void writeProjectAgent(String name, String content) throws Exception {
        Path dir = workspaceRoot.metaDir(APP_ID).resolve("agents");
        Files.createDirectories(dir);
        Files.writeString(dir.resolve(name + ".md"), content);
    }

    private static String definition(String description, String tools, String paths, int maxTurns, String timeout) {
        return String.join("\n", "---",
                "description: " + description,
                "allowedTools: " + tools,
                "allowedPaths: " + paths,
                "maxTurns: " + maxTurns,
                "timeout: " + timeout,
                "tokenBudget: 30000",
                "---", "", "你是一个测试用子代理。");
    }

    @Test
    void subagentSeesOnlyTaskAndExplicitAttachmentsNotParentHistory() throws Exception {
        Files.createDirectories(projectRoot.resolve("src"));
        Files.writeString(projectRoot.resolve("src/App.vue"), "<template>APP-CONTENT</template>");
        transcriptStore.append(APP_ID, "run_parent", Role.USER, List.of(new TextBlock("PARENT-SECRET-XYZ")));

        List<ChatRequest> captured = new CopyOnWriteArrayList<>();
        useModel(request -> {
            captured.add(request);
            return textResponse("{\"summary\":\"审查完成\",\"findings\":[\"发现1\",\"发现2\"]}");
        });

        SubagentResult result = runner.run(APP_ID, "explorer", "请审查 App.vue 的组件质量", List.of("src/App.vue"), null);

        assertEquals(SubagentRunner.STATUS_COMPLETED, result.getStatus());
        assertEquals("审查完成", result.getSummary());
        assertEquals(List.of("发现1", "发现2"), result.getFindings());
        assertEquals(1, captured.size());
        String prompt = flatten(captured.get(0));
        assertFalse(prompt.contains("PARENT-SECRET-XYZ"));
        assertTrue(prompt.contains("请审查 App.vue 的组件质量"));
        assertTrue(prompt.contains("APP-CONTENT"));

        List<AgentMessage> sub = transcriptStore.allSubagentMessages(APP_ID, result.getSubRunId());
        assertEquals(2, sub.size());
        assertEquals(Role.USER, sub.get(0).role());
        assertTrue(sub.get(0).runId().startsWith("sub_"));
        assertFalse(flattenBlocks(sub).contains("PARENT-SECRET-XYZ"));
        List<AgentMessage> main = transcriptStore.allMessages(APP_ID);
        assertEquals(1, main.size());
        assertEquals("run_parent", main.get(0).runId());
        assertTrue(Files.exists(Path.of(result.getTranscriptPath())));
        assertFalse(Path.of(result.getTranscriptPath()).startsWith(workspaceRoot.metaDir(APP_ID).resolve("transcript.jsonl")));
    }

    private static String flattenBlocks(List<AgentMessage> messages) {
        StringBuilder sb = new StringBuilder();
        for (AgentMessage message : messages) {
            sb.append(message.blocks()).append('\n');
        }
        return sb.toString();
    }

    @Test
    void pathViolationIsDeniedAndReportedToMainAgent() throws Exception {
        Files.createDirectories(projectRoot.resolve("src"));
        Files.writeString(projectRoot.resolve("src/App.vue"), "<template>OK</template>");
        Files.writeString(projectRoot.resolve("package.json"), "{\"secret\":\"PKG-SECRET\"}");
        writeProjectAgent("limited", definition("只能改 src", "readFile, writeFile", "src/**", 5, "30s"));
        List<ChatRequest> captured = new CopyOnWriteArrayList<>();
        AtomicInteger turn = new AtomicInteger();
        useModel(request -> {
            captured.add(request);
            if (turn.incrementAndGet() == 1) {
                return toolResponse(
                        toolCall("c1", "readFile", "relativeFilePath", "package.json"),
                        toolCall("c2", "writeFile", "relativeFilePath", "package.json", "content", "hacked"));
            }
            return textResponse("{\"summary\":\"越权已被拒绝\",\"findings\":[\"无法读取 package.json\"]}");
        });

        SubagentResult result = runner.run(APP_ID, "limited", "尝试访问 package.json", List.of(), null);

        assertEquals(SubagentRunner.STATUS_COMPLETED, result.getStatus());
        assertEquals(2, result.getDenials().size());
        assertTrue(result.getDenials().stream().allMatch(d -> "PATH".equals(d.kind())));
        assertTrue(result.getDenials().stream().anyMatch(d -> "readFile".equals(d.tool()) && "package.json".equals(d.path())));
        assertTrue(result.getDenials().stream().anyMatch(d -> "writeFile".equals(d.tool()) && "package.json".equals(d.path())));
        assertEquals("{\"secret\":\"PKG-SECRET\"}", Files.readString(projectRoot.resolve("package.json")));
        String second = flatten(captured.get(1));
        assertTrue(second.contains("路径越界"));
        assertFalse(second.contains("PKG-SECRET"));
        String subText = flattenBlocks(transcriptStore.allSubagentMessages(APP_ID, result.getSubRunId()));
        assertTrue(subText.contains("路径越界"));
        assertFalse(subText.contains("PKG-SECRET"));
    }

    @Test
    void toolNotInAllowedToolsIsDeniedAndReported() throws Exception {
        Files.writeString(projectRoot.resolve("README.md"), "keep");
        AtomicInteger turn = new AtomicInteger();
        useModel(request -> {
            if (turn.incrementAndGet() == 1) {
                return toolResponse(toolCall("c1", "deleteFile", "relativeFilePath", "README.md"));
            }
            return textResponse("{\"summary\":\"删除被拒绝\",\"findings\":[]}");
        });
        SubagentResult result = runner.run(APP_ID, "explorer", "删除 README", List.of(), null);
        assertEquals(SubagentRunner.STATUS_COMPLETED, result.getStatus());
        assertEquals(1, result.getDenials().size());
        assertEquals("TOOL", result.getDenials().get(0).kind());
        assertEquals("deleteFile", result.getDenials().get(0).tool());
        assertTrue(Files.exists(projectRoot.resolve("README.md")));
    }

    @Test
    void concurrentSubagentsProduceConflictingPatchesWithoutSilentOverwrite() throws Exception {
        Files.writeString(projectRoot.resolve("App.ts"), "v1");
        writeProjectAgent("editor", definition("可写子代理", "readFile, writeFile", "**", 6, "30s"));
        useModel(request -> {
            String prompt = flatten(request);
            boolean taskA = prompt.contains("TASK-A");
            boolean taskB = prompt.contains("TASK-B");
            String marker = taskA ? "TASK-A" : (taskB ? "TASK-B" : "");
            if (prompt.contains("文件写入成功")) {
                return textResponse("{\"summary\":\"" + marker + "-done\",\"findings\":[]}");
            }
            if (taskA) {
                return toolResponse(toolCall("c1", "writeFile", "relativeFilePath", "App.ts", "content", "from-A"));
            }
            if (taskB) {
                return toolResponse(toolCall("c1", "writeFile", "relativeFilePath", "App.ts", "content", "from-B"));
            }
            throw new IllegalStateException("无法路由的请求: " + prompt.substring(0, Math.min(300, prompt.length())));
        });

        ExecutorService pool = Executors.newFixedThreadPool(2);
        try {
            Future<SubagentResult> fa = pool.submit(() -> runner.run(APP_ID, "editor", "TASK-A 修改 App.ts", List.of(), null));
            Future<SubagentResult> fb = pool.submit(() -> runner.run(APP_ID, "editor", "TASK-B 修改 App.ts", List.of(), null));
            SubagentResult a = fa.get();
            SubagentResult b = fb.get();
            assertEquals(SubagentRunner.STATUS_COMPLETED, a.getStatus());
            assertEquals(SubagentRunner.STATUS_COMPLETED, b.getStatus());
            assertNotEquals(a.getSubRunId(), b.getSubRunId());
            assertEquals(1, a.getPatches().size());
            assertEquals(1, b.getPatches().size());
            PatchInfo pa = a.getPatches().get(0);
            PatchInfo pb = b.getPatches().get(0);
            assertEquals("App.ts", pa.getPath());
            assertEquals("App.ts", pb.getPath());
            assertEquals(PatchStore.sha256("v1"), pa.getBaseHash());
            assertEquals(PatchStore.sha256("v1"), pb.getBaseHash());
            // 两个子代理各自在隔离副本中工作，真实项目在合并前保持不变
            assertEquals("v1", Files.readString(projectRoot.resolve("App.ts")));

            PatchStore.MergeResult first = patchStore.apply(APP_ID, pa.getPatchId());
            PatchStore.MergeResult second = patchStore.apply(APP_ID, pb.getPatchId());
            assertTrue(first.success());
            assertFalse(second.success());
            assertTrue(second.conflict());
            assertTrue(second.message().contains("补丁冲突"));
            assertTrue(second.message().contains("App.ts"));
            String merged = Files.readString(projectRoot.resolve("App.ts"));
            assertTrue(merged.equals("from-A") || merged.equals("from-B"));
            assertEquals(1, patchStore.conflicts().size());
        } finally {
            pool.shutdownNow();
        }
    }

    @Test
    void timedOutSubagentReturnsStructuredResultAndMainAgentContinues() throws Exception {
        writeProjectAgent("slow-explorer", definition("会超时的子代理", "readFile", "**", 4, "1s"));
        useModel(request -> {
            String prompt = flatten(request);
            if (prompt.contains("SLOW_SUBTASK_MARKER") && !prompt.contains("main-system-prompt")) {
                try {
                    Thread.sleep(4000);
                } catch (InterruptedException e) {
                    Thread.currentThread().interrupt();
                }
                return textResponse("{\"summary\":\"迟到的结果\",\"findings\":[]}");
            }
            if (prompt.contains("TIMEOUT")) {
                return textResponse("主任务已完成：子代理超时后降级本地处理");
            }
            return toolResponse(toolCall("main_task_1", "task",
                    "name", "slow-explorer", "task", "SLOW_SUBTASK_MARKER 请执行耗时审查"));
        });
        // 主 Agent 的工具集里加入 TaskTool
        BaseTool[] oldTools = toolManager.getAllTools();
        BaseTool[] newTools = new BaseTool[oldTools.length + 1];
        System.arraycopy(oldTools, 0, newTools, 0, oldTools.length);
        newTools[oldTools.length] = taskTool;
        setField(toolManager, "tools", newTools);
        toolManager.initTools();
        ToolRegistry mainRegistry = new ToolRegistry();
        setField(mainRegistry, "toolManager", toolManager);
        mainRegistry.init();
        setField(agentLoop, "toolRegistry", mainRegistry);

        StringBuilder mainText = new StringBuilder();
        AgentEmitter mainEmitter = new AgentEmitter() {
            @Override
            public void onResponseChunk(String text) {
                mainText.append(text);
            }

            @Override
            public void onToolRequest(ToolExecutionRequest request) {
            }

            @Override
            public void onToolExecuted(ToolExecutionRequest request, String result) {
                mainEmitterToolResults.add(result);
            }
        };
        SubagentRuntime mainRuntime = new SubagentRuntime("run_main_e2e", APP_ID);
        AgentTask mainTask = AgentTask.builder()
                .appId(APP_ID)
                .mode(RunMode.REACT)
                .systemPrompt("main-system-prompt")
                .userMessage("主任务：派发子代理后继续完成任务")
                .toolsEnabled(true)
                .maxTurns(5)
                .runtime(mainRuntime)
                .build();
        long started = System.currentTimeMillis();
        agentLoop.run(mainTask, mainEmitter).get();
        long elapsed = System.currentTimeMillis() - started;

        assertTrue(mainText.toString().contains("主任务已完成"), "主 Agent 应在子代理超时后继续完成");
        assertTrue(mainEmitterToolResults.stream().anyMatch(r -> r.contains("TIMEOUT")), "主 Agent 应收到结构化超时结果");
        assertTrue(elapsed < 7000, "超时不应拖垮主流程，实际耗时=" + elapsed);
        List<AgentMessage> mainMessages = transcriptStore.allMessages(APP_ID);
        assertTrue(mainMessages.stream().anyMatch(m -> m.role() == Role.TOOL
                && flattenBlocks(List.of(m)).contains("TIMEOUT")));
        assertFalse(flattenBlocks(mainMessages).contains("迟到的结果"));
    }

    private final List<String> mainEmitterToolResults = new CopyOnWriteArrayList<>();

    @Test
    void twentyFileReviewKeepsMainContextIncrementUnder2000Tokens() throws Exception {
        Files.createDirectories(projectRoot.resolve("src"));
        for (int i = 0; i < 20; i++) {
            String body = "export const v" + i + " = 'FILE_BODY_MARKER_" + i + "_"
                    + "x".repeat(300) + "';";
            Files.writeString(projectRoot.resolve(String.format("src/f%02d.ts", i)), body);
        }
        useModel(request -> {
            String prompt = flatten(request);
            if (prompt.contains("工具结果") || prompt.contains("export const v0")) {
                List<String> findings = new ArrayList<>();
                for (int i = 0; i < 20; i++) {
                    findings.add("f" + String.format("%02d", i) + ".ts 已审查");
                }
                JSONObject json = new JSONObject();
                json.set("summary", "已审查 20 个文件，整体结构清晰");
                json.set("findings", findings);
                return textResponse(JSONUtil.toJsonStr(json));
            }
            List<ToolExecutionRequest> calls = new ArrayList<>();
            for (int i = 0; i < 20; i++) {
                calls.add(toolCall("read_" + i, "readFile", "relativeFilePath", String.format("src/f%02d.ts", i)));
            }
            return toolResponse(calls.toArray(new ToolExecutionRequest[0]));
        });

        String json = taskTool.task("explorer", "读取 20 个文件并做代码审查", null, APP_ID);
        JSONObject payload = JSONUtil.parseObj(json);
        assertEquals(SubagentRunner.STATUS_COMPLETED, payload.getStr("status"));
        String subRunId = payload.getStr("subRunId");
        assertNotNull(subRunId);
        assertTrue(payload.getStr("summary").contains("20 个文件"));
        long tokens = tokenEstimator.estimate(json);
        assertTrue(tokens <= 2000, "主上下文增量应 ≤2000 token，实际=" + tokens);
        assertFalse(json.contains("FILE_BODY_MARKER"));
        String subText = flattenBlocks(transcriptStore.allSubagentMessages(APP_ID, subRunId));
        assertTrue(subText.contains("FILE_BODY_MARKER_0"));
        assertTrue(subText.contains("FILE_BODY_MARKER_19"));
        assertEquals(0, transcriptStore.allMessages(APP_ID).size());
    }
}
