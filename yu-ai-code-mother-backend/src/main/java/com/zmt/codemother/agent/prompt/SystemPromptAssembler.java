package com.zmt.codemother.agent.prompt;

import com.zmt.codemother.agent.RunMode;
import com.zmt.codemother.agent.memory.MemoryRenderer;
import com.zmt.codemother.agent.memory.MemoryService;
import com.zmt.codemother.agent.skill.SkillRegistry;
import com.zmt.codemother.agent.subagent.SubagentDefinitionRegistry;
import com.zmt.codemother.model.enums.CodeGenTypeEnum;
import lombok.extern.slf4j.Slf4j;
import org.springframework.beans.factory.annotation.Autowired;
import org.springframework.stereotype.Component;

import java.util.ArrayList;
import java.util.List;
import java.util.Map;

/**
 * 系统提示词装配器：core → environment → memory → skills-catalog → mode → task（codegen）。
 * <p>
 * 稳定区（即全部系统提示词段）里不得注入时间戳、随机 ID、运行 ID 等易变内容；
 * 易变区只有对话消息。项目记忆 / 用户偏好只在 Run 开始时读一次快照注入（B5），
 * 同一次运行内经 {@link PromptAssembly} 持有，不随对话轮次变化。
 */
@Slf4j
@Component
public class SystemPromptAssembler {

    private final PromptTemplateRepository repository;
    private final PromptVersionRegistry versionRegistry;
    private final SkillRegistry skillRegistry;
    private final MemoryService memoryService;
    private final SubagentDefinitionRegistry subagentRegistry;

    @Autowired
    public SystemPromptAssembler(PromptTemplateRepository repository, PromptVersionRegistry versionRegistry,
                                 SkillRegistry skillRegistry, MemoryService memoryService,
                                 SubagentDefinitionRegistry subagentRegistry) {
        this.repository = repository;
        this.versionRegistry = versionRegistry;
        this.skillRegistry = skillRegistry;
        this.memoryService = memoryService;
        this.subagentRegistry = subagentRegistry;
    }

    /** 测试用构造器：不含子代理目录 */
    public SystemPromptAssembler(PromptTemplateRepository repository, PromptVersionRegistry versionRegistry,
                                 SkillRegistry skillRegistry, MemoryService memoryService) {
        this(repository, versionRegistry, skillRegistry, memoryService, null);
    }

    /**
     * @param appId 用于渲染该应用可见的技能目录（项目级技能按 appId 隔离）
     */
    public PromptAssembly assemble(RunMode mode, CodeGenTypeEnum codeGenType, long appId, long userId) {
        RunMode effectiveMode = mode == null ? RunMode.REACT : mode;
        String projectMemory = memoryService.projectMemoryText(appId);
        String userMemory = userId > 0 ? memoryService.userMemoryText(userId) : MemoryRenderer.EMPTY;
        Map<String, String> variables = Map.of(
                "codeGenType", codeGenType.getValue(),
                "skillsCatalog", skillRegistry.renderCatalog(appId),
                "projectMemory", projectMemory,
                "userMemory", userMemory);
        StringBuilder sb = new StringBuilder();
        List<String> segmentRefs = new ArrayList<>();
        for (String id : PromptVersionRegistry.segmentIds(effectiveMode, codeGenType)) {
            PromptTemplate template = repository.require(id);
            sb.append(repository.render(id, variables).trim()).append("\n\n");
            segmentRefs.add(id + "@" + template.version() + "#" + template.hash().substring(0, 12));
        }
        if (subagentRegistry != null && effectiveMode == RunMode.REACT && codeGenType == CodeGenTypeEnum.VUE_PROJECT) {
            sb.append("## 可用子代理（通过 task 工具派发，改动由 applyPatch 合并）\n")
                    .append(subagentRegistry.catalog(appId)).append("\n\n");
        }
        String systemPrompt = sb.toString().trim();
        PromptAssembly assembly = new PromptAssembly(
                systemPrompt,
                PromptTemplateRepository.sha256(systemPrompt),
                versionRegistry.compositeVersion(effectiveMode, codeGenType),
                effectiveMode,
                codeGenType,
                List.copyOf(segmentRefs));
        log.debug("系统提示词装配完成 mode={} type={} version={} stableHash={}", effectiveMode, codeGenType,
                assembly.versionHash(), assembly.stablePromptHash());
        return assembly;
    }
}