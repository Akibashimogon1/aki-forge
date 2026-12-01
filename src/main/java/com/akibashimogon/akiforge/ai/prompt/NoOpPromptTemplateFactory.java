package com.akibashimogon.akiforge.ai.prompt;

import dev.langchain4j.spi.prompt.PromptTemplateFactory;

/**
 * 不做模板插值的 PromptTemplateFactory。
 * <p>
 * 生成类 prompt 的内容是用户需求或模型产出的源码，源码里的 {{ }} 是 Vue 插值语法。
 * 若交给默认的 Mustache 实现，会被当成模板变量并抛出
 * "Value for the variable 'xxx' is missing"，导致自愈 prompt 只要包含 Vue 模板就发不出去。
 * 这里改为原样返回，prompt 内容不再被二次解释。
 * <p>
 * 注册方式见 META-INF/services/dev.langchain4j.spi.prompt.PromptTemplateFactory。
 * 本项目没有依赖 {{变量}} 注入的 prompt，因此全局替换是安全的。
 */
public class NoOpPromptTemplateFactory implements PromptTemplateFactory {

    @Override
    public Template create(Input input) {
        String template = input.getTemplate();
        return variables -> template;
    }
}
