package com.akibashimogon.akiforge.ai;

import com.akibashimogon.akiforge.model.enums.CodeGenTypeEnum;
import lombok.extern.slf4j.Slf4j;

import java.util.List;
import java.util.Locale;
import java.util.Objects;

@Slf4j
public class RuleBasedCodeGenTypeRoutingService implements AiCodeGenTypeRoutingService {

    private static final List<String> VUE_PROJECT_KEYWORDS = List.of(
            "登录", "注册", "用户管理", "后台", "管理端", "dashboard", "仪表盘", "数据",
            "表格", "表单", "商城", "购物车", "订单", "多页", "多个页面", "路由",
            "权限", "侧边栏", "导航栏"
    );

    private static final List<String> MULTI_FILE_KEYWORDS = List.of(
            "多文件", "拆分", "独立的 css", "独立的 js", "多个 html 文件"
    );

    @Override
    public CodeGenTypeEnum routeCodeGenType(String userPrompt) {
        String normalizedPrompt = Objects.requireNonNull(userPrompt, "userPrompt must not be null")
                .toLowerCase(Locale.ROOT);

        String matchedKeyword = findMatchedKeyword(normalizedPrompt, VUE_PROJECT_KEYWORDS);
        if (matchedKeyword != null) {
            return logResult(matchedKeyword, CodeGenTypeEnum.VUE_PROJECT);
        }

        matchedKeyword = findMatchedKeyword(normalizedPrompt, MULTI_FILE_KEYWORDS);
        if (matchedKeyword != null) {
            return logResult(matchedKeyword, CodeGenTypeEnum.MULTI_FILE);
        }

        return logResult("未命中（默认）", CodeGenTypeEnum.HTML);
    }

    private String findMatchedKeyword(String prompt, List<String> keywords) {
        return keywords.stream()
                .filter(prompt::contains)
                .findFirst()
                .orElse(null);
    }

    private CodeGenTypeEnum logResult(String matchedKeyword, CodeGenTypeEnum result) {
        log.info("代码生成类型路由命中关键词 [{}]，结果 [{}]", matchedKeyword, result);
        return result;
    }
}
