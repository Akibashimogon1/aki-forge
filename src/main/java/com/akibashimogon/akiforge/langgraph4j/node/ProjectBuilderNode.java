package com.akibashimogon.akiforge.langgraph4j.node;

import com.akibashimogon.akiforge.core.builder.VueProjectBuilder;
import com.akibashimogon.akiforge.exception.BusinessException;
import com.akibashimogon.akiforge.exception.ErrorCode;
import com.akibashimogon.akiforge.langgraph4j.state.WorkflowContext;
import com.akibashimogon.akiforge.model.enums.CodeGenTypeEnum;
import com.akibashimogon.akiforge.utils.SpringContextUtil;
import lombok.extern.slf4j.Slf4j;
import org.bsc.langgraph4j.action.AsyncNodeAction;
import org.bsc.langgraph4j.prebuilt.MessagesState;

import java.io.File;

import static org.bsc.langgraph4j.action.AsyncNodeAction.node_async;

/**
 * 项目构建节点
 */
@Slf4j
public class ProjectBuilderNode {

    public static AsyncNodeAction<MessagesState<String>> create() {
        return node_async(state -> {
            WorkflowContext context = WorkflowContext.getContext(state);
            log.info("执行节点: 项目构建");

            // 获取必要的参数
            String generatedCodeDir = context.getGeneratedCodeDir();
            CodeGenTypeEnum generationType = context.getGenerationType();
            String buildResultDir;
            // 一定是 Vue 项目类型：使用 VueProjectBuilder 进行构建
            try {
                File distDirectory = new File(generatedCodeDir, "dist");
                File distIndex = new File(distDirectory, "index.html");
                File sourceDirectory = new File(generatedCodeDir, "src");
                if (distIndex.isFile()
                        && distIndex.lastModified() >= getLatestFileModifiedTime(sourceDirectory)) {
                    buildResultDir = distDirectory.getPath();
                    log.info("检测到新鲜 dist，跳过重复构建");
                } else {
                    VueProjectBuilder vueBuilder = SpringContextUtil.getBean(VueProjectBuilder.class);
                    // 执行 Vue 项目构建（npm install + npm run build）
                    boolean buildSuccess = vueBuilder.buildProject(generatedCodeDir);
                    if (buildSuccess) {
                        // 构建成功，返回 dist 目录路径
                        buildResultDir = generatedCodeDir + File.separator + "dist";
                        log.info("Vue 项目构建成功，dist 目录: {}", buildResultDir);
                    } else {
                        throw new BusinessException(ErrorCode.SYSTEM_ERROR, "Vue 项目构建失败");
                    }
                }
            } catch (Exception e) {
                log.error("Vue 项目构建异常: {}", e.getMessage(), e);
                buildResultDir = generatedCodeDir; // 异常时返回原路径
            }
            // 更新状态
            context.setCurrentStep("项目构建");
            context.setBuildResultDir(buildResultDir);
            log.info("项目构建节点完成，最终目录: {}", buildResultDir);
            return WorkflowContext.saveContext(context);
        });
    }

    private static long getLatestFileModifiedTime(File directory) {
        File[] files = directory.listFiles();
        if (files == null) {
            return Long.MAX_VALUE;
        }
        long latestModifiedTime = 0L;
        for (File file : files) {
            if (file.isFile()) {
                latestModifiedTime = Math.max(latestModifiedTime, file.lastModified());
            } else if (file.isDirectory()) {
                latestModifiedTime = Math.max(latestModifiedTime, getLatestFileModifiedTime(file));
            }
        }
        return latestModifiedTime;
    }
}