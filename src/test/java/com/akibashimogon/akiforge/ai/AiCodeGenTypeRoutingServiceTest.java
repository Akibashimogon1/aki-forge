package com.akibashimogon.akiforge.ai;

import com.akibashimogon.akiforge.model.enums.CodeGenTypeEnum;
import org.junit.jupiter.api.Test;

import static org.junit.jupiter.api.Assertions.assertEquals;

class AiCodeGenTypeRoutingServiceTest {

    private final AiCodeGenTypeRoutingService routingService = new RuleBasedCodeGenTypeRoutingService();

    @Test
    void routesVueProjectBeforeMultiFile() {
        assertEquals(CodeGenTypeEnum.VUE_PROJECT,
                routingService.routeCodeGenType("做一个商城系统，要求拆分成多个文件"));
    }

    @Test
    void routesMultiFileWhenNoVueKeywordMatches() {
        assertEquals(CodeGenTypeEnum.MULTI_FILE,
                routingService.routeCodeGenType("做一个个人主页，包含多个 HTML 文件"));
    }

    @Test
    void defaultsToHtmlWhenNoKeywordMatches() {
        assertEquals(CodeGenTypeEnum.HTML,
                routingService.routeCodeGenType("做一个简单的个人介绍页面"));
    }

    @Test
    void routesOrderQueryPageToHtml() {
        assertEquals(CodeGenTypeEnum.HTML,
                routingService.routeCodeGenType("帮我做个订单查询页，能校验订单号并分页浏览结果"));
    }

    @Test
    void routesUserManagementAdminToVueProject() {
        assertEquals(CodeGenTypeEnum.VUE_PROJECT,
                routingService.routeCodeGenType("做个用户管理后台，带侧边栏和权限控制"));
    }
}