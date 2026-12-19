package com.zmt.codemother.controller;

import cn.hutool.core.bean.BeanUtil;
import cn.hutool.core.util.StrUtil;
import com.mybatisflex.core.paginate.Page;
import com.mybatisflex.core.query.QueryWrapper;
import com.zmt.codemother.agent.RunMode;
import com.zmt.codemother.agent.run.AgentRunRegistry;
import com.zmt.codemother.agent.run.RunContext;
import com.zmt.codemother.agent.run.RunEventStream;
import com.zmt.codemother.agent.run.RunHandle;
import com.zmt.codemother.annotation.AuthCheck;
import com.zmt.codemother.common.BaseResponse;
import com.zmt.codemother.common.DeleteRequest;
import com.zmt.codemother.common.ResultUtils;
import com.zmt.codemother.constant.AppConstant;
import com.zmt.codemother.core.delivery.DeploymentService;
import com.zmt.codemother.core.delivery.DeploymentVersion;
import com.zmt.codemother.constant.UserConstant;
import com.zmt.codemother.exception.BusinessException;
import com.zmt.codemother.exception.ErrorCode;
import com.zmt.codemother.exception.ThrowUtils;
import com.zmt.codemother.model.dto.app.*;
import com.zmt.codemother.model.entity.User;
import com.zmt.codemother.model.vo.AppVO;
import com.zmt.codemother.model.vo.DeployVersionsVO;
import com.zmt.codemother.ratelimter.annotation.RateLimit;
import com.zmt.codemother.ratelimter.enums.RateLimitType;
import com.zmt.codemother.service.ProjectDownloadService;
import com.zmt.codemother.service.UserService;
import jakarta.annotation.Resource;
import jakarta.servlet.http.HttpServletRequest;
import jakarta.servlet.http.HttpServletResponse;
import org.springframework.cache.annotation.Cacheable;
import org.springframework.http.MediaType;
import org.springframework.http.codec.ServerSentEvent;
import org.springframework.web.bind.annotation.*;
import com.zmt.codemother.model.entity.App;
import com.zmt.codemother.service.AppService;
import reactor.core.publisher.Flux;

import java.time.LocalDateTime;
import java.util.List;

/**
 * 应用 控制层。
 *
 * @author zmt
 */
@RestController
@RequestMapping("/app")
public class AppController {

    @Resource
    private AppService appService;

    @Resource
    private UserService userService;

    @Resource
    private ProjectDownloadService projectDownloadService;

    @Resource
    private DeploymentService deploymentService;

    @Resource
    private AgentRunRegistry agentRunRegistry;

    @Resource
    private RunEventStream runEventStream;

    @GetMapping(value = "/chat/gen/code", produces = MediaType.TEXT_EVENT_STREAM_VALUE)
    @RateLimit(limitType = RateLimitType.USER, rate = 5, rateInterval = 60, message = "AI 对话请求过于频繁，请稍后再试")
    public Flux<ServerSentEvent<String>> chatToGenCode(@RequestParam(required = false) Long appId,
                                                       @RequestParam(required = false) String message,
                                                       @RequestParam(required = false) String runId,
                                                       @RequestParam(required = false) String lastEventId,
                                                       @RequestParam(required = false) String mode,
                                                       @RequestHeader(value = "Last-Event-ID", required = false) String lastEventIdHeader,
                                                       HttpServletRequest request) {
        // 整个建立过程放进 defer：同步异常也只以 SSE 事件返回，不会在响应头提交后再写第二遍
        return Flux.defer(() -> {
                    // 断线续流：runId 有值表示接回已有运行，只回放事件，不重新生成
                    if (StrUtil.isNotBlank(runId)) {
                        String cursor = StrUtil.isNotBlank(lastEventId) ? lastEventId : lastEventIdHeader;
                        return resumeRun(runId, cursor, request);
                    }
                    // 参数校验（续流分支不需要 message，故只在此校验）
                    ThrowUtils.throwIf(appId == null || appId <= 0, ErrorCode.PARAMS_ERROR, "应用 id 错误");
                    ThrowUtils.throwIf(StrUtil.isBlank(message), ErrorCode.PARAMS_ERROR, "提示词不能为空");
                    User loginUser = userService.getLoginUser(request);
                    RunMode runMode;
                    try {
                        runMode = RunMode.parse(mode);
                    } catch (IllegalArgumentException e) {
                        throw new BusinessException(ErrorCode.PARAMS_ERROR, e.getMessage());
                    }
                    RunHandle handle = appService.chatToGenCode(appId, message, loginUser, runMode);
                    return runEventStream.wrap(handle.content(), handle.context());
                })
                .onErrorResume(error -> runEventStream.failure(error));
    }

