package com.akibashimogon.akiforge.core;

import com.akibashimogon.akiforge.ai.AiCodeGeneratorService;
import com.akibashimogon.akiforge.ai.AiCodeGeneratorServiceFactory;
import com.akibashimogon.akiforge.ai.model.HtmlCodeResult;
import com.akibashimogon.akiforge.ai.model.MultiFileCodeResult;
import com.akibashimogon.akiforge.constant.AppConstant;
import com.akibashimogon.akiforge.core.builder.VueProjectBuilder;
import com.akibashimogon.akiforge.core.parser.CodeParserExecutor;
import com.akibashimogon.akiforge.core.project.ProjectFileCleaner;
import com.akibashimogon.akiforge.core.project.ProjectSnapshot;
import com.akibashimogon.akiforge.core.saver.CodeFileSaverExecutor;
import com.akibashimogon.akiforge.exception.BusinessException;
import com.akibashimogon.akiforge.exception.ErrorCode;
import com.akibashimogon.akiforge.model.enums.CodeGenTypeEnum;
import com.akibashimogon.akiforge.utils.SpringContextUtil;
import jakarta.annotation.Resource;
import lombok.extern.slf4j.Slf4j;
import org.springframework.stereotype.Service;
import reactor.core.publisher.Flux;

import java.io.File;
import java.util.List;

/**
 * AI 代码生成门面类，组合代码生成和保存功能
 */
@Service
@Slf4j
public class AiCodeGeneratorFacade {

    @Resource
    private AiCodeGeneratorServiceFactory aiCodeGeneratorServiceFactory;

    @Resource
    private VueProjectBuilder vueProjectBuilder;

    /**
     * 统一入口：根据类型生成并保存代码
     *
     * @param userMessage     用户提示词
     * @param codeGenTypeEnum 生成类型
     * @param appId           应用 ID
     * @return 保存的目录
     */
    public File generateAndSaveCode(String userMessage, CodeGenTypeEnum codeGenTypeEnum, Long appId) {
        if (codeGenTypeEnum == null) {
            throw new BusinessException(ErrorCode.PARAMS_ERROR, "生成类型不能为空");
        }
        // 根据 appId 获取相应的 AI 服务实例
        AiCodeGeneratorService aiCodeGeneratorService = aiCodeGeneratorServiceFactory.getAiCodeGeneratorService(appId, codeGenTypeEnum);
        return switch (codeGenTypeEnum) {
            case HTML -> {
                HtmlCodeResult result = aiCodeGeneratorService.generateHtmlCode(userMessage);
                yield CodeFileSaverExecutor.executeSaver(result, CodeGenTypeEnum.HTML, appId);
            }
            case MULTI_FILE -> {
                MultiFileCodeResult result = aiCodeGeneratorService.generateMultiFileCode(userMessage);
                yield CodeFileSaverExecutor.executeSaver(result, CodeGenTypeEnum.MULTI_FILE, appId);
            }
            default -> {
                String errorMessage = "不支持的生成类型：" + codeGenTypeEnum.getValue();
                throw new BusinessException(ErrorCode.SYSTEM_ERROR, errorMessage);
            }
        };
    }

    /**
     * 统一入口：根据类型生成并保存代码（流式，全量生成）
     *
     * @param userMessage     用户提示词
     * @param codeGenTypeEnum 生成类型
     * @param appId           应用 ID
     * @return 流式响应
     */
    public Flux<String> generateAndSaveCodeStream(String userMessage, CodeGenTypeEnum codeGenTypeEnum, Long appId) {
        return generateAndSaveCodeStream(userMessage, codeGenTypeEnum, appId, false);
    }

    /**
     * 统一入口：根据类型生成并保存代码（流式）
     *
     * @param userMessage     用户提示词
     * @param codeGenTypeEnum 生成类型
     * @param appId           应用 ID
     * @param incremental     是否在已有项目上做增量修改（仅 Vue 工程模式生效）
     * @return 流式响应
     */
    public Flux<String> generateAndSaveCodeStream(String userMessage, CodeGenTypeEnum codeGenTypeEnum, Long appId,
                                                  boolean incremental) {
        if (codeGenTypeEnum == null) {
            throw new BusinessException(ErrorCode.PARAMS_ERROR, "生成类型不能为空");
        }
        boolean useIncremental = incremental && codeGenTypeEnum == CodeGenTypeEnum.VUE_PROJECT;
        // 增量模式使用不带输入护轨的实例：prompt 里带整个项目源码，会远超护轨长度限制
        AiCodeGeneratorService aiCodeGeneratorService = useIncremental
                ? SpringContextUtil.getBean("incrementalCodeGeneratorService", AiCodeGeneratorService.class)
                : aiCodeGeneratorServiceFactory.getAiCodeGeneratorService(appId, codeGenTypeEnum);
        return switch (codeGenTypeEnum) {
            case HTML -> {
                Flux<String> codeStream = aiCodeGeneratorService.generateHtmlCodeStream(userMessage);
                yield processCodeStream(codeStream, CodeGenTypeEnum.HTML, appId, false);
            }
            case MULTI_FILE -> {
                Flux<String> codeStream = aiCodeGeneratorService.generateMultiFileCodeStream(userMessage);
                yield processCodeStream(codeStream, CodeGenTypeEnum.MULTI_FILE, appId, false);
            }
            case VUE_PROJECT -> {
                Flux<String> codeStream = useIncremental
                        ? aiCodeGeneratorService.generateVueProjectCodeStreamIncremental(userMessage)
                        : aiCodeGeneratorService.generateVueProjectCodeStream(userMessage);
                yield processCodeStream(codeStream, CodeGenTypeEnum.VUE_PROJECT, appId, useIncremental);
            }
            default -> {
                String errorMessage = "不支持的生成类型：" + codeGenTypeEnum.getValue();
                throw new BusinessException(ErrorCode.SYSTEM_ERROR, errorMessage);
            }
        };
    }

