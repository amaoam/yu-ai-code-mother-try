package com.zmt.codemother.agent.plan;

import cn.hutool.json.JSONUtil;
import com.zmt.codemother.exception.BusinessException;
import com.zmt.codemother.exception.ErrorCode;
import com.zmt.codemother.workspace.WorkspaceRoot;
import lombok.extern.slf4j.Slf4j;
import org.springframework.stereotype.Component;

import java.io.IOException;
import java.nio.charset.StandardCharsets;
import java.nio.file.Files;
import java.nio.file.Path;
import java.time.LocalDateTime;
@Slf4j
@Component
public class PlanStore {

    public static final String STATUS_PENDING = "PENDING";
    public static final String STATUS_APPROVED = "APPROVED";
    public static final String STATUS_REJECTED = "REJECTED";

    private final WorkspaceRoot workspaceRoot;

    public PlanStore(WorkspaceRoot workspaceRoot) {
        this.workspaceRoot = workspaceRoot;
    }

    /**
     * 保存一份待批准计划，planId 复用 runId
     */
    public PlanRecord submit(long appId, String runId, String plan) {
        validatePlanId(runId);
        PlanRecord record = PlanRecord.builder()
                .planId(runId)
                .runId(runId)
                .appId(appId)
                .plan(plan)
                .status(STATUS_PENDING)
                .createTime(LocalDateTime.now())
                .build();
        write(appId, runId, record);
        log.info("计划已提交 appId={} planId={} chars={}", appId, runId, plan.length());
        return record;
    }

    public PlanRecord find(long appId, String planId) {
        validatePlanId(planId);
        Path file = planFile(appId, planId);
        if (!Files.exists(file)) {
            return null;
        }
        try {
            return JSONUtil.toBean(Files.readString(file, StandardCharsets.UTF_8), PlanRecord.class);
        } catch (IOException e) {
            throw new BusinessException(ErrorCode.SYSTEM_ERROR, "计划读取失败: " + e.getMessage());
        }
    }

    public PlanRecord require(long appId, String planId) {
        PlanRecord record = find(appId, planId);
        if (record == null) {
            throw new BusinessException(ErrorCode.NOT_FOUND_ERROR, "计划不存在");
        }
        return record;
    }

    public synchronized PlanRecord approve(long appId, String planId) {
        return decide(appId, planId, STATUS_APPROVED);
    }

    public synchronized PlanRecord reject(long appId, String planId) {
        return decide(appId, planId, STATUS_REJECTED);
    }

    /**
     * 批准后启动执行失败时回滚为待批准，允许用户重试
     */
    public synchronized PlanRecord revertToPending(long appId, String planId) {
        PlanRecord record = require(appId, planId);
        if (!STATUS_APPROVED.equals(record.getStatus())) {
            return record;
        }
        record.setStatus(STATUS_PENDING);
        record.setDecidedAt(null);
        write(appId, planId, record);
        log.warn("计划已回滚为待批准 appId={} planId={}", appId, planId);
        return record;
    }

    private PlanRecord decide(long appId, String planId, String targetStatus) {
        PlanRecord record = require(appId, planId);
        if (!STATUS_PENDING.equals(record.getStatus())) {
            throw new BusinessException(ErrorCode.OPERATION_ERROR, "计划已处理，当前状态: " + record.getStatus());
        }
        record.setStatus(targetStatus);
        record.setDecidedAt(LocalDateTime.now());
        write(appId, planId, record);
        return record;
    }

    public Path planFile(long appId, String planId) {
        return workspaceRoot.metaDir(appId).resolve("plan-" + planId + ".json");
    }

    private void write(long appId, String planId, PlanRecord record) {
        try {
            Path dir = workspaceRoot.ensureMetaDir(appId);
            Files.writeString(dir.resolve("plan-" + planId + ".json"),
                    JSONUtil.toJsonPrettyStr(record), StandardCharsets.UTF_8);
        } catch (IOException e) {
            throw new BusinessException(ErrorCode.SYSTEM_ERROR, "计划保存失败: " + e.getMessage());
        }
    }

    /**
     * planId 会拼进文件名，只允许服务端生成的 runId 字符集
     */
    private void validatePlanId(String planId) {
        if (planId == null || !planId.matches("[A-Za-z0-9_-]+")) {
            throw new BusinessException(ErrorCode.PARAMS_ERROR, "计划 ID 非法");
        }
    }
}
