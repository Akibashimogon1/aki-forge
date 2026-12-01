package com.akibashimogon.akiforge.langgraph4j;

import com.akibashimogon.akiforge.ai.AiCodeGeneratorService;
import com.akibashimogon.akiforge.ai.model.VueProjectCodeResult;
import com.akibashimogon.akiforge.constant.AppConstant;
import com.akibashimogon.akiforge.core.AiCodeGeneratorFacade;
import com.akibashimogon.akiforge.core.builder.VueProjectBuilder;
import com.akibashimogon.akiforge.core.parser.VueProjectCodeParser;
import com.akibashimogon.akiforge.core.saver.VueProjectCodeFileSaverTemplate;
import com.akibashimogon.akiforge.exception.BusinessException;
import com.akibashimogon.akiforge.langgraph4j.ai.CodeQualityCheckService;
import com.akibashimogon.akiforge.langgraph4j.model.QualityResult;
import com.akibashimogon.akiforge.langgraph4j.state.WorkflowContext;
import com.akibashimogon.akiforge.model.enums.CodeGenTypeEnum;
import com.akibashimogon.akiforge.utils.SpringContextUtil;
import org.bsc.langgraph4j.CompiledGraph;
import org.bsc.langgraph4j.NodeOutput;
import org.bsc.langgraph4j.prebuilt.MessagesState;
import org.junit.jupiter.api.AfterEach;
import org.junit.jupiter.api.BeforeEach;
import org.junit.jupiter.api.Test;
import org.springframework.context.ApplicationContext;
import reactor.core.publisher.Flux;

import java.io.File;
import java.io.IOException;
import java.nio.charset.StandardCharsets;
import java.nio.file.Files;
import java.nio.file.Path;
import java.util.ArrayList;
import java.util.Comparator;
import java.util.List;
import java.util.Map;
import java.util.concurrent.atomic.AtomicLong;
import java.util.stream.Stream;

import static org.junit.jupiter.api.Assertions.assertEquals;
import static org.junit.jupiter.api.Assertions.assertFalse;
import static org.junit.jupiter.api.Assertions.assertNull;
import static org.junit.jupiter.api.Assertions.assertThrows;
import static org.mockito.ArgumentMatchers.any;
import static org.mockito.ArgumentMatchers.anyBoolean;
import static org.mockito.ArgumentMatchers.anyLong;
import static org.mockito.ArgumentMatchers.anyString;
import static org.mockito.ArgumentMatchers.argThat;
import static org.mockito.Mockito.mock;
import static org.mockito.Mockito.verify;
import static org.mockito.Mockito.when;

class SelfHealingWorkflowTest {

    private static final String REPAIR_OUTPUT = """
            <FILE path="src/App.vue">
            <template><main>修复后的页面</main></template>
            </FILE>
            """;
    private static final AtomicLong APP_ID_SEQUENCE = new AtomicLong(System.currentTimeMillis() * 1_000L);

    private ApplicationContext testContext;
    private AiCodeGeneratorFacade codeGeneratorFacade;
    private AiCodeGeneratorService aiCodeGeneratorService;
    private CodeQualityCheckService codeQualityCheckService;
    private VueProjectBuilder vueProjectBuilder;
    private VueProjectCodeParser vueProjectCodeParser;
    private VueProjectCodeFileSaverTemplate vueProjectCodeFileSaver;
    private Long appId;
    private Path generatedDirectory;

    @BeforeEach
    void setUp() throws IOException {
        appId = APP_ID_SEQUENCE.incrementAndGet();
        generatedDirectory = Path.of(AppConstant.CODE_OUTPUT_ROOT_DIR, "vue_project_" + appId);
        Files.createDirectories(generatedDirectory.resolve("src"));
        Files.writeString(
                generatedDirectory.resolve("index.html"),
                "<html><body>初始页面</body></html>",
                StandardCharsets.UTF_8);
        Files.writeString(generatedDirectory.resolve("package.json"), "{\"scripts\":{\"build\":\"vite build\"}}");
        Files.writeString(generatedDirectory.resolve("package-lock.json"), "excluded-lock-content");
        Files.createDirectories(generatedDirectory.resolve("node_modules/example"));
        Files.writeString(generatedDirectory.resolve("node_modules/example/index.js"), "excluded-module-content");
        Files.createDirectories(generatedDirectory.resolve("dist"));
        Files.writeString(generatedDirectory.resolve("dist/old.js"), "excluded-dist-content");
        Files.writeString(generatedDirectory.resolve("src/App.vue"), "<template>初始源码</template>");

        testContext = mock(ApplicationContext.class);
        codeGeneratorFacade = mock(AiCodeGeneratorFacade.class);
        aiCodeGeneratorService = mock(AiCodeGeneratorService.class);
        codeQualityCheckService = mock(CodeQualityCheckService.class);
        vueProjectBuilder = mock(VueProjectBuilder.class);
        vueProjectCodeParser = mock(VueProjectCodeParser.class);
        vueProjectCodeFileSaver = mock(VueProjectCodeFileSaverTemplate.class);

        when(testContext.getBean(AiCodeGeneratorFacade.class)).thenReturn(codeGeneratorFacade);
        when(testContext.getBean("selfHealerCodeGeneratorService", AiCodeGeneratorService.class))
                .thenReturn(aiCodeGeneratorService);
        when(testContext.getBean(CodeQualityCheckService.class)).thenReturn(codeQualityCheckService);
        when(testContext.getBean(VueProjectBuilder.class)).thenReturn(vueProjectBuilder);
        when(testContext.getBean(VueProjectCodeParser.class)).thenReturn(vueProjectCodeParser);
        when(testContext.getBean(VueProjectCodeFileSaverTemplate.class)).thenReturn(vueProjectCodeFileSaver);

        when(codeGeneratorFacade.generateAndSaveCodeStream(
                anyString(), any(CodeGenTypeEnum.class), anyLong(), anyBoolean()))
                .thenAnswer(invocation -> {
                    Path generatedDir = Path.of(
                            AppConstant.CODE_OUTPUT_ROOT_DIR,
                            "vue_project_" + invocation.getArgument(2));
                    Files.createDirectories(generatedDir);
                    Files.writeString(
                            generatedDir.resolve("index.html"),
                            "<html><body>初始页面</body></html>",
                            StandardCharsets.UTF_8);
                    return Flux.just("mock-code");
                });
        when(codeQualityCheckService.checkCodeQuality(anyString()))
                .thenReturn(QualityResult.builder()
                        .isValid(true)
                        .errors(List.of())
                        .suggestions(List.of())
                        .build());
        when(aiCodeGeneratorService.generateVueProjectCodeStream(anyString()))
                .thenReturn(Flux.just(REPAIR_OUTPUT));

        VueProjectCodeResult parsedResult = new VueProjectCodeResult();
        VueProjectCodeResult.VueProjectFile repairedFile = new VueProjectCodeResult.VueProjectFile();
        repairedFile.setPath("src/App.vue");
        repairedFile.setContent("<template><main>修复后的页面</main></template>");
        parsedResult.setFiles(List.of(repairedFile));
        when(vueProjectCodeParser.parseCode(anyString())).thenReturn(parsedResult);
        when(vueProjectCodeFileSaver.saveCode(any(VueProjectCodeResult.class), anyLong()))
                .thenReturn(generatedDirectory.toFile());

        new SpringContextUtil().setApplicationContext(testContext);
    }

