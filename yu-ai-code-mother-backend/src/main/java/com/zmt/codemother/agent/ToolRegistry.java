package com.zmt.codemother.agent;

import com.zmt.codemother.ai.tools.BaseTool;
import com.zmt.codemother.ai.tools.ToolManager;
import dev.langchain4j.agent.tool.Tool;
import dev.langchain4j.agent.tool.ToolSpecification;
import dev.langchain4j.agent.tool.ToolSpecifications;
import dev.langchain4j.service.tool.DefaultToolExecutor;
import dev.langchain4j.service.tool.ToolExecutor;
import jakarta.annotation.PostConstruct;
import jakarta.annotation.Resource;
import lombok.extern.slf4j.Slf4j;
import org.springframework.stereotype.Component;

import java.lang.reflect.Method;
import java.util.ArrayList;
import java.util.HashMap;
import java.util.List;
import java.util.Map;
import java.util.Set;

/**
 * 工具注册表：把 {@link BaseTool} 上的 {@code @Tool} 方法编译成
 * LangChain4j 的 {@link ToolSpecification} 与 {@link ToolExecutor}。
 * <p>
 * 只依赖上游 1.1.0 的 {@code ToolSpecifications} / {@code DefaultToolExecutor}，
 * 因此不再需要仓库里那份改了构造器签名的 {@code dev.langchain4j} 私有 fork。
 */
@Slf4j
@Component
public class ToolRegistry {

    /**
     * 提交计划的工具名：只在 PLAN 模式可见
     */
    public static final String TOOL_EXIT_PLAN_MODE = "exitPlanMode";

    /**
     * 只读工具：PLAN 模式只允许这些（skill 只加载文档，不写文件）
     */
    public static final Set<String> READ_ONLY_TOOL_NAMES = Set.of("readFile", "glob", "grep", "skill");

    @Resource
    private ToolManager toolManager;

    private final List<ToolSpecification> specifications = new ArrayList<>();

    private final Map<String, ToolExecutor> executors = new HashMap<>();

    @PostConstruct
    public void init() {
        for (BaseTool tool : toolManager.getAllTools()) {
            for (Method method : tool.getClass().getDeclaredMethods()) {
                if (method.getAnnotation(Tool.class) == null) {
                    continue;
                }
                ToolSpecification specification = ToolSpecifications.toolSpecificationFrom(method);
                specifications.add(specification);
                executors.put(specification.name(), new DefaultToolExecutor(tool, method));
            }
        }
        log.info("工具注册表初始化完成，共 {} 个工具: {}", specifications.size(),
                specifications.stream().map(ToolSpecification::name).toList());
    }

    /**
     * 该工具在指定模式下是否允许暴露与执行。
     * <p>PLAN 只允许只读工具与 exitPlanMode；REACT 允许除 exitPlanMode 外的全部工具。
     */
    public static boolean isAllowed(RunMode mode, String toolName) {
        if (mode == RunMode.PLAN) {
            return READ_ONLY_TOOL_NAMES.contains(toolName) || TOOL_EXIT_PLAN_MODE.equals(toolName);
        }
        return !TOOL_EXIT_PLAN_MODE.equals(toolName);
    }

    /**
     * 指定模式下发给模型的工具规格
     */
    public List<ToolSpecification> specifications(RunMode mode) {
        RunMode effectiveMode = mode == null ? RunMode.REACT : mode;
        return specifications.stream()
                .filter(spec -> isAllowed(effectiveMode, spec.name()))
                .toList();
    }

    /**
     * 发给模型的工具规格（REACT 模式）
     */
    public List<ToolSpecification> specifications() {
        return specifications(RunMode.REACT);
    }

    /**
     * 按工具名取执行器，未注册返回 null
     */
    public ToolExecutor executor(String toolName) {
        return executors.get(toolName);
    }

    /**
     * 已注册工具名集合（技能 allowedTools 校验用）
     */
    public Set<String> registeredToolNames() {
        return Set.copyOf(executors.keySet());
    }
}
