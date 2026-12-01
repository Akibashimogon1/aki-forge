package com.akibashimogon.akiforge.core.parser;

import com.akibashimogon.akiforge.exception.BusinessException;
import com.akibashimogon.akiforge.exception.ErrorCode;
import com.akibashimogon.akiforge.model.enums.CodeGenTypeEnum;

/**
 * 代码解析执行器
 * 根据代码生成类型执行相应的解析逻辑
 *
 * @author yupi
 * @author <a href="https://github.com/akiba-shimogon">akiba-shimogon</a>（2026 衍生改造，版权与授权见根目录 LICENSE）
 */
public class CodeParserExecutor {

    private static final HtmlCodeParser htmlCodeParser = new HtmlCodeParser();

    private static final MultiFileCodeParser multiFileCodeParser = new MultiFileCodeParser();

    private static final VueProjectCodeParser vueProjectCodeParser = new VueProjectCodeParser();

    /**
     * 执行代码解析
     *
     * @param codeContent     代码内容
     * @param codeGenTypeEnum 代码生成类型
     * @return 解析结果（HtmlCodeResult 或 MultiFileCodeResult）
     */
    public static Object executeParser(String codeContent, CodeGenTypeEnum codeGenTypeEnum) {
        return switch (codeGenTypeEnum) {
            case HTML -> htmlCodeParser.parseCode(codeContent);
            case MULTI_FILE -> multiFileCodeParser.parseCode(codeContent);
            case VUE_PROJECT -> vueProjectCodeParser.parseCode(codeContent);
            default -> throw new BusinessException(ErrorCode.SYSTEM_ERROR, "不支持的代码生成类型");
        };
    }
}
