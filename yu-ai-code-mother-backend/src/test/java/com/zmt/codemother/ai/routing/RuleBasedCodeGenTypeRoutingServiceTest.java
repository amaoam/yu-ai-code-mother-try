package com.zmt.codemother.ai.routing;

import com.zmt.codemother.model.enums.CodeGenTypeEnum;
import org.junit.jupiter.api.Test;

import static org.junit.jupiter.api.Assertions.assertEquals;

/**
 * 规则路由单测：不依赖 Spring、不调模型，保证「创建应用」不会因模型限流失败。
 */
class RuleBasedCodeGenTypeRoutingServiceTest {

    private final RuleBasedCodeGenTypeRoutingService service = new RuleBasedCodeGenTypeRoutingService();

    @Test
    void plainPageRoutesToHtml() {
        assertEquals(CodeGenTypeEnum.HTML, service.routeCodeGenType("做一个简单的个人介绍页面"));
    }

    @Test
    void businessSystemRoutesToVueProject() {
        assertEquals(CodeGenTypeEnum.VUE_PROJECT,
                service.routeCodeGenType("做一个电商管理系统，包含用户管理、商品管理、订单管理，需要路由和状态管理"));
    }

    @Test
    void multiFileKeywordsRouteToMultiFile() {
        assertEquals(CodeGenTypeEnum.MULTI_FILE, service.routeCodeGenType("做一个公司官网，把 CSS 单独拆成文件"));
    }

    @Test
    void vueKeywordBeatsMultiFileKeyword() {
        assertEquals(CodeGenTypeEnum.VUE_PROJECT, service.routeCodeGenType("用 Vue 做多文件的项目"));
    }

    @Test
    void nullPromptFallsBackToHtml() {
        assertEquals(CodeGenTypeEnum.HTML, service.routeCodeGenType(null));
    }
}
