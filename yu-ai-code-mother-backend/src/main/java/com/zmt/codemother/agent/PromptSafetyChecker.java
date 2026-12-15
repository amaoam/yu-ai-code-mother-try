package com.zmt.codemother.agent;

import com.zmt.codemother.ai.guardrail.PromptSafetyInputGuardrail;
import com.zmt.codemother.exception.BusinessException;
import com.zmt.codemother.exception.ErrorCode;
import dev.langchain4j.data.message.UserMessage;
import dev.langchain4j.guardrail.InputGuardrailResult;
import org.springframework.stereotype.Component;

/**
 * 输入护栏：自写 Agent 循环后由门面显式调用，行为与原 AiServices 的 inputGuardrails 一致。
 */
@Component
public class PromptSafetyChecker {

    private final PromptSafetyInputGuardrail guardrail = new PromptSafetyInputGuardrail();

    /**
     * 校验用户输入，不合规直接抛业务异常
     */
    public void check(String userMessage) {
        InputGuardrailResult result = guardrail.validate(UserMessage.from(userMessage == null ? "" : userMessage));
        if (result.failures() == null || result.failures().isEmpty()) {
            return;
        }
        throw new BusinessException(ErrorCode.PARAMS_ERROR, result.failures().get(0).message());
    }
}