    /**
     * 通用流式代码处理方法
     *
     * @param codeStream  代码流
     * @param codeGenType 代码生成类型
     * @param appId       应用 ID
     * @param incremental 是否为增量修改
     * @return 流式响应
     */
    private Flux<String> processCodeStream(Flux<String> codeStream, CodeGenTypeEnum codeGenType, Long appId,
                                           boolean incremental) {
        // 字符串拼接器，用于当流式返回所有的代码之后，再保存代码
        StringBuilder codeBuilder = new StringBuilder();
        return codeStream.doOnNext(chunk -> {
            // 实时收集代码片段
            codeBuilder.append(chunk);
        }).doOnComplete(() -> {
            String completeCode = codeBuilder.toString();
            if (codeGenType == CodeGenTypeEnum.VUE_PROJECT) {
                saveVueProject(completeCode, appId, incremental);
                return;
            }
            try {
                Object parsedResult = CodeParserExecutor.executeParser(completeCode, codeGenType);
                File saveDir = CodeFileSaverExecutor.executeSaver(parsedResult, codeGenType, appId);
                log.info("保存成功，目录为：{}", saveDir.getAbsolutePath());
            } catch (Exception e) {
                log.error("保存失败: {}", e.getMessage());
                throw new BusinessException(
                        ErrorCode.SYSTEM_ERROR,
                        "代码解析或保存失败: " + e.getMessage());
            }
        });
    }

    /**
     * 保存 Vue 工程并构建，构建失败时回滚到写入前的快照
     */
    private void saveVueProject(String completeCode, Long appId, boolean incremental) {
        File projectDir = resolveProjectDir(CodeGenTypeEnum.VUE_PROJECT, appId);
        String snapshotPath = ProjectSnapshot.snapshot(projectDir);
        try {
            Object parsedResult = CodeParserExecutor.executeParser(completeCode, CodeGenTypeEnum.VUE_PROJECT);
            File saveDir = CodeFileSaverExecutor.executeSaver(parsedResult, CodeGenTypeEnum.VUE_PROJECT, appId);
            log.info("保存成功，目录为：{}（{}）", saveDir.getAbsolutePath(), incremental ? "增量修改" : "全量生成");
            boolean buildSuccess = vueProjectBuilder.buildProject(saveDir.getAbsolutePath());
            log.info("Vue 项目构建结果: {}（{}）", buildSuccess, incremental ? "增量修改" : "全量生成");
            if (buildSuccess) {
                List<String> removedFiles = ProjectFileCleaner.cleanUnreachable(saveDir);
                if (!removedFiles.isEmpty()) {
                    log.info("构建成功，已移出 {} 个未被引用的源码文件: {}", removedFiles.size(), removedFiles);
                }
                return;
            }
            boolean restored = snapshotPath != null && ProjectSnapshot.restore(saveDir, snapshotPath);
            throw new BusinessException(ErrorCode.SYSTEM_ERROR,
                    "Vue 项目构建失败，" + (restored ? "已回滚到上一版" : "未能回滚"));
        } catch (BusinessException e) {
            throw e;
        } catch (Exception e) {
            log.error("Vue 工程保存或构建异常: {}", e.getMessage());
            if (snapshotPath != null) {
                ProjectSnapshot.restore(projectDir, snapshotPath);
            }
            throw new BusinessException(ErrorCode.SYSTEM_ERROR,
                    "代码解析或保存失败: " + e.getMessage());
        }
    }

    /**
     * 计算项目输出目录（与保存器内部规则保持一致）
     */
    private File resolveProjectDir(CodeGenTypeEnum codeGenType, Long appId) {
        return new File(AppConstant.CODE_OUTPUT_ROOT_DIR, codeGenType.getValue() + "_" + appId);
    }
}
