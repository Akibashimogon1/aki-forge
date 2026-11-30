package com.akibashimogon.akiforge.langgraph4j.ai;

import org.springframework.context.annotation.Bean;
import org.springframework.context.annotation.Configuration;

/**
 * 代码质量检查服务工厂
 */
@Configuration
public class CodeQualityCheckServiceFactory {

    /**
     * 创建代码质量检查 AI 服务
     */
    @Bean
    public CodeQualityCheckService createCodeQualityCheckService() {
        return new RuleBasedCodeQualityCheckService();
    }
}