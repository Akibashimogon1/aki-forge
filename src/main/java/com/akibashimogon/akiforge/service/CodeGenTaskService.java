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

    /**
     * 查询某应用下该用户仍未结束（排队中 / 生成中）的任务，用于刷新页面后接着订阅
     *
     * @param appId     应用 id
     * @param loginUser 当前登录用户
     * @return 未完成任务，没有则返回 null
     */
    CodeGenTask getActiveTask(Long appId, User loginUser);

    /**
     * 取消任务：排队中的直接收口，生成中的在下一次事件处中止
     *
     * @param taskId    任务 id
     * @param loginUser 当前登录用户
     */
    void cancel(Long taskId, User loginUser);

    /**
     * 查询某应用下该用户的最近任务，按 id 倒序
     *
     * @param appId     应用 id
     * @param loginUser 当前登录用户
     * @param limit     返回条数上限，默认 20、最大 50
     * @return 任务列表
     */
    java.util.List<CodeGenTask> listTasks(Long appId, User loginUser, Integer limit);
}
