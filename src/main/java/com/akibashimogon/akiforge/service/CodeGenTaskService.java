package com.akibashimogon.akiforge.service;

import com.akibashimogon.akiforge.model.entity.CodeGenTask;
import com.akibashimogon.akiforge.model.entity.User;
import com.mybatisflex.core.service.IService;

/**
 * 代码生成任务服务
 */
public interface CodeGenTaskService extends IService<CodeGenTask> {

    /**
     * 提交生成任务，立即返回 taskId，生成在后台执行
     *
     * @param appId     应用 id
     * @param message   本次修改需求
     * @param loginUser 当前登录用户
     * @return 任务 id
     */
    Long submit(Long appId, String message, User loginUser);

    /**
     * 查询任务并校验归属
     *
     * @param taskId    任务 id
     * @param loginUser 当前登录用户
     * @return 任务
     */
    CodeGenTask getTask(Long taskId, User loginUser);
}
