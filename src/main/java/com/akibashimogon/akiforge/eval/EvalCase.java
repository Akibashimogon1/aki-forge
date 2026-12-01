package com.akibashimogon.akiforge.eval;

import com.akibashimogon.akiforge.model.enums.CodeGenTypeEnum;

/**
 * 评测用例：用户原话 + 预期生成类型。
 * 原话不做改写，预期类型用于和实际落盘类型对照，验证规则路由是否判对。
 */
public record EvalCase(String id, String prompt, CodeGenTypeEnum expectedType) {
}
