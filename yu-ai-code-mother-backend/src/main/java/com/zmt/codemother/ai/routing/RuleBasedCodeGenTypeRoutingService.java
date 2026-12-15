package com.zmt.codemother.ai.routing;

import com.zmt.codemother.ai.AiCodeGenTypeRoutingService;
import com.zmt.codemother.model.enums.CodeGenTypeEnum;
import lombok.extern.slf4j.Slf4j;
import org.springframework.stereotype.Service;

import java.util.List;
import java.util.Locale;

/**
 * 基于规则的代码生成类型路由。
 * <p>
 * 原来用 qwen-turbo 让模型分类，但该模型频繁返回 429（limit_requests），
 * 直接导致「创建应用」整体 500。B1 收敛为单模型后改为确定性规则：
 * 关键词命中优先级 多页面/Vue 应用 &gt; 多文件 &gt; 单页 HTML。
 * <p>
 * 需要更强判断力时由 B3 的 plan mode 让主模型先出计划，再决定生成粒度。
 */
@Slf4j
@Service
public class RuleBasedCodeGenTypeRoutingService implements AiCodeGenTypeRoutingService {

    /**
     * 命中即判为 Vue 工程（需要路由、组件拆分、前后端交互）
     */
    private static final List<String> VUE_PROJECT_KEYWORDS = List.of(
            "vue", "react", "管理系统", "后台", "仪表盘", "dashboard", "多页面", "多页面应用",
            "路由", "登录注册", "增删改查", "crud", "单页应用", "spa"
    );

    /**
     * 命中即判为多文件静态站点
     */
    private static final List<String> MULTI_FILE_KEYWORDS = List.of(
            "多文件", "多个文件", "拆分文件", "分开文件", "css 单独", "css单独", "独立样式表",
            "多页面静态", "多个页面", "public", "script.js"
    );

    @Override
    public CodeGenTypeEnum routeCodeGenType(String userPrompt) {
        String prompt = userPrompt == null ? "" : userPrompt.toLowerCase(Locale.ROOT);
        for (String keyword : VUE_PROJECT_KEYWORDS) {
            if (prompt.contains(keyword)) {
                log.info("路由命中 Vue 工程关键词 [{}]，使用 VUE_PROJECT", keyword);
                return CodeGenTypeEnum.VUE_PROJECT;
            }
        }
        for (String keyword : MULTI_FILE_KEYWORDS) {
            if (prompt.contains(keyword)) {
                log.info("路由命中多文件关键词 [{}]，使用 MULTI_FILE", keyword);
                return CodeGenTypeEnum.MULTI_FILE;
            }
        }
        return CodeGenTypeEnum.HTML;
    }
}
