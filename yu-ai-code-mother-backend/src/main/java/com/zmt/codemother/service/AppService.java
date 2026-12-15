package com.zmt.codemother.service;

import com.mybatisflex.core.query.QueryWrapper;
import com.mybatisflex.core.service.IService;
import com.zmt.codemother.model.dto.app.AppAddRequest;
import com.zmt.codemother.model.dto.app.AppQueryRequest;
import com.zmt.codemother.model.entity.App;
import com.zmt.codemother.model.entity.User;
import com.zmt.codemother.agent.RunMode;
import com.zmt.codemother.agent.run.RunHandle;
import com.zmt.codemother.model.vo.AppVO;

import java.util.List;

/**
 * 应用 服务层。
 *
 * @author zmt
 */
public interface AppService extends IService<App> {

    /**
     * 通过对话生成应用代码
     *
     * @param appId     应用 ID
     * @param message   提示词
     * @param loginUser 登录用户
     * @return 运行上下文与原始内容流
     */
    RunHandle chatToGenCode(Long appId, String message, User loginUser);

    /**
     * 通过对话生成应用代码，并指定工作模式（REACT / PLAN）
     */
    RunHandle chatToGenCode(Long appId, String message, User loginUser, RunMode mode);

    /**
     * 批准一份待批准计划：以 REACT 模式开启执行运行
     */
    RunHandle approvePlan(String planRunId, User loginUser);

    /**
     * 拒绝一份待批准计划
     */
    Boolean rejectPlan(String planRunId, User loginUser);

    /**
     * 创建应用
     *
     * @param appAddRequest
     * @param loginUser
     * @return
     */
    Long createApp(AppAddRequest appAddRequest, User loginUser);

    /**
     * 应用部署
     *
     * @param appId     应用 ID
     * @param loginUser 登录用户
     * @return 可访问的部署地址
     */
    String deployApp(Long appId, User loginUser);

    /**
     * 异步生成应用截图并更新封面
     *
     * @param appId  应用ID
     * @param appUrl 应用访问URL
     */
    void generateAppScreenshotAsync(Long appId, String appUrl);

    /**
     * 获取应用封装类
     *
     * @param app
     * @return
     */
    AppVO getAppVO(App app);

    /**
     * 获取应用封装类列表
     *
     * @param appList
     * @return
     */
    List<AppVO> getAppVOList(List<App> appList);

    /**
     * 构造应用查询条件
     *
     * @param appQueryRequest
     * @return
     */
    QueryWrapper getQueryWrapper(AppQueryRequest appQueryRequest);

}
