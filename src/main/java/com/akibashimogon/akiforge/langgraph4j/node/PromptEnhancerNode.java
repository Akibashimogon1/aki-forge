package com.akibashimogon.akiforge.langgraph4j.node;

import com.akibashimogon.akiforge.langgraph4j.state.WorkflowContext;
import lombok.extern.slf4j.Slf4j;
import org.bsc.langgraph4j.action.AsyncNodeAction;
import org.bsc.langgraph4j.prebuilt.MessagesState;

import static org.bsc.langgraph4j.action.AsyncNodeAction.node_async;

/**
 * 提示词增强工作节点
 */
@Slf4j
public class PromptEnhancerNode {

    public static AsyncNodeAction<MessagesState<String>> create() {
        return node_async(state -> {
            WorkflowContext context = WorkflowContext.getContext(state);
            log.info("执行节点: 提示词增强");
            String originalPrompt = context.getOriginalPrompt();
            String enhancedPrompt = originalPrompt + "\n\n" +
                    "生成的网站必须使用纯 CSS 渐变、几何图形或 emoji 作为视觉元素，禁止引用任何外部图片 URL（不要写 https://images.unsplash.com、pexels、undraw 之类的地址），所有图片位一律用 CSS 绘制的色块、渐变或内联 SVG 占位。";
            // 更新状态
            context.setCurrentStep("提示词增强");
            context.setEnhancedPrompt(enhancedPrompt);
            log.info("提示词增强完成，增强后长度: {} 字符", enhancedPrompt.length());
            return WorkflowContext.saveContext(context);
        });
    }
}