    /**
     * 断线续流：只允许运行发起人续流
     */
    private Flux<ServerSentEvent<String>> resumeRun(String runId, String lastEventId, HttpServletRequest request) {
        User loginUser = userService.getLoginUser(request);
        RunContext context = agentRunRegistry.require(runId);
        ThrowUtils.throwIf(context.getUserId() != loginUser.getId(), ErrorCode.NO_AUTH_ERROR, "无权限续流该运行");
        return runEventStream.resume(runId, parseLastEventId(lastEventId));
    }

    /**
     * 停止生成：协作式取消本次运行
     */
    @PostMapping("/run/cancel")
    public BaseResponse<Boolean> cancelRun(@RequestParam String runId, HttpServletRequest request) {
        ThrowUtils.throwIf(StrUtil.isBlank(runId), ErrorCode.PARAMS_ERROR, "运行 ID 不能为空");
        User loginUser = userService.getLoginUser(request);
        boolean requested = agentRunRegistry.cancel(runId, loginUser.getId());
        return ResultUtils.success(requested);
    }

    /**
     * 批准计划：以 REACT 模式开启执行运行，返回与对话一致的 SSE 流
     */
    @GetMapping(value = "/plan/approve", produces = MediaType.TEXT_EVENT_STREAM_VALUE)
    @RateLimit(limitType = RateLimitType.USER, rate = 5, rateInterval = 60, message = "AI 对话请求过于频繁，请稍后再试")
    public Flux<ServerSentEvent<String>> approvePlan(@RequestParam(required = false) String runId,
                                                     HttpServletRequest request) {
        return Flux.defer(() -> {
                    ThrowUtils.throwIf(StrUtil.isBlank(runId), ErrorCode.PARAMS_ERROR, "计划 ID 不能为空");
                    User loginUser = userService.getLoginUser(request);
                    RunHandle handle = appService.approvePlan(runId, loginUser);
                    return runEventStream.wrap(handle.content(), handle.context());
                })
                .onErrorResume(error -> runEventStream.failure(error));
    }

    /**
     * 拒绝计划：不执行任何写操作
     */
    @PostMapping("/plan/reject")
    public BaseResponse<Boolean> rejectPlan(@RequestParam String runId, HttpServletRequest request) {
        ThrowUtils.throwIf(StrUtil.isBlank(runId), ErrorCode.PARAMS_ERROR, "计划 ID 不能为空");
        User loginUser = userService.getLoginUser(request);
        return ResultUtils.success(appService.rejectPlan(runId, loginUser));
    }

    /**
     * 解析 Last-Event-ID，非法值按从头回放处理
     */
    private long parseLastEventId(String lastEventId) {
        if (StrUtil.isBlank(lastEventId)) {
            return 0L;
        }
        try {
            return Math.max(Long.parseLong(lastEventId.trim()), 0L);
        } catch (NumberFormatException e) {
            return 0L;
        }
    }

    /**
     * 应用部署
     *
     * @param appDeployRequest 部署请求
     * @param request          请求
     * @return 部署 URL
     */
    @PostMapping("/deploy")
    public BaseResponse<String> deployApp(@RequestBody AppDeployRequest appDeployRequest, HttpServletRequest request) {
        // 检查部署请求是否为空
        ThrowUtils.throwIf(appDeployRequest == null, ErrorCode.PARAMS_ERROR);
        // 获取应用 ID
        Long appId = appDeployRequest.getAppId();
        // 检查应用 ID 是否为空
        ThrowUtils.throwIf(appId == null || appId <= 0, ErrorCode.PARAMS_ERROR, "应用 ID 不能为空");
        // 获取当前登录用户
        User loginUser = userService.getLoginUser(request);
        // 调用服务部署应用
        String deployUrl = appService.deployApp(appId, loginUser);
        // 返回部署 URL
        return ResultUtils.success(deployUrl);
    }

