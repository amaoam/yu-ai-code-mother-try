package com.zmt.codemother.agent.plan;

import com.zmt.codemother.exception.BusinessException;
import com.zmt.codemother.workspace.WorkspaceRoot;
import org.junit.jupiter.api.BeforeEach;
import org.junit.jupiter.api.Test;
import org.junit.jupiter.api.io.TempDir;

import java.nio.file.Files;
import java.nio.file.Path;

import static org.junit.jupiter.api.Assertions.assertEquals;
import static org.junit.jupiter.api.Assertions.assertFalse;
import static org.junit.jupiter.api.Assertions.assertNotNull;
import static org.junit.jupiter.api.Assertions.assertNull;
import static org.junit.jupiter.api.Assertions.assertThrows;
import static org.junit.jupiter.api.Assertions.assertTrue;

/**
 * 计划存储：提交/批准/拒绝的状态流转与落盘位置（内部目录，不在项目根）。
 */
class PlanStoreTest {

    @TempDir
    Path tempDir;

    private WorkspaceRoot workspaceRoot;
    private PlanStore planStore;

    @BeforeEach
    void setUp() {
        workspaceRoot = new WorkspaceRoot(tempDir.resolve("projects"), tempDir.resolve("internal"));
        planStore = new PlanStore(workspaceRoot);
    }

    @Test
    void submitWritesPendingPlanIntoMetaDir() {
        PlanRecord record = planStore.submit(7L, "run_abc123", "# 计划\n- 修改 App.vue");
        assertEquals("run_abc123", record.getPlanId());
        assertEquals(PlanStore.STATUS_PENDING, record.getStatus());
        assertNotNull(record.getCreateTime());
        Path file = workspaceRoot.metaDir(7L).resolve("plan-run_abc123.json");
        assertTrue(Files.exists(file));
        assertFalse(file.startsWith(workspaceRoot.projectDir(7L)));
        PlanRecord reloaded = planStore.require(7L, "run_abc123");
        assertEquals(record.getPlan(), reloaded.getPlan());
        assertEquals(PlanStore.STATUS_PENDING, reloaded.getStatus());
    }

    @Test
    void approveMovesPendingToApprovedAndRejectsSecondDecision() {
        planStore.submit(7L, "run_approve", "计划内容");
        PlanRecord approved = planStore.approve(7L, "run_approve");
        assertEquals(PlanStore.STATUS_APPROVED, approved.getStatus());
        assertNotNull(approved.getDecidedAt());
        BusinessException error = assertThrows(BusinessException.class,
                () -> planStore.approve(7L, "run_approve"));
        assertTrue(error.getMessage().contains("计划已处理"));
        assertThrows(BusinessException.class, () -> planStore.reject(7L, "run_approve"));
    }

    @Test
    void revertToPendingOnlyRollsBackApprovedPlan() {
        planStore.submit(7L, "run_revert", "计划内容");
        planStore.approve(7L, "run_revert");
        PlanRecord reverted = planStore.revertToPending(7L, "run_revert");
        assertEquals(PlanStore.STATUS_PENDING, reverted.getStatus());
        assertNull(reverted.getDecidedAt());
        assertEquals(PlanStore.STATUS_PENDING, planStore.require(7L, "run_revert").getStatus());
        planStore.reject(7L, "run_revert");
        assertEquals(PlanStore.STATUS_REJECTED, planStore.revertToPending(7L, "run_revert").getStatus());
    }

    @Test
    void rejectMovesPendingToRejected() {
        planStore.submit(7L, "run_reject", "计划内容");
        PlanRecord rejected = planStore.reject(7L, "run_reject");
        assertEquals(PlanStore.STATUS_REJECTED, rejected.getStatus());
        assertEquals(PlanStore.STATUS_REJECTED, planStore.require(7L, "run_reject").getStatus());
    }

    @Test
    void missingPlanReturnsNullAndRequireThrows() {
        assertNull(planStore.find(7L, "run_missing"));
        assertThrows(BusinessException.class, () -> planStore.require(7L, "run_missing"));
    }

    @Test
    void invalidPlanIdIsRejected() {
        assertThrows(BusinessException.class, () -> planStore.submit(7L, "../escape", "x"));
    }
}
