package com.akibashimogon.akiforge.langgraph4j;

import cn.hutool.json.JSONUtil;
import jakarta.annotation.Resource;
import lombok.extern.slf4j.Slf4j;
import org.springframework.stereotype.Component;

import java.util.ArrayList;
import java.util.List;
import java.util.Map;
import java.util.concurrent.ConcurrentHashMap;
import java.util.concurrent.atomic.AtomicBoolean;
import java.util.function.Consumer;

/**
 * 生成任务的事件总线：按 taskId 维护一条带序号的事件流。
 * <p>
 * 与 {@link WorkflowStreamRegistry} 的区别是这里支持多订阅者与断线续传：
 * 事件按递增序号写入环形缓冲，订阅时可以带上 {@code afterSeq}，先回放缓冲里的历史再接入实时推送，
 * 因此客户端断线重连不会丢代码块。
 *
 * @author <a href="https://github.com/akiba-shimogon">akiba-shimogon</a>（2026 衍生改造，版权与授权见根目录 LICENSE）
 */
@Slf4j
@Component
public class TaskStreamHub {

    /**
     * 每个任务保留的事件条数上限，超出后丢弃最旧的
     */
    private static final int MAX_BUFFER_EVENTS = 4000;

    /**
     * 任务结束后事件通道的保留时间
     */
    private static final long CHANNEL_TTL_MILLIS = 10 * 60 * 1000L;

    private final Map<Long, TaskChannel> channels = new ConcurrentHashMap<>();

    @Resource
    private TaskEventStore eventStore;

    /**
     * 创建任务通道
     */
    public void create(Long taskId) {
        eventStore.create(taskId);
        channels.put(taskId, new TaskChannel(taskId, eventStore));
        sweepFinishedChannels();
    }

    /**
     * 推送一个代码块
     * <p>
     * 内容做成 JSON 单行下发，避免代码块里的换行被 SSE 拆成多条 data 行后在客户端被改写。
     */
    public void publishChunk(Long taskId, String content) {
        TaskChannel channel = channels.get(taskId);
        if (channel != null && content != null && !content.isEmpty()) {
            channel.emit("chunk", JSONUtil.toJsonStr(Map.of("d", content)));
        }
    }

    /**
     * 推送阶段变化
     */
    public void publishStage(Long taskId, String stage, int progress) {
        TaskChannel channel = channels.get(taskId);
        if (channel != null) {
            channel.emit("stage", JSONUtil.toJsonStr(Map.of("stage", stage, "progress", progress)));
        }
    }

    /**
     * 任务成功结束
     */
    public void complete(Long taskId) {
        TaskChannel channel = channels.get(taskId);
        if (channel != null) {
            channel.complete();
        }
    }

    /**
     * 任务失败结束
     */
    public void fail(Long taskId, String message) {
        TaskChannel channel = channels.get(taskId);
        if (channel != null) {
            channel.fail(message);
        }
    }

    /**
     * 订阅任务事件流
     *
     * @param taskId   任务 id
     * @param afterSeq 只接收序号大于该值的事件，0 表示从头回放
     * @param consumer 事件消费者
     * @return 订阅句柄，任务不存在时返回 null
     */
    public Subscription subscribe(Long taskId, long afterSeq, Consumer<TaskEvent> consumer) {
        TaskChannel channel = channels.get(taskId);
        if (channel != null) {
            return channel.subscribe(afterSeq, consumer);
        }
        // 内存里没有这个任务（进程重启过），回落到 Redis 里的持久事件
        return subscribeFromStore(taskId, afterSeq, consumer);
    }

    /**
     * 内存通道不存在时从 Redis 回放：有终态就直接结束，否则轮询续接
     */
    private Subscription subscribeFromStore(Long taskId, long afterSeq, Consumer<TaskEvent> consumer) {
        List<TaskEventStore.StoredEvent> stored = eventStore.readAfter(taskId, afterSeq);
        if (stored.isEmpty()) {
            return null;
        }
        long cursor = afterSeq;
        for (TaskEventStore.StoredEvent event : stored) {
            cursor = event.seq();
            safeAccept(consumer, new TaskEvent(event.seq(), event.type(), event.data()));
            if ("done".equals(event.type()) || "failed".equals(event.type())) {
                return new Subscription(() -> {
                });
            }
        }
        return pollStore(taskId, cursor, consumer);
    }

