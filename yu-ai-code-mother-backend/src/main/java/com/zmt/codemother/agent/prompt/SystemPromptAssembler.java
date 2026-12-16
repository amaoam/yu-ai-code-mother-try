package com.zmt.codemother.agent.prompt;

import com.zmt.codemother.agent.RunMode;
import com.zmt.codemother.agent.skill.SkillRegistry;
import com.zmt.codemother.model.enums.CodeGenTypeEnum;
import lombok.extern.slf4j.Slf4j;
import org.springframework.stereotype.Component;

import java.util.ArrayList;
import java.util.List;
import java.util.Map;

/**
 * 系统提示词装配器：core → environment → memory → skills-catalog → mode → task（codegen）。
 * <p>
 * 稳定区（即全部系统提示词段）里只允许出现由 appId 之外的确定性输入派生的内容（如 codeGenType），
 * 不得注入时间戳、随机 ID、运行 ID 等易变内容；易变区只有对话消息。
 */
@Slf4j
@Component
public class SystemPromptAssembler {

    private final PromptTemplateRepository repository;
    private final PromptVersionRegistry versionRegistry;
    private final SkillRegistry skillRegistry;

    public SystemPromptAssembler(PromptTemplateRepository repository, PromptVersionRegistry versionRegistry,
                                 SkillRegistry skillRegistry) {
        this.repository = repository;
        this.versionRegistry = versionRegistry;
        this.skillRegistry = skillRegistry;
    }

    /**
     * @param appId 用于渲染该应用可见的技能目录（项目级技能按 appId 隔离）
     */
    public PromptAssembly assemble(RunMode mode, CodeGenTypeEnum codeGenType, long appId) {
        RunMode effectiveMode = mode == null ? RunMode.REACT : mode;
        Map<String, String> variables = Map.of(
                "codeGenType", codeGenType.getValue(),
                "skillsCatalog", skillRegistry.renderCatalog(appId));
        StringBuilder sb = new StringBuilder();
        List<String> segmentRefs = new ArrayList<>();
        for (String id : PromptVersionRegistry.segmentIds(effectiveMode, codeGenType)) {
            PromptTemplate template = repository.require(id);
            sb.append(repository.render(id, variables).trim()).append("\n\n");
            segmentRefs.add(id + "@" + template.version() + "#" + template.hash().substring(0, 12));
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
