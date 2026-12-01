package com.akibashimogon.akiforge.langgraph4j;

import com.akibashimogon.akiforge.constant.AppConstant;
import com.akibashimogon.akiforge.core.AiCodeGeneratorFacade;
import com.akibashimogon.akiforge.core.builder.VueProjectBuilder;
import com.akibashimogon.akiforge.exception.BusinessException;
import com.akibashimogon.akiforge.langgraph4j.ai.CodeQualityCheckService;
import com.akibashimogon.akiforge.langgraph4j.model.QualityResult;
import com.akibashimogon.akiforge.langgraph4j.state.WorkflowContext;
import com.akibashimogon.akiforge.model.enums.CodeGenTypeEnum;
import com.akibashimogon.akiforge.utils.SpringContextUtil;
import org.bsc.langgraph4j.CompiledGraph;
import org.bsc.langgraph4j.NodeOutput;
import org.bsc.langgraph4j.prebuilt.MessagesState;
import org.junit.jupiter.api.AfterAll;
import org.junit.jupiter.api.AfterEach;
import org.junit.jupiter.api.BeforeAll;
import org.junit.jupiter.api.BeforeEach;
import org.junit.jupiter.api.Test;
import org.springframework.context.ApplicationContext;
import reactor.core.publisher.Flux;

import java.io.IOException;
import java.nio.charset.StandardCharsets;
import java.nio.file.Files;
import java.nio.file.Path;
import java.util.ArrayList;
import java.util.Comparator;
import java.util.List;
import java.util.Map;
import java.util.Set;
import java.util.concurrent.ConcurrentHashMap;
import java.util.concurrent.atomic.AtomicBoolean;
import java.util.concurrent.atomic.AtomicInteger;
import java.util.concurrent.atomic.AtomicLong;
import java.util.stream.Stream;

import static org.bsc.langgraph4j.StateGraph.END;
import static org.bsc.langgraph4j.StateGraph.START;
import static org.junit.jupiter.api.Assertions.assertEquals;
import static org.junit.jupiter.api.Assertions.assertFalse;
import static org.junit.jupiter.api.Assertions.assertNotNull;
import static org.junit.jupiter.api.Assertions.assertThrows;
import static org.junit.jupiter.api.Assertions.assertTrue;
import static org.mockito.ArgumentMatchers.any;
import static org.mockito.ArgumentMatchers.anyBoolean;
import static org.mockito.ArgumentMatchers.anyLong;
import static org.mockito.ArgumentMatchers.anyString;
import static org.mockito.Mockito.mock;
import static org.mockito.Mockito.verify;
import static org.mockito.Mockito.when;

class CodeGenWorkflowTest {

    private static final String VALID_HTML = """
            <!doctype html>
            <html>
            <head><title>测试页面</title></head>
            <body>
            <main>
            <h1>工作流测试页面</h1>
            <p>这是用于验证完整代码生成工作流的本地测试页面，不会调用远程模型。</p>
            <p>内容超过质量检查要求的最小长度，并包含正确的 HTML、body 开始和闭合标签。</p>
            <p>周一至周五营业时间为上午九点至下午六点，周末营业时间为上午十点至晚上八点。</p>
            </main>
            </body>
            </html>
            """;

    private static final AtomicInteger QUALITY_CHECK_CALLS = new AtomicInteger();
    private static final AtomicInteger FAILURES_BEFORE_PASS = new AtomicInteger();
    private static final AtomicBoolean ALWAYS_FAIL = new AtomicBoolean();
    private static final AtomicLong APP_ID_SEQUENCE = new AtomicLong(System.currentTimeMillis() * 1_000L);
    private static final Set<Path> GENERATED_DIRECTORIES = ConcurrentHashMap.newKeySet();

    private static ApplicationContext testContext;
    private static AiCodeGeneratorFacade aiCodeGeneratorFacade;
    private static CodeQualityCheckService codeQualityCheckService;
    private static VueProjectBuilder vueProjectBuilder;

    private Long appId;

    @BeforeAll
    static void setUp() {
        testContext = mock(ApplicationContext.class);
        aiCodeGeneratorFacade = mock(AiCodeGeneratorFacade.class);
        codeQualityCheckService = mock(CodeQualityCheckService.class);
        vueProjectBuilder = mock(VueProjectBuilder.class);

        when(testContext.getBean(AiCodeGeneratorFacade.class)).thenReturn(aiCodeGeneratorFacade);
        when(testContext.getBean(CodeQualityCheckService.class)).thenReturn(codeQualityCheckService);
        when(testContext.getBean(VueProjectBuilder.class)).thenReturn(vueProjectBuilder);

        when(aiCodeGeneratorFacade.generateAndSaveCodeStream(
                anyString(), any(CodeGenTypeEnum.class), anyLong(), anyBoolean()))
                .thenAnswer(invocation -> {
                    CodeGenTypeEnum type = invocation.getArgument(1);
                    Long generationAppId = invocation.getArgument(2);
                    Path generatedDirectory = Path.of(
                            AppConstant.CODE_OUTPUT_ROOT_DIR,
                            type.getValue() + "_" + generationAppId);
                    if (Files.exists(generatedDirectory) && !GENERATED_DIRECTORIES.contains(generatedDirectory)) {
                        throw new IllegalStateException("测试输出目录已存在: " + generatedDirectory);
                    }
                    Files.createDirectories(generatedDirectory);
                    GENERATED_DIRECTORIES.add(generatedDirectory);
                    Files.writeString(
                            generatedDirectory.resolve("index.html"),
                            VALID_HTML,
                            StandardCharsets.UTF_8);
                    return Flux.just("mock-code");
                });

        when(codeQualityCheckService.checkCodeQuality(anyString()))
                .thenAnswer(invocation -> {
                    int callNumber = QUALITY_CHECK_CALLS.incrementAndGet();
                    boolean valid = !ALWAYS_FAIL.get() && callNumber > FAILURES_BEFORE_PASS.get();
                    return QualityResult.builder()
                            .isValid(valid)
                            .errors(valid ? List.of() : List.of("测试质检失败"))
                            .suggestions(valid ? List.of() : List.of("请重试"))
                            .build();
                });
        when(vueProjectBuilder.buildProjectWithLog(anyString()))
                .thenReturn(new VueProjectBuilder.BuildOutcome(true, "mock build log"));

        new SpringContextUtil().setApplicationContext(testContext);
    }

