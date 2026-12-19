package com.zmt.codemother.core;

import cn.hutool.json.JSONUtil;
import com.zmt.codemother.agent.AgentEmitter;
import com.zmt.codemother.agent.AgentLoop;
import com.zmt.codemother.agent.AgentTask;
import com.zmt.codemother.agent.PromptSafetyChecker;
import com.zmt.codemother.agent.RunMode;
import com.zmt.codemother.agent.prompt.PromptAssembly;
import com.zmt.codemother.agent.prompt.SystemPromptAssembler;
import com.zmt.codemother.agent.run.RunRuntime;
import com.zmt.codemother.ai.model.message.AiResponseMessage;
import com.zmt.codemother.ai.model.message.ToolExecutedMessage;
import com.zmt.codemother.ai.model.message.ToolRequestMessage;
import com.zmt.codemother.core.build.BuildResult;
import com.zmt.codemother.core.build.BuildRunner;
import com.zmt.codemother.core.parser.CodeParserExecutor;
import com.zmt.codemother.core.saver.CodeFileSaverExecutor;
import com.zmt.codemother.exception.BusinessException;
import com.zmt.codemother.exception.ErrorCode;
import com.zmt.codemother.model.enums.CodeGenTypeEnum;
import com.zmt.codemother.monitor.MonitorContextHolder;
import com.zmt.codemother.workspace.WorkspaceRoot;
import dev.langchain4j.agent.tool.ToolExecutionRequest;
import jakarta.annotation.Resource;
import lombok.extern.slf4j.Slf4j;
import org.springframework.beans.factory.annotation.Value;
import org.springframework.stereotype.Service;
import reactor.core.publisher.Flux;

import java.io.File;
import java.util.concurrent.CompletableFuture;

/**
 * AI 代码生成门面：把 Agent 循环的事件流翻译成对外的 SSE 流，并在结束时落盘/构建。
 * <p>
 * 三条链路的行为与原实现保持一致：
 * <ul>
 *   <li>HTML / MULTI_FILE：纯文本流，流完再解析保存；</li>
 *   <li>VUE_PROJECT：带工具的 JSON 消息流，流完再构建项目。</li>
 * </ul>
 */
@Service
@Slf4j
public class AiCodeGeneratorFacade {

    /**
     * 单次生成最多允许的模型轮次（含工具往返），可由 agent.max-turns 覆盖
     */
    @Value("${agent.max-turns:60}")
    private int maxTurns;

    @Resource
    private AgentLoop agentLoop;

    @Resource
    private SystemPromptAssembler systemPromptAssembler;

    @Resource
    private PromptSafetyChecker promptSafetyChecker;

    @Resource
    private BuildRunner buildRunner;

    @Resource
    private WorkspaceRoot workspaceRoot;

    /**
     * 统一入口：根据类型生成并保存代码（流式）
     *
     * @param userMessage     用户提示词
     * @param codeGenTypeEnum 生成类型
     * @param appId           应用 ID
     * @param runtime         运行句柄（取消检查与工具调用序号）
     * @return 流式响应
     */
    public Flux<String> generateAndSaveCodeStream(String userMessage, CodeGenTypeEnum codeGenTypeEnum, Long appId,
                                                  RunRuntime runtime) {
        return generateAndSaveCodeStream(userMessage, codeGenTypeEnum, appId, runtime, RunMode.REACT);
    }

    /**
     * 统一入口（带工作模式）：按模式与生成类型组装系统提示词
     */
    public Flux<String> generateAndSaveCodeStream(String userMessage, CodeGenTypeEnum codeGenTypeEnum, Long appId,
                                                  RunRuntime runtime, RunMode mode) {
        return generateAndSaveCodeStream(userMessage, codeGenTypeEnum, appId, runtime, mode, true);
    }

    /**
     * 统一入口（完整参数）：checkInput=false 用于已批准计划的程序化消息，跳过用户输入护栏
     */
    public Flux<String> generateAndSaveCodeStream(String userMessage, CodeGenTypeEnum codeGenTypeEnum, Long appId,
                                                  RunRuntime runtime, RunMode mode, boolean checkInput) {
        if (codeGenTypeEnum == null) {
            throw new BusinessException(ErrorCode.PARAMS_ERROR, "生成类型不能为空");
        }
        RunMode effectiveMode = mode == null ? RunMode.REACT : mode;
        if (effectiveMode == RunMode.PLAN && codeGenTypeEnum != CodeGenTypeEnum.VUE_PROJECT) {
            throw new BusinessException(ErrorCode.PARAMS_ERROR, "计划模式目前仅支持 Vue 项目应用");
        }
        // 输入护栏：与原 AiServices inputGuardrails 行为一致
        if (checkInput) {
            promptSafetyChecker.check(userMessage);
        }
        long userId = runtime == null ? 0L : runtime.userId();
        PromptAssembly assembly = systemPromptAssembler.assemble(effectiveMode, codeGenTypeEnum, appId, userId);
        log.info("提示词装配完成 appId={} mode={} type={} promptVersion={} segments={}", appId, effectiveMode,
                codeGenTypeEnum.getValue(), assembly.versionHash(), assembly.segmentRefs());
        AgentTask task = AgentTask.builder()
                .appId(appId)
                .codeGenType(codeGenTypeEnum)
                .mode(effectiveMode)
                .systemPrompt(assembly.systemPrompt())
                .userMessage(userMessage)
                .toolsEnabled(codeGenTypeEnum == CodeGenTypeEnum.VUE_PROJECT)
                .maxTurns(maxTurns)
                .monitorContext(MonitorContextHolder.getContext())
                .runtime(runtime)
                .build();
        return switch (codeGenTypeEnum) {
            case HTML, MULTI_FILE -> streamTextAndSave(task, codeGenTypeEnum, appId);
            case VUE_PROJECT -> streamJsonWithTools(task, appId);
            default -> throw new BusinessException(ErrorCode.SYSTEM_ERROR,
                    "不支持的生成类型：" + codeGenTypeEnum.getValue());
        };
    }

