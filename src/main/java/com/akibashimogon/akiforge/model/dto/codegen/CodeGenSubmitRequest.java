package com.akibashimogon.akiforge.model.dto.codegen;

import lombok.Data;

import java.io.Serializable;

/**
 * 提交代码生成任务请求
 */
@Data
public class CodeGenSubmitRequest implements Serializable {

    /**
     * 应用 id
     */
    private Long appId;

    /**
     * 本次修改需求
     */
    private String message;
}