    @AfterEach
    void tearDown() throws IOException {
        new SpringContextUtil().setApplicationContext(null);
        if (Files.exists(generatedDirectory)) {
            try (Stream<Path> paths = Files.walk(generatedDirectory)) {
                for (Path path : paths.sorted(Comparator.reverseOrder()).toList()) {
                    Files.deleteIfExists(path);
                }
            }
        }
    }

    @Test
    void repairsBuildOnceAndThenBuildsSuccessfully() {
        when(vueProjectBuilder.buildProjectWithLog(anyString()))
                .thenReturn(
                        new VueProjectBuilder.BuildOutcome(false, "首次构建失败: 缺少模块"),
                        new VueProjectBuilder.BuildOutcome(true, "构建成功"));

        List<String> nodeSequence = new ArrayList<>();
        WorkflowContext finalContext = executeWorkflow(nodeSequence);

        assertEquals(List.of(
                "prompt_enhancer",
                "router",
                "code_generator",
                "code_quality_check",
                "project_builder",
                "self_healer",
                "project_builder"), nodeSequence);
        assertFalse(finalContext.isBuildFailed());
        assertEquals(1, finalContext.getHealCount());
        assertNull(finalContext.getBuildErrorLog());
        verify(aiCodeGeneratorService).generateVueProjectCodeStream(argThat(prompt ->
                prompt.contains("创建测试项目")
                        && prompt.contains("首次构建失败: 缺少模块")
                        && prompt.contains("初始源码")
                        && !prompt.contains("excluded-lock-content")
                        && !prompt.contains("excluded-module-content")
                        && !prompt.contains("excluded-dist-content")));
        verify(vueProjectBuilder, org.mockito.Mockito.times(2)).buildProjectWithLog(anyString());
    }

    @Test
    void throwsAfterOneRepairWhenBuildStillFails() {
        when(vueProjectBuilder.buildProjectWithLog(anyString()))
                .thenReturn(
                        new VueProjectBuilder.BuildOutcome(false, "首次构建失败"),
                        new VueProjectBuilder.BuildOutcome(false, "修复后仍然失败"));

        List<String> nodeSequence = new ArrayList<>();
        BusinessException exception = assertThrows(
                BusinessException.class, () -> executeWorkflow(nodeSequence));

        assertEquals("构建失败且自动修复未解决", exception.getMessage());
        assertEquals(List.of(
                "prompt_enhancer",
                "router",
                "code_generator",
                "code_quality_check",
                "project_builder",
                "self_healer"), nodeSequence);
        verify(aiCodeGeneratorService).generateVueProjectCodeStream(anyString());
        verify(vueProjectBuilder, org.mockito.Mockito.times(2)).buildProjectWithLog(anyString());
    }

    private WorkflowContext executeWorkflow(List<String> nodeSequence) {
        WorkflowContext initialContext = WorkflowContext.builder()
                .originalPrompt("创建测试项目")
                .currentStep("初始化")
                .appId(appId)
                .userId(1L)
                .generationType(CodeGenTypeEnum.VUE_PROJECT)
                .generatedCodeDir(generatedDirectory.toString())
                .build();
        CompiledGraph<MessagesState<String>> workflow = new CodeGenWorkflow().createWorkflow();
        WorkflowContext finalContext = null;
        try {
            for (NodeOutput<MessagesState<String>> step : workflow.stream(
                    Map.of(WorkflowContext.WORKFLOW_CONTEXT_KEY, initialContext))) {
                String nodeName = step.node();
                if (!"__START__".equals(nodeName) && !"__END__".equals(nodeName)) {
                    nodeSequence.add(nodeName);
                }
                finalContext = WorkflowContext.getContext(step.state());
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
        return finalContext;
    }
}