    /**
     * 下载应用代码
     *
     * @param appId    应用ID
     * @param request  请求
     * @param response 响应
     */
    @GetMapping("/download/{appId}")
    public void downloadAppCode(@PathVariable Long appId,
                                HttpServletRequest request,
                                HttpServletResponse response) {
        // 权限校验：只有应用创建者可以下载
        requireOwnedApp(appId, request);
        // 下载当前线上部署版本对应的不可变产物（与线上同 hash），未部署时提示先部署
        projectDownloadService.downloadDeployedArtifactZip(appId, String.valueOf(appId), response);
    }

    /**
     * 查询应用部署版本列表
     *
     * @param appId   应用 ID
     * @param request 请求
     * @return 当前版本号与历史版本列表
     */
    @GetMapping("/deploy/versions")
    public BaseResponse<DeployVersionsVO> listDeployVersions(@RequestParam Long appId, HttpServletRequest request) {
        requireOwnedApp(appId, request);
        DeploymentVersion current = deploymentService.current(appId);
        DeployVersionsVO vo = DeployVersionsVO.builder()
                .currentVersion(current == null ? null : current.getVersion())
                .versions(deploymentService.versions(appId))
                .build();
        return ResultUtils.success(vo);
    }

    /**
     * 回滚应用到指定历史版本（只切换 current 指针，不删除任何产物）
     *
     * @param appRollbackRequest 回滚请求
     * @param request            请求
     * @return 回滚后的当前版本信息
     */
    @PostMapping("/deploy/rollback")
    public BaseResponse<DeploymentVersion> rollbackDeploy(@RequestBody AppRollbackRequest appRollbackRequest,
                                                           HttpServletRequest request) {
        ThrowUtils.throwIf(appRollbackRequest == null, ErrorCode.PARAMS_ERROR);
        ThrowUtils.throwIf(StrUtil.isBlank(appRollbackRequest.getVersion()), ErrorCode.PARAMS_ERROR, "目标版本不能为空");
        Long appId = appRollbackRequest.getAppId();
        requireOwnedApp(appId, request);
        DeploymentVersion target = deploymentService.rollback(appId, appRollbackRequest.getVersion());
        return ResultUtils.success(target);
    }

    /**
     * 校验应用存在且属于当前登录用户
     */
    private App requireOwnedApp(Long appId, HttpServletRequest request) {
        ThrowUtils.throwIf(appId == null || appId <= 0, ErrorCode.PARAMS_ERROR, "应用 ID 不能为空");
        App app = appService.getById(appId);
        ThrowUtils.throwIf(app == null, ErrorCode.NOT_FOUND_ERROR, "应用不存在");
        User loginUser = userService.getLoginUser(request);
        if (!app.getUserId().equals(loginUser.getId())) {
            throw new BusinessException(ErrorCode.NO_AUTH_ERROR, "无权限操作该应用");
        }
        return app;
    }

    /**
     * 创建应用
     *
     * @param appAddRequest 创建应用请求
     * @param request       请求
     * @return 应用 id
     */
    @PostMapping("/add")
    public BaseResponse<Long> addApp(@RequestBody AppAddRequest appAddRequest, HttpServletRequest request) {
        ThrowUtils.throwIf(appAddRequest == null, ErrorCode.PARAMS_ERROR);
        // 获取当前登录用户
        User loginUser = userService.getLoginUser(request);
        Long appId = appService.createApp(appAddRequest, loginUser);
        return ResultUtils.success(appId);
    }

    /**
     * 更新应用（用户只能更新自己的应用名称）
     *
     * @param appUpdateRequest 更新请求
     * @param request          请求
     * @return 更新结果
     */
    @PostMapping("/update")
    public BaseResponse<Boolean> updateApp(@RequestBody AppUpdateRequest appUpdateRequest, HttpServletRequest request) {
        if (appUpdateRequest == null || appUpdateRequest.getId() == null) {
            throw new BusinessException(ErrorCode.PARAMS_ERROR);
        }
        User loginUser = userService.getLoginUser(request);
        long id = appUpdateRequest.getId();
        // 判断是否存在
        App oldApp = appService.getById(id);
        ThrowUtils.throwIf(oldApp == null, ErrorCode.NOT_FOUND_ERROR);
        // 仅本人可更新
        if (!oldApp.getUserId().equals(loginUser.getId())) {
            throw new BusinessException(ErrorCode.NO_AUTH_ERROR);
        }
        App app = new App();
        app.setId(id);
        app.setAppName(appUpdateRequest.getAppName());
        // 设置编辑时间
        app.setEditTime(LocalDateTime.now());
        boolean result = appService.updateById(app);
        ThrowUtils.throwIf(!result, ErrorCode.OPERATION_ERROR);
        return ResultUtils.success(true);
    }

