package com.akibashimogon.akiforge.eval;

import org.springframework.stereotype.Component;

import java.util.List;

@Component
public class EvalCaseRegistry {

    private static final List<EvalCase> CASES = List.of(
            new EvalCase("B01", "给我做个个人主页，放头像、简介和项目经历。"),
            new EvalCase("B02", "我想给新产品做个落地页，突出功能和试用入口。"),
            new EvalCase("B03", "做一个活动倒计时页，能显示开始时间和剩余天数。"),
            new EvalCase("B04", "帮我做个待办清单，能新增、完成和删除任务。"),
            new EvalCase("B05", "给我做个简单记账本，能记收入支出并看分类。"),
            new EvalCase("B06", "想做个问卷收集页，提交后能看到填写结果。"),
            new EvalCase("B07", "帮我做个图书管理页面，可以登记借阅和归还。"),
            new EvalCase("B08", "做个活动报名系统，提交前检查必填项，还能翻页看名单。"),
            new EvalCase("B09", "帮我做个订单查询页，能校验订单号并分页浏览结果。"),
            new EvalCase("B10", "做个好看的官网")
    );

    public List<EvalCase> all() {
        return CASES;
    }
}