    /**
     * 任务还没结束但内存通道已丢失的兜底：按 500ms 轮询新事件
     */
    private Subscription pollStore(Long taskId, long startSeq, Consumer<TaskEvent> consumer) {
        AtomicBoolean running = new AtomicBoolean(true);
        Thread.startVirtualThread(() -> {
            long cursor = startSeq;
            long deadline = System.currentTimeMillis() + CHANNEL_TTL_MILLIS;
            while (running.get() && System.currentTimeMillis() < deadline) {
                for (TaskEventStore.StoredEvent event : eventStore.readAfter(taskId, cursor)) {
                    cursor = event.seq();
                    safeAccept(consumer, new TaskEvent(event.seq(), event.type(), event.data()));
                    if ("done".equals(event.type()) || "failed".equals(event.type())) {
                        running.set(false);
                        return;
                    }
                }
                try {
                    Thread.sleep(500);
                } catch (InterruptedException e) {
                    Thread.currentThread().interrupt();
                    return;
                }
            }
        });
        return new Subscription(() -> running.set(false));
    }

    private static void safeAccept(Consumer<TaskEvent> consumer, TaskEvent event) {
        try {
            consumer.accept(event);
        } catch (Exception e) {
            log.warn("推送任务事件失败: seq={}", event.seq(), e);
        }
    }

    /**
     * 当前任务已发布的最大序号
     */
    public long currentSeq(Long taskId) {
        TaskChannel channel = channels.get(taskId);
        return channel == null ? 0 : channel.currentSeq();
    }

    private void sweepFinishedChannels() {
        long now = System.currentTimeMillis();
        channels.entrySet().removeIf(entry -> {
            TaskChannel channel = entry.getValue();
            return channel.isFinished() && now - channel.finishedAt() > CHANNEL_TTL_MILLIS;
        });
    }

    /**
     * 单条事件
     */
    public record TaskEvent(long seq, String type, String data) {
    }

    /**
     * 订阅句柄
     */
    public static final class Subscription {

        private final Runnable closeAction;

        private Subscription(Runnable closeAction) {
            this.closeAction = closeAction;
        }

        public void close() {
            closeAction.run();
        }
    }

    /**
     * 任务级事件通道，全部方法在同一把锁上串行，保证「回放 + 接入实时」不丢事件
     */
    private static final class TaskChannel {

        private final Long taskId;

        private final TaskEventStore eventStore;

        private final List<TaskEvent> buffer = new ArrayList<>();

        private final List<Consumer<TaskEvent>> subscribers = new ArrayList<>();

        private long seq = 0;

        private volatile boolean finished = false;

        private volatile long finishedAt = 0;

        /**
         * 终态事件的序号与类型，用于判断订阅回放是否已经覆盖了终态
         */
        private long terminalSeq = 0;

        private String terminalType = null;

        private TaskChannel(Long taskId, TaskEventStore eventStore) {
            this.taskId = taskId;
            this.eventStore = eventStore;
        }

        private synchronized void emit(String type, String data) {
            if (finished && !"done".equals(type) && !"failed".equals(type)) {
                return;
            }
            seq++;
            TaskEvent event = new TaskEvent(seq, type, data);
            buffer.add(event);
            if (buffer.size() > MAX_BUFFER_EVENTS) {
                buffer.remove(0);
            }
            eventStore.append(taskId, seq, type, data);
            for (Consumer<TaskEvent> subscriber : new ArrayList<>(subscribers)) {
                try {
                    subscriber.accept(event);
                } catch (Exception e) {
                    log.warn("推送任务事件失败，移除订阅者: taskId={}", taskId, e);
                    subscribers.remove(subscriber);
                }
            }
        }

        private synchronized Subscription subscribe(long afterSeq, Consumer<TaskEvent> consumer) {
            for (TaskEvent event : buffer) {
                if (event.seq() > afterSeq) {
                    safeAccept(consumer, event);
                }
            }
            if (finished) {
                // 任务已结束：回放里没带终态（afterSeq 已经追上了终态序号）时补一个，调用方据此关闭连接
                if (terminalSeq > afterSeq) {
                    safeAccept(consumer, new TaskEvent(terminalSeq, terminalType, ""));
                }
                return new Subscription(() -> {
                });
            }
            subscribers.add(consumer);
            return new Subscription(() -> {
                synchronized (TaskChannel.this) {
                    subscribers.remove(consumer);
                }
            });
        }

        private synchronized void complete() {
            if (finished) {
                return;
            }
            finished = true;
            finishedAt = System.currentTimeMillis();
            emit("done", "");
            terminalType = "done";
            terminalSeq = seq;
            eventStore.markFinished(taskId);
        }

        private synchronized void fail(String message) {
            if (finished) {
                return;
            }
            finished = true;
            finishedAt = System.currentTimeMillis();
            emit("failed", JSONUtil.toJsonStr(Map.of("message", message == null ? "生成失败" : message)));
            terminalType = "failed";
            terminalSeq = seq;
            eventStore.markFinished(taskId);
        }

        private boolean isFinished() {
            return finished;
        }

        private long finishedAt() {
            return finishedAt;
        }

        private synchronized long currentSeq() {
            return seq;
        }
    }
}
