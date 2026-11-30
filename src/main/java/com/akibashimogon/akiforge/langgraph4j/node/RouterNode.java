package com.akibashimogon.akiforge.langgraph4j.node;

import com.akibashimogon.akiforge.ai.AiCodeGenTypeRoutingService;
import com.akibashimogon.akiforge.langgraph4j.state.WorkflowContext;
import com.akibashimogon.akiforge.model.enums.CodeGenTypeEnum;
import com.akibashimogon.akiforge.utils.SpringContextUtil;
import lombok.extern.slf4j.Slf4j;
import org.bsc.langgraph4j.action.AsyncNodeAction;
import org.bsc.langgraph4j.prebuilt.MessagesState;

import static org.bsc.langgraph4j.action.AsyncNodeAction.node_async;

/**
 * 智能路由工作节点
 */
@Slf4j
public class RouterNode {

    public static AsyncNodeAction<MessagesState<String>> create() {
        return node_async(state -> {
            WorkflowContext context = WorkflowContext.getContext(state);
            log.info("执行节点: 智能路由");

            CodeGenTypeEnum generationType = context.getGenerationType();
            if (generationType != null) {
                log.info("代码生成类型已预置，跳过 AI 路由: {} ({})", generationType.getValue(), generationType.getText());
            } else {
                try {
                    // 获取AI路由服务
                    AiCodeGenTypeRoutingService routingService = SpringContextUtil.getBean(AiCodeGenTypeRoutingService.class);
                    // 根据原始提示词进行智能路由
                    generationType = routingService.routeCodeGenType(context.getOriginalPrompt());
                    log.info("AI智能路由完成，选择类型: {} ({})", generationType.getValue(), generationType.getText());
                } catch (Exception e) {
                    log.error("AI智能路由失败，使用默认HTML类型: {}", e.getMessage());
                    generationType = CodeGenTypeEnum.HTML;
                }
            }

            // 更新状态
            context.setCurrentStep("智能路由");
            context.setGenerationType(generationType);
            return WorkflowContext.saveContext(context);
        });
    }
}