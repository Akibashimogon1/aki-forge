package com.akibashimogon.akiforge.service.impl;

import cn.hutool.core.util.StrUtil;
import com.akibashimogon.akiforge.exception.ErrorCode;
import com.akibashimogon.akiforge.exception.ThrowUtils;
import com.akibashimogon.akiforge.langgraph4j.TaskStreamHub;
import com.akibashimogon.akiforge.mapper.CodeGenTaskMapper;
import com.akibashimogon.akiforge.model.entity.App;
import com.akibashimogon.akiforge.model.entity.CodeGenTask;
import com.akibashimogon.akiforge.model.entity.User;
import com.akibashimogon.akiforge.model.enums.CodeGenTaskStatusEnum;
import com.akibashimogon.akiforge.service.AppService;
import com.akibashimogon.akiforge.service.CodeGenTaskService;
import com.mybatisflex.core.query.QueryWrapper;
import com.mybatisflex.spring.service.impl.ServiceImpl;
import jakarta.annotation.Resource;
import lombok.extern.slf4j.Slf4j;
import org.springframework.stereotype.Service;
import reactor.core.publisher.Flux;

import java.time.Duration;
import java.util.Map;
import java.util.concurrent.ConcurrentHashMap;
import java.util.concurrent.Semaphore;

/**
 * 代码生成任务服务实现
 * <p>
 * 提交与执行分离：提交只落任务、开虚拟线程，立刻返回 taskId；执行阶段限制全局并发 4 个、
 * 单用户同时 1 个，超出的任务停在 queued 等待，事件通过 {@link TaskStreamHub} 按 taskId 推送。
 *
 * @author <a href="https://github.com/akiba-shimogon">akiba-shimogon</a>（2026 衍生改造，版权与授权见根目录 LICENSE）
 */
@Service
@Slf4j
public class CodeGenTaskServiceImpl extends ServiceImpl<CodeGenTaskMapper, CodeGenTask> implements CodeGenTaskService {

    /**
     * 全局同时执行的生成任务数
     */
    private static final int GLOBAL_CONCURRENCY = 4;

    private static final Duration TASK_TIMEOUT = Duration.ofMinutes(15);

    private final Semaphore globalSlots = new Semaphore(GLOBAL_CONCURRENCY, true);

    /**
     * 每用户同时只跑一个生成任务；用户量有限，条目不做主动清理
     */
    private final Map<Long, Semaphore> userSlots = new ConcurrentHashMap<>();

    @Resource
    private AppService appService;

    @Resource
    private TaskStreamHub taskStreamHub;

    @Override
    public Long submit(Long appId, String message, User loginUser) {
        ThrowUtils.throwIf(appId == null || appId <= 0, ErrorCode.PARAMS_ERROR, "应用 id 错误");
        ThrowUtils.throwIf(StrUtil.isBlank(message), ErrorCode.PARAMS_ERROR, "提示词不能为空");
        ThrowUtils.throwIf(loginUser == null, ErrorCode.NOT_LOGIN_ERROR);
        App app = appService.getById(appId);
        ThrowUtils.throwIf(app == null, ErrorCode.NOT_FOUND_ERROR, "应用不存在");
        ThrowUtils.throwIf(!app.getUserId().equals(loginUser.getId()), ErrorCode.NO_AUTH_ERROR, "无权限访问该应用");

        CodeGenTask task = CodeGenTask.builder()
                .appId(appId)
                .userId(loginUser.getId())
                .status(CodeGenTaskStatusEnum.QUEUED.getValue())
                .stage("排队中")
                .progress(0)
                .lastSeq(0L)
                .build();
        this.save(task);
        taskStreamHub.create(task.getId());
        taskStreamHub.publishStage(task.getId(), "排队中", 0);
        Long taskId = task.getId();
        log.info("提交生成任务: taskId={}, appId={}, userId={}", taskId, appId, loginUser.getId());
        Thread.startVirtualThread(() -> execute(task, message, loginUser));
        return taskId;
    }

