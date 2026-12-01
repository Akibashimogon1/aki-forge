package com.akibashimogon.akiforge.eval;

import com.akibashimogon.akiforge.langgraph4j.CodeGenWorkflow;
import org.springframework.context.annotation.Bean;
import org.springframework.context.annotation.Configuration;

@Configuration
public class EvalConfig {

    @Bean
    public static CodeGenWorkflow evalCodeGenWorkflow() {
        return new CodeGenWorkflow();
    }
}
