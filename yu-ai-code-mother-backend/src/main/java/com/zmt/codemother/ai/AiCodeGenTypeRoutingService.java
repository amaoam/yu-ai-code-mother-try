package com.zmt.codemother.ai;

import com.zmt.codemother.model.enums.CodeGenTypeEnum;

/**
 * 代码生成类型路由服务。
 * <p>
 * B1 起实现改为确定性规则（{@code ai.routing.RuleBasedCodeGenTypeRoutingService}），
 * 不再走模型调用，接口保持稳定以便 B3 换成 plan mode 决策。
 */
public interface AiCodeGenTypeRoutingService {

    /**
     * 根据用户需求选择代码生成类型
     *
     * @param userPrompt 用户输入的需求描述
     * @return 推荐的代码生成类型
     */
    CodeGenTypeEnum routeCodeGenType(String userPrompt);
}