    /**
     * 删除应用（用户只能删除自己的应用）
     *
     * @param deleteRequest 删除请求
     * @param request       请求
     * @return 删除结果
     */
    @PostMapping("/delete")
    public BaseResponse<Boolean> deleteApp(@RequestBody DeleteRequest deleteRequest, HttpServletRequest request) {
        if (deleteRequest == null || deleteRequest.getId() <= 0) {
            throw new BusinessException(ErrorCode.PARAMS_ERROR);
        }
        User loginUser = userService.getLoginUser(request);
        long id = deleteRequest.getId();
        // 判断是否存在
        App oldApp = appService.getById(id);
        ThrowUtils.throwIf(oldApp == null, ErrorCode.NOT_FOUND_ERROR);
        // 仅本人或管理员可删除
        if (!oldApp.getUserId().equals(loginUser.getId()) && !UserConstant.ADMIN_ROLE.equals(loginUser.getUserRole())) {
            throw new BusinessException(ErrorCode.NO_AUTH_ERROR);
        }
        boolean result = appService.removeById(id);
        return ResultUtils.success(result);
    }

    /**
     * 根据 id 获取应用详情
     *
     * @param id 应用 id
     * @return 应用详情
     */
    @GetMapping("/get/vo")
    public BaseResponse<AppVO> getAppVOById(long id) {
        ThrowUtils.throwIf(id <= 0, ErrorCode.PARAMS_ERROR);
        // 查询数据库
        App app = appService.getById(id);
        ThrowUtils.throwIf(app == null, ErrorCode.NOT_FOUND_ERROR);
        // 获取封装类（包含用户信息）
        return ResultUtils.success(appService.getAppVO(app));
    }

    /**
     * 分页获取当前用户创建的应用列表
     *
     * @param appQueryRequest 查询请求
     * @param request         请求
     * @return 应用列表
     */
    @PostMapping("/my/list/page/vo")
    public BaseResponse<Page<AppVO>> listMyAppVOByPage(@RequestBody AppQueryRequest appQueryRequest, HttpServletRequest request) {
        ThrowUtils.throwIf(appQueryRequest == null, ErrorCode.PARAMS_ERROR);
        User loginUser = userService.getLoginUser(request);
        // 限制每页最多 20 个
        long pageSize = appQueryRequest.getPageSize();
        ThrowUtils.throwIf(pageSize > 20, ErrorCode.PARAMS_ERROR, "每页最多查询 20 个应用");
        long pageNum = appQueryRequest.getPageNum();
        // 只查询当前用户的应用
        appQueryRequest.setUserId(loginUser.getId());
        QueryWrapper queryWrapper = appService.getQueryWrapper(appQueryRequest);
        Page<App> appPage = appService.page(Page.of(pageNum, pageSize), queryWrapper);
        // 数据封装
        Page<AppVO> appVOPage = new Page<>(pageNum, pageSize, appPage.getTotalRow());
        List<AppVO> appVOList = appService.getAppVOList(appPage.getRecords());
        appVOPage.setRecords(appVOList);
        return ResultUtils.success(appVOPage);
    }

    /**
     * 分页获取精选应用列表
     *
     * @param appQueryRequest 查询请求
     * @return 精选应用列表
     */
    @PostMapping("/good/list/page/vo")
    @Cacheable(
            value = "good_app_page",
            key = "T(com.zmt.codemother.utils.CacheKeyUtils).generateKey(#appQueryRequest)",
            condition = "#appQueryRequest.pageNum <= 10"
    )
    public BaseResponse<Page<AppVO>> listGoodAppVOByPage(@RequestBody AppQueryRequest appQueryRequest) {
        ThrowUtils.throwIf(appQueryRequest == null, ErrorCode.PARAMS_ERROR);
        // 限制每页最多 20 个
        long pageSize = appQueryRequest.getPageSize();
        ThrowUtils.throwIf(pageSize > 20, ErrorCode.PARAMS_ERROR, "每页最多查询 20 个应用");
        long pageNum = appQueryRequest.getPageNum();
        // 只查询精选的应用
        appQueryRequest.setPriority(AppConstant.GOOD_APP_PRIORITY);
        QueryWrapper queryWrapper = appService.getQueryWrapper(appQueryRequest);
        // 分页查询
        Page<App> appPage = appService.page(Page.of(pageNum, pageSize), queryWrapper);
        // 数据封装
        Page<AppVO> appVOPage = new Page<>(pageNum, pageSize, appPage.getTotalRow());
        List<AppVO> appVOList = appService.getAppVOList(appPage.getRecords());
        appVOPage.setRecords(appVOList);
        return ResultUtils.success(appVOPage);
    }

