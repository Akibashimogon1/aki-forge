package com.akibashimogon.akiforge.core.saver;

import cn.hutool.core.io.FileUtil;
import com.akibashimogon.akiforge.ai.model.VueProjectCodeResult;
import com.akibashimogon.akiforge.exception.BusinessException;
import com.akibashimogon.akiforge.exception.ErrorCode;
import com.akibashimogon.akiforge.model.enums.CodeGenTypeEnum;
import lombok.extern.slf4j.Slf4j;
import org.springframework.stereotype.Component;

import java.io.File;
import java.nio.charset.StandardCharsets;
import java.util.List;

@Slf4j
@Component
public class VueProjectCodeFileSaverTemplate extends CodeFileSaverTemplate<VueProjectCodeResult> {

    private static final int MAX_FILE_BYTES = 512 * 1024;
    private static final long MAX_PROJECT_BYTES = 5L * 1024 * 1024;

    @Override
    protected CodeGenTypeEnum getCodeType() {
        return CodeGenTypeEnum.VUE_PROJECT;
    }

    @Override
    protected void saveFiles(VueProjectCodeResult result, String baseDirPath) {
        List<VueProjectCodeResult.VueProjectFile> files = result.getFiles();
        if (files == null) {
            throw new BusinessException(ErrorCode.SYSTEM_ERROR, "Vue 项目文件列表不能为空");
        }
        if (files.size() > 12) {
            throw new BusinessException(ErrorCode.SYSTEM_ERROR, "Vue 项目文件数量超过限制: " + files.size());
        }

        long totalBytes = 0;
        for (VueProjectCodeResult.VueProjectFile projectFile : files) {
            String fileContent = projectFile.getContent() == null ? "" : projectFile.getContent();
            int byteCount = fileContent.getBytes(StandardCharsets.UTF_8).length;
            if (byteCount > MAX_FILE_BYTES) {
                throw new BusinessException(ErrorCode.SYSTEM_ERROR, "单个文件过大，已拒绝写入");
            }
            totalBytes += byteCount;
            if (totalBytes > MAX_PROJECT_BYTES) {
                throw new BusinessException(ErrorCode.SYSTEM_ERROR, "工程代码总量过大，已拒绝写入");
            }
        }

        int writtenCount = 0;
        for (VueProjectCodeResult.VueProjectFile projectFile : files) {
            String fileContent = projectFile.getContent() == null ? "" : projectFile.getContent();
            File outputFile = new File(baseDirPath, projectFile.getPath());
            // 增量场景下模型可能把未变更的文件也返回，内容一致就不重复写盘
            if (outputFile.isFile()) {
                String existingContent = FileUtil.readString(outputFile, StandardCharsets.UTF_8);
                if (existingContent.equals(fileContent)) {
                    log.info("文件内容未变化，跳过写入: {}", projectFile.getPath());
                    continue;
                }
            }
            File parentDirectory = outputFile.getParentFile();
            if (parentDirectory != null) {
                FileUtil.mkdir(parentDirectory);
            }
            FileUtil.writeString(fileContent, outputFile.getAbsolutePath(), StandardCharsets.UTF_8);
            writtenCount++;
            int byteCount = fileContent.getBytes(StandardCharsets.UTF_8).length;
            log.info("写入文件: {} ({} bytes)", projectFile.getPath(), byteCount);
        }
        log.info("本次共写入 {} 个文件，跳过 {} 个未变化文件", writtenCount, files.size() - writtenCount);
    }
}
