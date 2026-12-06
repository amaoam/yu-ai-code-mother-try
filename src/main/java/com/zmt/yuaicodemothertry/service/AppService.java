package com.zmt.yuaicodemothertry.service;

import com.mybatisflex.core.query.QueryWrapper;
import com.mybatisflex.core.service.IService;
import com.zmt.yuaicodemothertry.model.dto.app.AppAddRequest;
import com.zmt.yuaicodemothertry.model.dto.app.AppQueryRequest;
import com.zmt.yuaicodemothertry.model.entity.App;
import com.zmt.yuaicodemothertry.model.entity.User;
import com.zmt.yuaicodemothertry.model.vo.AppVO;
import reactor.core.publisher.Flux;

import java.util.List;

/**
 * 应用 服务层。
 *
 * @author zmt
 */
public interface AppService extends IService<App> {

    AppVO getAppVO(App app);

    QueryWrapper getQueryWrapper(AppQueryRequest appQueryRequest);

    List<AppVO> getAppVOList(List<App> appList);


    Flux<String> chatToGenCode(Long appId, String message, User loginUser);

    String deployApp(Long appId, User loginUser);

    void generateAppScreenshotAsync(Long appId, String appUrl);

    Long createApp(AppAddRequest appAddRequest, User loginUser);
}