    @AfterAll
    static void tearDown() {
        new SpringContextUtil().setApplicationContext(null);
    }

    @BeforeEach
    void resetQualityCheck() {
        QUALITY_CHECK_CALLS.set(0);
        FAILURES_BEFORE_PASS.set(0);
        ALWAYS_FAIL.set(false);
        appId = APP_ID_SEQUENCE.incrementAndGet();
    }

    @AfterEach
    void removeGeneratedDirectories() throws IOException {
        for (Path directory : GENERATED_DIRECTORIES) {
            if (Files.exists(directory)) {
                try (Stream<Path> paths = Files.walk(directory)) {
                    for (Path path : paths.sorted(Comparator.reverseOrder()).toList()) {
                        Files.deleteIfExists(path);
                    }
                }
            }
        }
        GENERATED_DIRECTORIES.clear();
    }

    @Test
    void testHtmlQualityPass() throws Exception {
        WorkflowRun run = runWorkflow(CodeGenTypeEnum.HTML);

        assertEquals(List.of("prompt_enhancer", "router", "code_generator", "code_quality_check"),
                run.businessNodeNames());
        assertTrue(run.finalContext().getQualityResult().getIsValid());
    }

    @Test
    void testQualityFailThenRetryPass() throws Exception {
        FAILURES_BEFORE_PASS.set(1);

        WorkflowRun run = runWorkflow(CodeGenTypeEnum.HTML);

        assertEquals(2, countNode(run.businessNodeNames(), "code_generator"));
        assertTrue(run.finalContext().getQualityResult().getIsValid());
        assertEquals(1, run.finalContext().getRetryCount());
    }

    @Test
    void testQualityFailReachesCap() throws Exception {
        ALWAYS_FAIL.set(true);

        WorkflowContext initialContext = WorkflowContext.builder()
                .originalPrompt("创建一个测试网站")
                .currentStep("初始化")
                .appId(appId)
                .userId(1L)
                .generationType(CodeGenTypeEnum.HTML)
                .build();
        CompiledGraph<MessagesState<String>> workflow = new CodeGenWorkflow().createWorkflow();
        List<String> nodeNames = new ArrayList<>();

        assertThrows(BusinessException.class,
                () -> streamWorkflowAndUnwrapBusinessException(workflow, initialContext, nodeNames));

        List<String> businessNodeNames = nodeNames.stream()
                .filter(nodeName -> !nodeName.equals("__START__") && !nodeName.equals("__END__"))
                .toList();
        assertEquals(2, countNode(businessNodeNames, "code_generator"));
        assertFalse(businessNodeNames.contains("project_builder"));
    }

    private void streamWorkflowAndUnwrapBusinessException(
            CompiledGraph<MessagesState<String>> workflow,
            WorkflowContext initialContext,
            List<String> nodeNames) throws BusinessException {
        try {
            for (NodeOutput<MessagesState<String>> step : workflow.stream(
                    Map.of(WorkflowContext.WORKFLOW_CONTEXT_KEY, initialContext))) {
                nodeNames.add(step.node());
            }
        } catch (RuntimeException e) {
            Throwable cause = e;
            while (cause != null) {
                if (cause instanceof BusinessException businessException) {
                    throw businessException;
                }
                cause = cause.getCause();
            }
            throw e;
        }
    }

    @Test
    void testVueQualityPassGoesToBuilder() throws Exception {
        WorkflowRun run = runWorkflow(CodeGenTypeEnum.VUE_PROJECT);

        assertTrue(run.businessNodeNames().contains("project_builder"));
        assertTrue(run.finalContext().getBuildResultDir().endsWith("dist"));
        verify(vueProjectBuilder).buildProjectWithLog(anyString());
    }

    private WorkflowRun runWorkflow(CodeGenTypeEnum generationType) throws Exception {
        WorkflowContext initialContext = WorkflowContext.builder()
                .originalPrompt("创建一个测试网站")
                .currentStep("初始化")
                .appId(appId)
                .userId(1L)
                .generationType(generationType)
                .build();
        CompiledGraph<MessagesState<String>> workflow = new CodeGenWorkflow().createWorkflow();
        List<String> nodeNames = new ArrayList<>();
        WorkflowContext finalContext = null;
        for (NodeOutput<MessagesState<String>> step : workflow.stream(
                Map.of(WorkflowContext.WORKFLOW_CONTEXT_KEY, initialContext))) {
            nodeNames.add(step.node());
            finalContext = WorkflowContext.getContext(step.state());
        }
        assertNotNull(finalContext);
        List<String> businessNodeNames = nodeNames.stream()
                .filter(nodeName -> !nodeName.equals("__START__") && !nodeName.equals("__END__"))
                .toList();
        return new WorkflowRun(businessNodeNames, finalContext);
    }

    private long countNode(List<String> nodeNames, String nodeName) {
        return nodeNames.stream().filter(nodeName::equals).count();
    }

    private record WorkflowRun(List<String> businessNodeNames, WorkflowContext finalContext) {
    }
}
