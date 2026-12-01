package com.akibashimogon.akiforge.eval;

import org.junit.jupiter.api.Test;

import java.util.HashSet;
import java.util.List;

import static org.junit.jupiter.api.Assertions.assertEquals;
import static org.junit.jupiter.api.Assertions.assertFalse;
import static org.junit.jupiter.api.Assertions.assertTrue;

class EvalCaseRegistryTest {

    @Test
    void containsTenOrderedCasesWithExactPrompts() {
        List<EvalCase> cases = new EvalCaseRegistry().all();

        assertEquals(10, cases.size());
        assertEquals(10, new HashSet<>(cases.stream().map(EvalCase::id).toList()).size());
        assertEquals(List.of("B01", "B02", "B03", "B04", "B05", "B06", "B07", "B08", "B09", "B10"),
                cases.stream().map(EvalCase::id).toList());
        assertTrue(cases.stream().allMatch(evalCase -> !evalCase.prompt().isBlank()));
        assertEquals(List.of(
                        "给我做个个人主页，放头像、简介和项目经历。",
                        "我想给新产品做个落地页，突出功能和试用入口。",
                        "做一个活动倒计时页，能显示开始时间和剩余天数。",
                        "帮我做个待办清单，能新增、完成和删除任务。",
                        "给我做个简单记账本，能记收入支出并看分类。",
                        "想做个问卷收集页，提交后能看到填写结果。",
                        "帮我做个图书管理页面，可以登记借阅和归还。",
                        "做个活动报名系统，提交前检查必填项，还能翻页看名单。",
                        "帮我做个订单查询页，能校验订单号并分页浏览结果。",
                        "做个好看的官网"),
                cases.stream().map(EvalCase::prompt).toList());
        assertFalse(cases.get(9).prompt().isBlank());
    }
}
