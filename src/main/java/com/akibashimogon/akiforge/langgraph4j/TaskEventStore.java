package com.akibashimogon.akiforge.langgraph4j;

import cn.hutool.json.JSONObject;
import cn.hutool.json.JSONUtil;
import jakarta.annotation.Resource;
import lombok.extern.slf4j.Slf4j;
import org.redisson.api.RList;
import org.redisson.api.RedissonClient;
import org.springframework.stereotype.Component;

import java.time.Duration;
import java.util.ArrayList;
import java.util.List;
import java.util.Map;

/**
 * 任务事件的持久层，落 Redis List。
 * <p>
 * 内存里的 {@link TaskStreamHub} 只负责热路径广播，进程重启后内存缓冲就没了；
 * 这里把同一批事件按顺序写进 Redis，重启后仍能按 {@code afterSeq} 回放出完整代码块和终态。
 *
 * @author <a href="https://github.com/akiba-shimogon">akiba-shimogon</a>（2026 衍生改造，版权与授权见根目录 LICENSE）
 */
@Slf4j
@Component
public class TaskEventStore {

    private static final String KEY_PREFIX = "akiforge:codegen:events:";

    /**
     * 单任务保留的事件条数，与内存缓冲保持一致
     */
    private static final int MAX_EVENTS = 4000;

    /**
     * 终态后事件的保留时间
     */
    private static final Duration TTL = Duration.ofMinutes(30);

    @Resource
    private RedissonClient redissonClient;

    private RList<String> list(Long taskId) {
        return redissonClient.getList(KEY_PREFIX + taskId);
    }

    /**
     * 任务开始时清掉同 key 的残留，避免自增 id 复用时串事件
     */
    public void create(Long taskId) {
        try {
            RList<String> list = list(taskId);
            list.delete();
        } catch (Exception e) {
            log.warn("清理任务事件失败: taskId={}", taskId, e);
        }
    }

    /**
     * 追加一条事件
     */
    public void append(Long taskId, long seq, String type, String data) {
        try {
            RList<String> list = list(taskId);
            list.add(JSONUtil.toJsonStr(Map.of(
                    "seq", seq,
                    "type", type,
                    "data", data == null ? "" : data
            )));
            int size = list.size();
            if (size > MAX_EVENTS) {
                list.trim(size - MAX_EVENTS, -1);
            }
        } catch (Exception e) {
            // 持久层失败不能影响生成主流程
            log.warn("写入任务事件失败: taskId={}, seq={}", taskId, seq, e);
        }
    }

    /**
     * 读取序号大于 afterSeq 的事件
     */
    public List<StoredEvent> readAfter(Long taskId, long afterSeq) {
        List<StoredEvent> result = new ArrayList<>();
        try {
            List<String> raw = list(taskId).range(0, -1);
            for (String item : raw) {
                JSONObject json = JSONUtil.parseObj(item);
                long seq = json.getLong("seq", 0L);
                if (seq > afterSeq) {
                    result.add(new StoredEvent(seq, json.getStr("type", ""), json.getStr("data", "")));
                }
            }
        } catch (Exception e) {
            log.warn("读取任务事件失败: taskId={}", taskId, e);
        }
        return result;
    }

    /**
     * 任务结束后设置过期时间
     */
    public void markFinished(Long taskId) {
        try {
            list(taskId).expire(TTL);
        } catch (Exception e) {
            log.warn("设置任务事件过期时间失败: taskId={}", taskId, e);
        }
    }

    /**
     * 持久化的事件
     */
    public record StoredEvent(long seq, String type, String data) {
    }
}