    @Override
    public CodeGenTask getTask(Long taskId, User loginUser) {
        ThrowUtils.throwIf(taskId == null || taskId <= 0, ErrorCode.PARAMS_ERROR, "任务 id 错误");
        CodeGenTask task = this.getById(taskId);
        ThrowUtils.throwIf(task == null, ErrorCode.NOT_FOUND_ERROR, "任务不存在");
        ThrowUtils.throwIf(loginUser == null || !task.getUserId().equals(loginUser.getId()),
                ErrorCode.NO_AUTH_ERROR, "无权限访问该任务");
        return task;
    }

    @Override
    public CodeGenTask getActiveTask(Long appId, User loginUser) {
        ThrowUtils.throwIf(appId == null || appId <= 0, ErrorCode.PARAMS_ERROR, "应用 id 错误");
        ThrowUtils.throwIf(loginUser == null, ErrorCode.NOT_LOGIN_ERROR);
        return this.getOne(QueryWrapper.create()
                .eq("appId", appId)
                .eq("userId", loginUser.getId())
                .in("status", CodeGenTaskStatusEnum.QUEUED.getValue(), CodeGenTaskStatusEnum.RUNNING.getValue())
                .orderBy("id", false)
                .limit(1));
    }

    /**
     * 执行任务：先排队拿槽位，再消费生成流并实时推送事件
     */    private void execute(CodeGenTask task, String message, User loginUser) {
        Long taskId = task.getId();
        Long userId = task.getUserId();
        Semaphore userSlot = userSlots.computeIfAbsent(userId, key -> new Semaphore(1, true));
        boolean userAcquired = false;
        boolean globalAcquired = false;
        try {
            userSlot.acquire();
            userAcquired = true;
            globalSlots.acquire();
            globalAcquired = true;
            updateProgress(task, CodeGenTaskStatusEnum.RUNNING, "生成代码中", 10, null);

            Flux<String> codeStream = appService.chatToGenCode(task.getAppId(), message, loginUser);
            codeStream
                    .doOnNext(chunk -> taskStreamHub.publishChunk(taskId, chunk))
                    .blockLast(TASK_TIMEOUT);

            updateProgress(task, CodeGenTaskStatusEnum.SUCCEEDED, "已完成", 100, null);
            taskStreamHub.complete(taskId);
            saveLastSeq(task);
            log.info("生成任务完成: taskId={}", taskId);
        } catch (Exception e) {
            String errorMessage = StrUtil.isBlank(e.getMessage()) ? "生成失败" : e.getMessage();
            log.error("生成任务执行失败: taskId={}", taskId, e);
            updateProgress(task, CodeGenTaskStatusEnum.FAILED, "失败", 0, errorMessage);
            taskStreamHub.fail(taskId, errorMessage);
            saveLastSeq(task);
        } finally {
            if (globalAcquired) {
                globalSlots.release();
            }
            if (userAcquired) {
                userSlot.release();
            }
        }
    }

    /**
     * 更新任务状态并推送阶段事件
     */
    private void updateProgress(CodeGenTask task, CodeGenTaskStatusEnum status, String stage, int progress,
                                String errorMessage) {
        task.setStatus(status.getValue());
        task.setStage(stage);
        task.setProgress(progress);
        task.setErrorMessage(errorMessage);
        try {
            this.updateById(task);
        } catch (Exception e) {
            log.warn("更新任务状态失败: taskId={}", task.getId(), e);
        }
        taskStreamHub.publishStage(task.getId(), stage, progress);
    }

    /**
     * 记录终态事件序号：进程重启后事件缓冲丢失，前端可据此判断已推进到哪一步
     */
    private void saveLastSeq(CodeGenTask task) {
        task.setLastSeq(taskStreamHub.currentSeq(task.getId()));
        try {
            this.updateById(task);
        } catch (Exception e) {
            log.warn("记录任务事件序号失败: taskId={}", task.getId(), e);
        }
    }
}
