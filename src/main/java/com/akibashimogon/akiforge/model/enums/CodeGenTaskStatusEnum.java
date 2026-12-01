package com.akibashimogon.akiforge.model.enums;

import cn.hutool.core.util.StrUtil;
import lombok.Getter;

/**
 * 代码生成任务状态
 */
@Getter
public enum CodeGenTaskStatusEnum {

    QUEUED("queued", "排队中"),
    RUNNING("running", "生成中"),
    SUCCEEDED("succeeded", "已完成"),
    FAILED("failed", "失败"),
    CANCELED("canceled", "已取消");

    private final String value;

    private final String text;

    CodeGenTaskStatusEnum(String value, String text) {
        this.value = value;
        this.text = text;
    }

    public static CodeGenTaskStatusEnum getEnumByValue(String value) {
        if (StrUtil.isBlank(value)) {
            return null;
        }
        for (CodeGenTaskStatusEnum statusEnum : values()) {
            if (statusEnum.value.equals(value)) {
                return statusEnum;
            }
        }
        return null;
    }
}
