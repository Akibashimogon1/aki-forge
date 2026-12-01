package com.akibashimogon.akiforge.core.saver;

import cn.hutool.core.io.FileUtil;
import com.akibashimogon.akiforge.ai.model.VueProjectCodeResult;
import com.akibashimogon.akiforge.exception.BusinessException;
import com.akibashimogon.akiforge.exception.ErrorCode;
import com.akibashimogon.akiforge.model.enums.CodeGenTypeEnum;
import lombok.extern.slf4j.Slf4j;

import java.io.File;
import java.nio.charset.StandardCharsets;
import java.util.List;

@Slf4j
public class VueProjectCodeFileSaverTemplate extends CodeFileSaverTemplate<VueProjectCodeResult> {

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

        for (VueProjectCodeResult.VueProjectFile projectFile : files) {
            String fileContent = projectFile.getContent() == null ? "" : projectFile.getContent();
            File outputFile = new File(baseDirPath, projectFile.getPath());
            File parentDirectory = outputFile.getParentFile();
            if (parentDirectory != null) {
                FileUtil.mkdir(parentDirectory);
            }
            FileUtil.writeString(fileContent, outputFile.getAbsolutePath(), StandardCharsets.UTF_8);
            int byteCount = fileContent.getBytes(StandardCharsets.UTF_8).length;
            log.info("写入文件: {} ({} bytes)", projectFile.getPath(), byteCount);
        }
    }
}
