package com.zmt.codemother.agent.context;

import com.zmt.codemother.mapper.ToolInvocationMapper;
import com.zmt.codemother.model.entity.ToolInvocation;
import jakarta.annotation.Resource;
import org.springframework.stereotype.Component;

/**
 * 把 toocompact 折叠后的 result_ref（形如 tool_invocation#<id>）解析回完整工具结果。
 */
@Component
public class ToolInvocationResultResolver {

    public static final String PREFIX = "tool_invocation#";

    @Resource
    private ToolInvocationMapper toolInvocationMapper;

    public String resolve(String resultRef) {
        if (resultRef == null || !resultRef.startsWith(PREFIX)) {
            return null;
        }
        String idPart = resultRef.substring(PREFIX.length());
        try {
            return resolve(Long.parseLong(idPart));
        } catch (NumberFormatException e) {
            return null;
        }
    }

    public String resolve(Long invocationId) {
        if (invocationId == null) {
            return null;
        }
        ToolInvocation invocation = toolInvocationMapper.selectOneById(invocationId);
        return invocation == null ? null : invocation.getResult();
    }
}