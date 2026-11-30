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
}