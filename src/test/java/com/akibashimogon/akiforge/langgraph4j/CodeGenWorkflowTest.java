package com.akibashimogon.akiforge.langgraph4j;

import com.akibashimogon.akiforge.core.AiCodeGeneratorFacade;
import com.akibashimogon.akiforge.langgraph4j.node.CodeGeneratorNode;
import com.akibashimogon.akiforge.langgraph4j.state.WorkflowContext;
import com.akibashimogon.akiforge.model.enums.CodeGenTypeEnum;
import com.akibashimogon.akiforge.utils.SpringContextUtil;
import org.bsc.langgraph4j.CompiledGraph;
import org.bsc.langgraph4j.NodeOutput;
import org.bsc.langgraph4j.prebuilt.MessagesState;
import org.bsc.langgraph4j.prebuilt.MessagesStateGraph;
import org.junit.jupiter.api.AfterAll;
import org.junit.jupiter.api.BeforeAll;
import org.junit.jupiter.api.Assertions;
import org.junit.jupiter.api.Test;
import org.springframework.context.ApplicationContext;
import reactor.core.publisher.Flux;

import java.util.Map;

import static org.mockito.ArgumentMatchers.any;
import static org.mockito.ArgumentMatchers.anyString;
import static org.mockito.ArgumentMatchers.eq;
import static org.mockito.Mockito.mock;
import static org.mockito.Mockito.when;
import static org.bsc.langgraph4j.StateGraph.END;
import static org.bsc.langgraph4j.StateGraph.START;

class CodeGenWorkflowTest {

    private static ApplicationContext testContext;

    private static AiCodeGeneratorFacade aiCodeGeneratorFacade;

    @BeforeAll
    static void setUp() {
        testContext = mock(ApplicationContext.class);
        aiCodeGeneratorFacade = mock(AiCodeGeneratorFacade.class);
        when(aiCodeGeneratorFacade.generateAndSaveCodeStream(
                anyString(), any(CodeGenTypeEnum.class), eq(1L))).thenReturn(Flux.empty());
        when(testContext.getBean(AiCodeGeneratorFacade.class)).thenReturn(aiCodeGeneratorFacade);
        new SpringContextUtil().setApplicationContext(testContext);
    }

    @AfterAll
    static void tearDown() {
        new SpringContextUtil().setApplicationContext(null);
    }

    @Test
    void testTechBlogWorkflow() throws Exception {
        WorkflowContext result = runCodeGeneratorNode(
                "创建一个技术博客网站，需要展示编程教程和系统架构",
                CodeGenTypeEnum.HTML);
        Assertions.assertNotNull(result);
        System.out.println("生成类型: " + result.getGenerationType());
        System.out.println("生成的代码目录: " + result.getGeneratedCodeDir());
        System.out.println("构建结果目录: " + result.getBuildResultDir());
    }

    @Test
    void testCorporateWorkflow() throws Exception {
        WorkflowContext result = runCodeGeneratorNode(
                "创建企业官网，展示公司形象和业务介绍",
                CodeGenTypeEnum.HTML);
        Assertions.assertNotNull(result);
        System.out.println("生成类型: " + result.getGenerationType());
        System.out.println("生成的代码目录: " + result.getGeneratedCodeDir());
        System.out.println("构建结果目录: " + result.getBuildResultDir());
    }

    @Test
    void testVueProjectWorkflow() throws Exception {
        WorkflowContext result = runCodeGeneratorNode(
                "创建一个Vue前端项目，包含用户管理和数据展示功能",
                CodeGenTypeEnum.VUE_PROJECT);
        Assertions.assertNotNull(result);
        System.out.println("生成类型: " + result.getGenerationType());
        System.out.println("生成的代码目录: " + result.getGeneratedCodeDir());
        System.out.println("构建结果目录: " + result.getBuildResultDir());
    }

    @Test
    void testSimpleHtmlWorkflow() throws Exception {
        WorkflowContext result = runCodeGeneratorNode(
                "创建一个简单的个人主页",
                CodeGenTypeEnum.HTML);
        Assertions.assertNotNull(result);
        System.out.println("生成类型: " + result.getGenerationType());
        System.out.println("生成的代码目录: " + result.getGeneratedCodeDir());
        System.out.println("构建结果目录: " + result.getBuildResultDir());
    }

    private WorkflowContext runCodeGeneratorNode(String prompt, CodeGenTypeEnum generationType) throws Exception {
        WorkflowContext initialContext = WorkflowContext.builder()
                .originalPrompt(prompt)
                .enhancedPrompt(prompt)
                .currentStep("初始化")
                .appId(1L)
                .userId(1L)
                .generationType(generationType)
                .build();
        CompiledGraph<MessagesState<String>> workflow = new MessagesStateGraph<String>()
                .addNode("code_generator", CodeGeneratorNode.create())
                .addEdge(START, "code_generator")
                .addEdge("code_generator", END)
                .compile();
        WorkflowContext result = null;
        for (NodeOutput<MessagesState<String>> step : workflow.stream(
                Map.of(WorkflowContext.WORKFLOW_CONTEXT_KEY, initialContext))) {
            WorkflowContext stepContext = WorkflowContext.getContext(step.state());
            if (stepContext != null) {
                result = stepContext;
            }
        }
        return result;
    }
}