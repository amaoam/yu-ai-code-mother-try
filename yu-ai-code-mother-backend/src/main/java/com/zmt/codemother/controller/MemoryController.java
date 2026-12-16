package com.zmt.codemother.controller;

import com.zmt.codemother.agent.memory.MemoryEntry;
import com.zmt.codemother.agent.memory.MemoryHistoryRecord;
import com.zmt.codemother.agent.memory.MemorySection;
import com.zmt.codemother.agent.memory.MemoryService;
import com.zmt.codemother.agent.memory.MemorySource;
import com.zmt.codemother.common.BaseResponse;
import com.zmt.codemother.common.ResultUtils;
import com.zmt.codemother.exception.BusinessException;
import com.zmt.codemother.exception.ErrorCode;
import com.zmt.codemother.exception.ThrowUtils;
import com.zmt.codemother.model.dto.memory.MemoryEntryRequest;
import com.zmt.codemother.model.dto.memory.MemoryUpdateRequest;
import com.zmt.codemother.model.dto.memory.MemoryWriteRequest;
import com.zmt.codemother.model.entity.App;
import com.zmt.codemother.model.entity.User;
import com.zmt.codemother.service.AppService;
import com.zmt.codemother.service.UserService;
import jakarta.annotation.Resource;
import jakarta.servlet.http.HttpServletRequest;
import org.springframework.web.bind.annotation.GetMapping;
import org.springframework.web.bind.annotation.PostMapping;
import org.springframework.web.bind.annotation.RequestBody;
import org.springframework.web.bind.annotation.RequestMapping;
import org.springframework.web.bind.annotation.RequestParam;
import org.springframework.web.bind.annotation.RestController;

import java.util.List;

/**
 * 记忆管理接口（B5）：项目记忆按 appId 归属校验，用户偏好一律取当前登录用户。
 */
@RestController
@RequestMapping("/app/memory")
public class MemoryController {

    @Resource
    private MemoryService memoryService;

    @Resource
    private AppService appService;

    @Resource
    private UserService userService;

    // ---------------------------------------------------------------- 查询

    @GetMapping("/project/list")
    public BaseResponse<List<MemoryEntry>> listProject(@RequestParam Long appId, HttpServletRequest request) {
        User loginUser = userService.getLoginUser(request);
        checkAppOwner(appId, loginUser);
        return ResultUtils.success(memoryService.listProject(appId));
    }

    @GetMapping("/project/history")
    public BaseResponse<List<MemoryHistoryRecord>> projectHistory(@RequestParam Long appId,
                                                                  HttpServletRequest request) {
        User loginUser = userService.getLoginUser(request);
        checkAppOwner(appId, loginUser);
        return ResultUtils.success(memoryService.projectHistory(appId));
    }

    @GetMapping("/user/list")
    public BaseResponse<List<MemoryEntry>> listUser(HttpServletRequest request) {
        User loginUser = userService.getLoginUser(request);
        return ResultUtils.success(memoryService.listUser(loginUser.getId()));
    }

    @GetMapping("/user/history")
    public BaseResponse<List<MemoryHistoryRecord>> userHistory(HttpServletRequest request) {
        User loginUser = userService.getLoginUser(request);
        return ResultUtils.success(memoryService.userHistory(loginUser.getId()));
    }

    // ---------------------------------------------------------------- 写入

    @PostMapping("/project/write")
    public BaseResponse<MemoryEntry> writeProject(@RequestBody MemoryWriteRequest body,
                                                  HttpServletRequest request) {
        User loginUser = userService.getLoginUser(request);
        checkAppOwner(body.getAppId(), loginUser);
        MemoryEntry entry = memoryService.writeProject(body.getAppId(), parseSection(body.getSection()),
                body.getTopic(), body.getContent(), importanceOrDefault(body.getImportance()),
                MemorySource.USER_EXPLICIT, "api:user:" + loginUser.getId());
        return ResultUtils.success(entry);
    }

    @PostMapping("/user/write")
    public BaseResponse<MemoryEntry> writeUser(@RequestBody MemoryWriteRequest body,
                                               HttpServletRequest request) {
        User loginUser = userService.getLoginUser(request);
        String section = body.getSection() == null || body.getSection().isBlank()
                ? MemorySection.PREFERENCE.getCode() : body.getSection();
        MemoryEntry entry = memoryService.writeUser(loginUser.getId(), parseSection(section), body.getTopic(),
                body.getContent(), importanceOrDefault(body.getImportance()),
                MemorySource.USER_EXPLICIT, "api:user:" + loginUser.getId());
        return ResultUtils.success(entry);
    }

