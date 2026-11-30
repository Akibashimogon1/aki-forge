package com.akibashimogon.akiforge.langgraph4j.ai;

import com.akibashimogon.akiforge.langgraph4j.model.QualityResult;

import java.util.ArrayList;
import java.util.List;
import java.util.Locale;

public class RuleBasedCodeQualityCheckService implements CodeQualityCheckService {

    private static final List<String> EXTERNAL_IMAGE_HOSTS = List.of(
            "images.unsplash.com", "pexels.com", "undraw.co"
    );

    @Override
    public QualityResult checkCodeQuality(String codeContent) {
        String normalizedContent = codeContent == null ? "" : codeContent.toLowerCase(Locale.ROOT);
        List<String> errors = new ArrayList<>();
        List<String> suggestions = new ArrayList<>();

        if (normalizedContent.isBlank() || normalizedContent.length() < 200) {
            errors.add("代码内容为空或长度少于 200 个字符");
        }
        if (!normalizedContent.contains("<html")) {
            errors.add("缺少 <html> 标签");
        }
        if (!normalizedContent.contains("</html>")) {
            errors.add("缺少 </html> 闭合标签");
        }
        if (!normalizedContent.contains("<body")) {
            errors.add("缺少 <body> 标签");
        }

        List<String> matchedHosts = EXTERNAL_IMAGE_HOSTS.stream()
                .filter(normalizedContent::contains)
                .toList();
        if (!matchedHosts.isEmpty()) {
            errors.add("检测到外链图片地址：" + String.join(", ", matchedHosts));
            suggestions.add("请改用 CSS 绘制的色块、渐变或内联 SVG 作为图片占位");
        }

        String lastNonEmptyLine = findLastNonEmptyLine(normalizedContent);
        if (lastNonEmptyLine.contains("<style") && !normalizedContent.contains("</style>")) {
            errors.add("疑似截断：最后一个非空行包含未闭合的 <style>");
            suggestions.add("请补齐 </style> 闭合标签");
        }
        if (lastNonEmptyLine.contains("<script") && !normalizedContent.contains("</script>")) {
            errors.add("疑似截断：最后一个非空行包含未闭合的 <script>");
            suggestions.add("请补齐 </script> 闭合标签");
        }

        return QualityResult.builder()
                .isValid(errors.isEmpty())
                .errors(errors)
                .suggestions(suggestions)
                .build();
    }

    private String findLastNonEmptyLine(String content) {
        String[] lines = content.split("\\R");
        for (int i = lines.length - 1; i >= 0; i--) {
            if (!lines[i].isBlank()) {
                return lines[i];
            }
        }
        return "";
    }
}
