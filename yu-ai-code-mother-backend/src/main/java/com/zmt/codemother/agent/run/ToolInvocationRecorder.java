package com.zmt.codemother.agent.run;

import com.zmt.codemother.mapper.ToolInvocationMapper;
import com.zmt.codemother.model.entity.ToolInvocation;
import dev.langchain4j.agent.tool.ToolExecutionRequest;
import jakarta.annotation.Resource;
import lombok.extern.slf4j.Slf4j;
import org.springframework.stereotype.Component;

import java.time.LocalDateTime;

/**
 * 工具调用落库。
 */
@Slf4j
@Component
public class ToolInvocationRecorder {

    private static final int MAX_ARGUMENT_LENGTH = 4000;

    @Resource
    private ToolInvocationMapper toolInvocationMapper;

    /**
     * 记录一次工具调用，返回落库主键；未落库（runtime 为空或写库失败）返回 null。
     * arguments 截断到 4000 字符；result 完整保存，供 microCompact 折叠后的 result_ref 回查。
     *
     * @param runtime    运行句柄，为空表示不记录（例如单测直接调用）
     * @param request    模型给出的工具调用
     * @param status     执行结果 SUCCESS/FAILED
     * @param durationMs 耗时
     */
    public Long record(RunRuntime runtime, ToolExecutionRequest request, String result,
                       String status, long durationMs) {
        if (runtime == null || request == null || !runtime.persistsToolInvocations()) {
            return null;
        }
        LocalDateTime now = LocalDateTime.now();
        ToolInvocation row = ToolInvocation.builder()
                .runId(runtime.runId())
                .appId(runtime.appId())
                .seq(runtime.nextToolInvocationSeq())
                .toolCallId(truncate(request.id(), 64))
                .toolName(truncate(request.name(), 64))
                .arguments(truncate(request.arguments(), MAX_ARGUMENT_LENGTH))
                .result(result)
                .status(status)
                .durationMs(durationMs)
                .startTime(now)
                .endTime(now)
                .createTime(now)
                .build();
        try {
            toolInvocationMapper.insert(row);
            return row.getId();
        } catch (Exception e) {
            log.error("工具调用落库失败, runId={}, tool={}", runtime.runId(), request.name(), e);
            return null;
        }
    }

    private String truncate(String text, int maxLength) {
        if (text == null || text.length() <= maxLength) {
            return text;
        }
        return text.substring(0, maxLength);
    }
}
