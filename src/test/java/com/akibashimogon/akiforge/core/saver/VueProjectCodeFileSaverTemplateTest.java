package com.akibashimogon.akiforge.core.saver;

import com.akibashimogon.akiforge.ai.model.VueProjectCodeResult;
import com.akibashimogon.akiforge.exception.BusinessException;
import org.junit.jupiter.api.Test;
import org.junit.jupiter.api.io.TempDir;

import java.nio.file.Files;
import java.nio.file.Path;
import java.util.ArrayList;
import java.util.List;

import static org.junit.jupiter.api.Assertions.assertEquals;
import static org.junit.jupiter.api.Assertions.assertFalse;
import static org.junit.jupiter.api.Assertions.assertThrows;

class VueProjectCodeFileSaverTemplateTest {

    private final VueProjectCodeFileSaverTemplate saver = new VueProjectCodeFileSaverTemplate();

    @Test
    void rejectsSingleFileLargerThan512KiB(@TempDir Path tempDir) {
        VueProjectCodeResult result = resultWithFiles(1, "x".repeat(512 * 1024 + 1));

        BusinessException exception = assertThrows(
                BusinessException.class, () -> saver.saveFiles(result, tempDir.toString()));

        assertEquals("单个文件过大，已拒绝写入", exception.getMessage());
        assertFalse(Files.exists(tempDir.resolve("file-0.txt")));
    }

    @Test
    void rejectsProjectLargerThan5MiBBeforeWritingFiles(@TempDir Path tempDir) {
        VueProjectCodeResult result = resultWithFiles(11, "x".repeat(512 * 1024));

        BusinessException exception = assertThrows(
                BusinessException.class, () -> saver.saveFiles(result, tempDir.toString()));

        assertEquals("工程代码总量过大，已拒绝写入", exception.getMessage());
        assertFalse(Files.exists(tempDir.resolve("file-0.txt")));
    }

    private VueProjectCodeResult resultWithFiles(int count, String content) {
        List<VueProjectCodeResult.VueProjectFile> files = new ArrayList<>();
        for (int i = 0; i < count; i++) {
            VueProjectCodeResult.VueProjectFile file = new VueProjectCodeResult.VueProjectFile();
            file.setPath("file-" + i + ".txt");
            file.setContent(content);
            files.add(file);
        }
        VueProjectCodeResult result = new VueProjectCodeResult();
        result.setFiles(files);
        return result;
    }
}
