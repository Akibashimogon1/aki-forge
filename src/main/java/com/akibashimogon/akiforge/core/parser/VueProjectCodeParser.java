package com.akibashimogon.akiforge.core.parser;

import com.akibashimogon.akiforge.ai.model.VueProjectCodeResult;
import com.akibashimogon.akiforge.exception.BusinessException;
import com.akibashimogon.akiforge.exception.ErrorCode;
import org.springframework.stereotype.Component;

import java.util.ArrayList;
import java.util.List;
import java.util.regex.Matcher;
import java.util.regex.Pattern;

@Component
public class VueProjectCodeParser implements CodeParser<VueProjectCodeResult> {

    private static final Pattern FILE_BLOCK_PATTERN =
            Pattern.compile("<FILE\\s+path=\"([^\"]*)\">([\\s\\S]*?)</FILE>");

    private static final Pattern OUTER_CODE_FENCE_PATTERN =
            Pattern.compile("\\A\\s*```[^\\r\\n]*\\r?\\n([\\s\\S]*?)\\r?\\n```\\s*\\z");

    @Override
    public VueProjectCodeResult parseCode(String codeContent) {
        String content = removeOuterCodeFence(codeContent);
        Matcher matcher = FILE_BLOCK_PATTERN.matcher(content);
        List<VueProjectCodeResult.VueProjectFile> files = new ArrayList<>();
        while (matcher.find()) {
            String path = matcher.group(1);
            validatePath(path);

            VueProjectCodeResult.VueProjectFile file = new VueProjectCodeResult.VueProjectFile();
            file.setPath(path);
            file.setContent(removeWrapperNewlines(matcher.group(2)));
            files.add(file);
        }
        if (files.isEmpty()) {
            throw new BusinessException(ErrorCode.SYSTEM_ERROR, "未找到任何文件标记");
        }

        VueProjectCodeResult result = new VueProjectCodeResult();
        result.setFiles(files);
        return result;
    }

    private String removeOuterCodeFence(String codeContent) {
        if (codeContent == null) {
            return "";
        }
        Matcher matcher = OUTER_CODE_FENCE_PATTERN.matcher(codeContent);
        return matcher.matches() ? matcher.group(1) : codeContent;
    }

    private void validatePath(String path) {
        if (path.isBlank()
                || path.startsWith("/")
                || path.startsWith("\\")
                || path.contains("..")
                || path.matches("^[A-Za-z]:.*")) {
            throw new BusinessException(ErrorCode.SYSTEM_ERROR, "文件路径不合法: " + path);
        }
    }

    private String removeWrapperNewlines(String content) {
        int start = 0;
        if (content.startsWith("\r\n")) {
            start = 2;
        } else if (content.startsWith("\n") || content.startsWith("\r")) {
            start = 1;
        }

        int end = content.length();
        if (content.endsWith("\r\n")) {
            end -= 2;
        } else if (content.endsWith("\n") || content.endsWith("\r")) {
            end--;
        }
        return content.substring(start, Math.max(start, end));
    }
}