    // ---------------------------------------------------------------- 更正

    @PostMapping("/project/correct")
    public BaseResponse<MemoryEntry> correctProject(@RequestBody MemoryUpdateRequest body,
                                                    HttpServletRequest request) {
        User loginUser = userService.getLoginUser(request);
        checkAppOwner(body.getAppId(), loginUser);
        return ResultUtils.success(memoryService.correctProject(body.getAppId(), body.getId(), body.getContent(),
                body.getImportance()));
    }

    @PostMapping("/user/correct")
    public BaseResponse<MemoryEntry> correctUser(@RequestBody MemoryUpdateRequest body,
                                                 HttpServletRequest request) {
        User loginUser = userService.getLoginUser(request);
        return ResultUtils.success(memoryService.correctUser(loginUser.getId(), body.getId(), body.getContent(),
                body.getImportance()));
    }

    // ---------------------------------------------------------------- 删除

    @PostMapping("/project/delete")
    public BaseResponse<Boolean> deleteProject(@RequestBody MemoryEntryRequest body,
                                               HttpServletRequest request) {
        User loginUser = userService.getLoginUser(request);
        checkAppOwner(body.getAppId(), loginUser);
        memoryService.deleteProject(body.getAppId(), body.getId());
        return ResultUtils.success(true);
    }

    @PostMapping("/user/delete")
    public BaseResponse<Boolean> deleteUser(@RequestBody MemoryEntryRequest body,
                                            HttpServletRequest request) {
        User loginUser = userService.getLoginUser(request);
        memoryService.deleteUser(loginUser.getId(), body.getId());
        return ResultUtils.success(true);
    }

    // ---------------------------------------------------------------- 候选确认 / 拒绝

    @PostMapping("/project/confirm")
    public BaseResponse<MemoryEntry> confirmProject(@RequestBody MemoryEntryRequest body,
                                                    HttpServletRequest request) {
        User loginUser = userService.getLoginUser(request);
        checkAppOwner(body.getAppId(), loginUser);
        return ResultUtils.success(memoryService.confirmProject(body.getAppId(), body.getId()));
    }

    @PostMapping("/project/reject")
    public BaseResponse<Boolean> rejectProject(@RequestBody MemoryEntryRequest body,
                                               HttpServletRequest request) {
        User loginUser = userService.getLoginUser(request);
        checkAppOwner(body.getAppId(), loginUser);
        memoryService.rejectProject(body.getAppId(), body.getId());
        return ResultUtils.success(true);
    }

    @PostMapping("/user/confirm")
    public BaseResponse<MemoryEntry> confirmUser(@RequestBody MemoryEntryRequest body,
                                                 HttpServletRequest request) {
        User loginUser = userService.getLoginUser(request);
        return ResultUtils.success(memoryService.confirmUser(loginUser.getId(), body.getId()));
    }

    @PostMapping("/user/reject")
    public BaseResponse<Boolean> rejectUser(@RequestBody MemoryEntryRequest body,
                                            HttpServletRequest request) {
        User loginUser = userService.getLoginUser(request);
        memoryService.rejectUser(loginUser.getId(), body.getId());
        return ResultUtils.success(true);
    }

    // ---------------------------------------------------------------- 内部工具

    private void checkAppOwner(Long appId, User loginUser) {
        ThrowUtils.throwIf(appId == null || appId <= 0, ErrorCode.PARAMS_ERROR, "应用 ID 不能为空");
        App app = appService.getById(appId);
        ThrowUtils.throwIf(app == null, ErrorCode.NOT_FOUND_ERROR, "应用不存在");
        ThrowUtils.throwIf(loginUser == null || !loginUser.getId().equals(app.getUserId()),
                ErrorCode.NO_AUTH_ERROR, "无权限访问该应用");
    }

    private static MemorySection parseSection(String section) {
        try {
            return MemorySection.from(section);
        } catch (IllegalArgumentException e) {
            throw new BusinessException(ErrorCode.PARAMS_ERROR, e.getMessage());
        }
    }

    private static int importanceOrDefault(Integer importance) {
        return importance == null ? MemoryService.DEFAULT_IMPORTANCE : importance;
    }
}