    /**
     * 纯文本链路：边推文本边攒，流结束再解析保存
     */
    private Flux<String> streamTextAndSave(AgentTask task, CodeGenTypeEnum codeGenType, Long appId) {
        StringBuilder codeBuilder = new StringBuilder();
        return Flux.create(sink -> {
            AgentEmitter emitter = new AgentEmitter() {

                @Override
                public void onResponseChunk(String text) {
                    codeBuilder.append(text);
                    sink.next(text);
                }

                @Override
                public void onToolRequest(ToolExecutionRequest request) {
                    log.warn("{} 链路未启用工具，忽略工具请求: {}", codeGenType.getValue(), request.name());
                }

                @Override
                public void onToolExecuted(ToolExecutionRequest request, String result) {
                    // 未启用工具，不会有结果
                }
            };
            CompletableFuture<Void> running = agentLoop.run(task, emitter);
            running.whenComplete((ignored, error) -> {
                if (error != null) {
                    sink.error(unwrap(error));
                    return;
                }
                if (task.effectiveMode() != RunMode.PLAN) {
                    saveParsedCode(codeBuilder.toString(), codeGenType, appId);
                }
                sink.complete();
            });
        });
    }

    /**
     * Vue 工程链路：把工具事件翻译成 JSON 消息推给前端，流结束再构建项目
     */
    private Flux<String> streamJsonWithTools(AgentTask task, Long appId) {
        return Flux.create(sink -> {
            AgentEmitter emitter = new AgentEmitter() {

                @Override
                public void onResponseChunk(String text) {
                    sink.next(JSONUtil.toJsonStr(new AiResponseMessage(text)));
                }

                @Override
                public void onToolRequest(ToolExecutionRequest request) {
                    sink.next(JSONUtil.toJsonStr(new ToolRequestMessage(request)));
                }

                @Override
                public void onToolExecuted(ToolExecutionRequest request, String result) {
                    sink.next(JSONUtil.toJsonStr(new ToolExecutedMessage(request, result)));
                }

                @Override
                public void onSubagentEvent(com.zmt.codemother.agent.subagent.SubagentEvent event) {
                    sink.next(JSONUtil.toJsonStr(new com.zmt.codemother.ai.model.message.SubagentMessage(event)));
                }
            };
            CompletableFuture<Void> running = agentLoop.run(task, emitter);
            running.whenComplete((ignored, error) -> {
                if (error != null) {
                    sink.error(unwrap(error));
                    return;
                }
                // PLAN 模式只产出计划，不构建项目
                if (task.effectiveMode() != RunMode.PLAN) {
                    buildVueProject(appId);
                }
                sink.complete();
            });
        });
    }

    /**
     * 解析并保存代码
     */
    private void saveParsedCode(String completeCode, CodeGenTypeEnum codeGenType, Long appId) {
        try {
            Object parsedResult = CodeParserExecutor.executeParser(completeCode, codeGenType);
            File saveDir = CodeFileSaverExecutor.executeSaver(parsedResult, codeGenType, appId);
            log.info("保存成功，目录为：{}", saveDir.getAbsolutePath());
        } catch (Exception e) {
            // 与原来一致：保存失败只记录，不打断已经完成的流
            log.error("保存失败: {}", e.getMessage(), e);
        }
    }

    /**
     * 同步构建 Vue 项目：在独立构建进程中执行 npm install && npm run build，
     * 产物写入 builds/<appId>/<buildId>/dist，预览路由读取最近一次成功的构建产物。
     */
    private void buildVueProject(Long appId) {
        try {
            BuildResult result = buildRunner.build(appId, workspaceRoot.vueProjectDir(appId));
            if (result.success()) {
                log.info("Vue 项目构建完成 appId={} buildId={} revisionHash={}",
                        appId, result.getBuildId(), result.getRevisionHash());
            } else {
                log.warn("Vue 项目构建失败 appId={} buildId={} reason={}",
                        appId, result.getBuildId(), result.getReason());
            }
        } catch (Exception e) {
            log.error("Vue 项目构建失败: {}", e.getMessage(), e);
        }
    }

    /**
     * 拆掉 CompletableFuture 的包装，把真正的业务异常交给 SSE 层
     */
    private Throwable unwrap(Throwable error) {
        Throwable cause = error.getCause();
        if (error instanceof java.util.concurrent.CompletionException && cause != null) {
            return cause;
        }
        return error;
    }
}
