package com.akibashimogon.akiforge.core.saver;

import com.akibashimogon.akiforge.ai.model.HtmlCodeResult;
import com.akibashimogon.akiforge.ai.model.MultiFileCodeResult;
import com.akibashimogon.akiforge.ai.model.VueProjectCodeResult;
import com.akibashimogon.akiforge.exception.BusinessException;
import com.akibashimogon.akiforge.exception.ErrorCode;
import com.akibashimogon.akiforge.model.enums.CodeGenTypeEnum;

import java.io.File;

/**
 * 代码文件保存执行器
 * 根据代码生成类型执行相应的保存逻辑
 *
 * @author yupi
 * @author <a href="https://github.com/akiba-shimogon">akiba-shimogon</a>（2026 衍生改造，版权与授权见根目录 LICENSE）
 */
public class CodeFileSaverExecutor {

    private static final HtmlCodeFileSaverTemplate htmlCodeFileSaver = new HtmlCodeFileSaverTemplate();

    private static final MultiFileCodeFileSaverTemplate multiFileCodeFileSaver = new MultiFileCodeFileSaverTemplate();

    private static final VueProjectCodeFileSaverTemplate vueProjectCodeFileSaver = new VueProjectCodeFileSaverTemplate();

    /**
     * 执行代码保存
     *
     * @param codeResult  代码结果对象
     * @param codeGenType 代码生成类型
     * @param appId 应用 ID
     * @return 保存的目录
     */
    public static File executeSaver(Object codeResult, CodeGenTypeEnum codeGenType, Long appId) {
        return switch (codeGenType) {
            case HTML -> htmlCodeFileSaver.saveCode((HtmlCodeResult) codeResult, appId);
            case MULTI_FILE -> multiFileCodeFileSaver.saveCode((MultiFileCodeResult) codeResult, appId);
            case VUE_PROJECT -> vueProjectCodeFileSaver.saveCode((VueProjectCodeResult) codeResult, appId);
            default -> throw new BusinessException(ErrorCode.SYSTEM_ERROR, "不支持的代码生成类型: " + codeGenType);
        };
    }
}