    /**
     * 管理员删除应用
     *
     * @param deleteRequest 删除请求
     * @return 删除结果
     */
    @PostMapping("/admin/delete")
    @AuthCheck(mustRole = UserConstant.ADMIN_ROLE)
    public BaseResponse<Boolean> deleteAppByAdmin(@RequestBody DeleteRequest deleteRequest) {
        if (deleteRequest == null || deleteRequest.getId() <= 0) {
            throw new BusinessException(ErrorCode.PARAMS_ERROR);
        }
        long id = deleteRequest.getId();
        // 判断是否存在
        App oldApp = appService.getById(id);
        ThrowUtils.throwIf(oldApp == null, ErrorCode.NOT_FOUND_ERROR);
        boolean result = appService.removeById(id);
        return ResultUtils.success(result);
    }

    /**
     * 管理员更新应用
     *
     * @param appAdminUpdateRequest 更新请求
     * @return 更新结果
     */
    @PostMapping("/admin/update")
    @AuthCheck(mustRole = UserConstant.ADMIN_ROLE)
    public BaseResponse<Boolean> updateAppByAdmin(@RequestBody AppAdminUpdateRequest appAdminUpdateRequest) {
        if (appAdminUpdateRequest == null || appAdminUpdateRequest.getId() == null) {
            throw new BusinessException(ErrorCode.PARAMS_ERROR);
        }
        long id = appAdminUpdateRequest.getId();
        // 判断是否存在
        App oldApp = appService.getById(id);
        ThrowUtils.throwIf(oldApp == null, ErrorCode.NOT_FOUND_ERROR);
        App app = new App();
        BeanUtil.copyProperties(appAdminUpdateRequest, app);
        // 设置编辑时间
        app.setEditTime(LocalDateTime.now());
        boolean result = appService.updateById(app);
        ThrowUtils.throwIf(!result, ErrorCode.OPERATION_ERROR);
        return ResultUtils.success(true);
    }

    /**
     * 管理员分页获取应用列表
     *
     * @param appQueryRequest 查询请求
     * @return 应用列表
     */
    @PostMapping("/admin/list/page/vo")
    @AuthCheck(mustRole = UserConstant.ADMIN_ROLE)
    public BaseResponse<Page<AppVO>> listAppVOByPageByAdmin(@RequestBody AppQueryRequest appQueryRequest) {
        ThrowUtils.throwIf(appQueryRequest == null, ErrorCode.PARAMS_ERROR);
        long pageNum = appQueryRequest.getPageNum();
        long pageSize = appQueryRequest.getPageSize();
        QueryWrapper queryWrapper = appService.getQueryWrapper(appQueryRequest);
        Page<App> appPage = appService.page(Page.of(pageNum, pageSize), queryWrapper);
        // 数据封装
        Page<AppVO> appVOPage = new Page<>(pageNum, pageSize, appPage.getTotalRow());
        List<AppVO> appVOList = appService.getAppVOList(appPage.getRecords());
        appVOPage.setRecords(appVOList);
        return ResultUtils.success(appVOPage);
    }

    /**
     * 管理员根据 id 获取应用详情
     *
     * @param id 应用 id
     * @return 应用详情
     */
    @GetMapping("/admin/get/vo")
    @AuthCheck(mustRole = UserConstant.ADMIN_ROLE)
    public BaseResponse<AppVO> getAppVOByIdByAdmin(long id) {
        ThrowUtils.throwIf(id <= 0, ErrorCode.PARAMS_ERROR);
        // 查询数据库
        App app = appService.getById(id);
        ThrowUtils.throwIf(app == null, ErrorCode.NOT_FOUND_ERROR);
        // 获取封装类
        return ResultUtils.success(appService.getAppVO(app));
    }
}
