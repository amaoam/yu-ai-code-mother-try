package com.zmt.codemother.agent.run;

import cn.hutool.core.util.IdUtil;
import com.mybatisflex.core.query.QueryWrapper;
import com.zmt.codemother.agent.RunMode;
import com.zmt.codemother.exception.BusinessException;
import com.zmt.codemother.exception.ErrorCode;
import com.zmt.codemother.mapper.AgentRunMapper;
import com.zmt.codemother.model.entity.AgentRun;
import com.zmt.codemother.model.enums.CodeGenTypeEnum;
import jakarta.annotation.Resource;
import lombok.extern.slf4j.Slf4j;
import org.springframework.beans.factory.annotation.Value;
import org.springframework.stereotype.Component;

import java.time.Instant;
import java.time.LocalDateTime;
import java.util.Map;
import java.util.concurrent.ConcurrentHashMap;

/**
 * 运行注册表：创建运行、按 runId 查找、落终态、取消与过期淘汰。
 */
@Slf4j
@Component
public class AgentRunRegistry {

    private static final int MAX_ERROR_LENGTH = 2000;

    @Value("${agent.run.replay-limit:2000}")
    private int replayLimit;

    @Value("${agent.run.retain-minutes:10}")
    private int retainMinutes;

    @Resource
    private AgentRunMapper agentRunMapper;

    private final Map<String, RunContext> runs = new ConcurrentHashMap<>();

    private final Map<String, Instant> finishedAt = new ConcurrentHashMap<>();

    /**
     * 创建一次运行（默认 REACT 模式）
     */
    public RunContext start(long appId, long userId, CodeGenTypeEnum codeGenType) {
        return start(appId, userId, codeGenType, RunMode.REACT, null);
    }

    /**
     * 创建一次运行，同时记录工作模式与系统提示词版本
     */
    public RunContext start(long appId, long userId, CodeGenTypeEnum codeGenType, RunMode mode,
                            String promptVersion) {
        evictExpired();
        RunMode effectiveMode = mode == null ? RunMode.REACT : mode;
        String runId = "run_" + IdUtil.fastSimpleUUID();
        RunContext context = new RunContext(runId, appId, userId, codeGenType, effectiveMode, replayLimit);
        runs.put(runId, context);
        LocalDateTime now = LocalDateTime.now();
        AgentRun row = AgentRun.builder()
                .runId(runId)
                .appId(appId)
                .userId(userId)
                .codeGenType(codeGenType == null ? null : codeGenType.getValue())
                .mode(effectiveMode.name())
                .promptVersion(promptVersion)
                .status(RunStatus.RUNNING.name())
                .lastSeq(0)
                .startTime(now)
                .createTime(now)
                .updateTime(now)
                .build();
        try {
            agentRunMapper.insert(row);
        } catch (Exception e) {
            // 运行台账落库失败不阻断代码生成，只留痕
            log.error("运行记录落库失败, runId={}", runId, e);
        }
        log.info("运行开始 runId={} appId={} userId={} type={} mode={} promptVersion={}", runId, appId, userId,
                codeGenType == null ? null : codeGenType.getValue(), effectiveMode, promptVersion);
        return context;
    }

    /**
     * 从数据库读取运行记录（已结束的运行不在内存注册表中时也能查到）
     */
    public AgentRun findRow(String runId) {
        if (runId == null) {
            return null;
        }
        return agentRunMapper.selectOneByQuery(QueryWrapper.create().eq("runId", runId));
    }

    public AgentRun requireRow(String runId) {
        AgentRun row = findRow(runId);
        if (row == null) {
            throw new BusinessException(ErrorCode.NOT_FOUND_ERROR, "运行不存在或已过期");
        }
        return row;
    }

    public RunContext find(String runId) {
        return runId == null ? null : runs.get(runId);
    }

    public RunContext require(String runId) {
        RunContext context = find(runId);
        if (context == null) {
            throw new BusinessException(ErrorCode.NOT_FOUND_ERROR, "运行不存在或已过期");
        }
        return context;
    }

    /**
     * 落终态并更新台账，重复调用幂等。
     */
    public void finish(RunContext context, RunStatus target, String errorMessage) {
        if (context == null) {
            return;
        }
        if (!context.markFinished(target)) {
            return;
        }
        finishedAt.put(context.getRunId(), Instant.now());
        AgentRun update = AgentRun.builder()
                .status(target.name())
                .lastSeq((int) context.lastSeq())
                .endTime(LocalDateTime.now())
                .updateTime(LocalDateTime.now())
                .errorMessage(truncate(errorMessage))
                .build();
        try {
            agentRunMapper.updateByQuery(update, QueryWrapper.create().eq("runId", context.getRunId()));
        } catch (Exception e) {
            log.error("运行记录更新失败, runId={}", context.getRunId(), e);
        }
        log.info("运行结束 runId={} status={} lastSeq={}", context.getRunId(), target, context.lastSeq());
    }

    /**
     * 请求取消运行（协作式）。
     */
    public boolean cancel(String runId, Long userId) {
        RunContext context = require(runId);
        if (userId != null && userId != context.getUserId()) {
            throw new BusinessException(ErrorCode.NO_AUTH_ERROR, "无权限取消该运行");
        }
        boolean requested = context.getCancelToken().requestCancel("用户主动取消");
        log.info("请求取消运行 runId={} requested={}", runId, requested);
        return requested;
    }

    /**
     * 机会式淘汰已结束且超过保留期的运行
     */
    private void evictExpired() {
        Instant threshold = Instant.now().minusSeconds(Math.max(retainMinutes, 1) * 60L);
        finishedAt.entrySet().removeIf(entry -> {
            if (entry.getValue().isAfter(threshold)) {
                return false;
            }
            runs.remove(entry.getKey());
            return true;
        });
    }

    private String truncate(String message) {
        if (message == null || message.length() <= MAX_ERROR_LENGTH) {
            return message;
        }
        return message.substring(0, MAX_ERROR_LENGTH);
    }
}
