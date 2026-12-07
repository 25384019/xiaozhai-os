package com.xiaozhaios.task.stream;

import com.xiaozhaios.kernel.util.IdGenerator;
import com.xiaozhaios.task.entity.TaskEventLog;
import com.xiaozhaios.task.entity.TaskRun;
import com.xiaozhaios.task.mapper.TaskRunMapper;
import com.xiaozhaios.task.service.TaskEventService;
import jakarta.annotation.PostConstruct;
import jakarta.annotation.PreDestroy;
import org.slf4j.Logger;
import org.slf4j.LoggerFactory;
import org.springframework.http.MediaType;
import org.springframework.stereotype.Service;
import org.springframework.web.servlet.mvc.method.annotation.SseEmitter;

import java.util.List;
import java.util.Map;
import java.util.Set;
import java.util.concurrent.ConcurrentHashMap;
import java.util.concurrent.Executors;
import java.util.concurrent.ScheduledExecutorService;
import java.util.concurrent.TimeUnit;

/**
 * 任务事件 SSE 推流服务。
 *
 * <p>设计要点：</p>
 * <ol>
 *   <li><b>先重放后增量</b>：订阅时从 afterSeq 开始把 task_event_log 中已存在的事件全部重放，
 *       再持续轮询新事件，因此前端用 Last-Event-ID 断线重连不会丢事件；</li>
 *   <li>事件格式严格为 `id:&lt;seq&gt;` / `event:&lt;type&gt;` / `data:&lt;json&gt;` + 空行；</li>
 *   <li>任务进入终态且事件追平后，补发一条 task.stream.end 再关闭连接；</li>
 *   <li>15 秒无事件发心跳注释，避免中间代理断开。</li>
 * </ol>
 */
@Service
public class TaskEventStreamService {

    private static final Logger log = LoggerFactory.getLogger(TaskEventStreamService.class);

    private static final long EMITTER_TIMEOUT_MS = 15 * 60 * 1000L;
    private static final int REPLAY_BATCH = 200;
    private static final long HEARTBEAT_MS = 15_000L;
    private static final Set<String> TERMINAL = Set.of("SUCCEEDED", "PARTIAL", "FAILED", "CANCELLED");

    private final TaskEventService eventService;
    private final TaskRunMapper taskRunMapper;
    private final Map<String, Subscription> subscriptions = new ConcurrentHashMap<>();
    private final ScheduledExecutorService pump =
            Executors.newSingleThreadScheduledExecutor(runnable -> {
                Thread thread = new Thread(runnable, "task-sse-pump");
                thread.setDaemon(true);
                return thread;
            });

    public TaskEventStreamService(TaskEventService eventService, TaskRunMapper taskRunMapper) {
        this.eventService = eventService;
        this.taskRunMapper = taskRunMapper;
    }

    @PostConstruct
    public void start() {
        pump.scheduleWithFixedDelay(this::tickSafely, 0L, 250L, TimeUnit.MILLISECONDS);
    }

    @PreDestroy
    public void stop() {
        pump.shutdownNow();
        for (Subscription subscription : subscriptions.values()) {
            try {
                subscription.emitter().complete();
            } catch (RuntimeException ignored) {
                // 关闭阶段忽略
            }
        }
        subscriptions.clear();
    }

    /**
     * 建立一条任务事件订阅。
     *
     * @param afterSeq 已收到的最大 seq（来自 Last-Event-ID 或 ?afterSeq=），0 表示从头推送
     */
    public SseEmitter subscribe(String ownerId, String taskRunId, long afterSeq) {
        SseEmitter emitter = new SseEmitter(EMITTER_TIMEOUT_MS);
        Subscription subscription = new Subscription(IdGenerator.nextId("stev_"), ownerId,
                taskRunId, afterSeq, emitter);
        subscriptions.put(subscription.id(), subscription);
        emitter.onCompletion(() -> subscriptions.remove(subscription.id()));
        emitter.onTimeout(() -> {
            subscriptions.remove(subscription.id());
            try {
                emitter.complete();
            } catch (RuntimeException ignored) {
                // ignore
            }
        });
        emitter.onError(error -> subscriptions.remove(subscription.id()));

        try {
            pumpOnce(subscription);
        } catch (Exception ex) {
            log.debug("SSE 首次重放失败 taskRunId={}", taskRunId, ex);
            subscriptions.remove(subscription.id());
            try {
                emitter.completeWithError(ex);
            } catch (RuntimeException ignored) {
                // ignore
            }
        }
        return emitter;
    }

    /** 当前活跃订阅数（用于健康检查/排障）。 */
    public int activeSubscriptions() {
        return subscriptions.size();
    }

    private void tickSafely() {
        try {
            for (Subscription subscription : List.copyOf(subscriptions.values())) {
                try {
                    boolean healthy = pumpOnce(subscription);
                    if (!healthy) {
                        subscriptions.remove(subscription.id());
                    } else if (System.currentTimeMillis() - subscription.lastSendAt() >= HEARTBEAT_MS) {
                        subscription.emitter().send(SseEmitter.event().comment("keep-alive"));
                        subscription.markSent();
                    }
                } catch (Exception ex) {
                    subscriptions.remove(subscription.id());
                    try {
                        subscription.emitter().complete();
                    } catch (RuntimeException ignored) {
                        // 客户端已断开
                    }
                }
            }
        } catch (RuntimeException ex) {
            log.warn("任务 SSE 轮询异常", ex);
        }
    }

    /**
     * 推送一批新事件；返回 false 表示连接已结束（任务终态且追平）。
     */
    private boolean pumpOnce(Subscription subscription) throws Exception {
        List<TaskEventLog> events = eventService.listAfter(subscription.taskRunId(),
                subscription.lastSeq(), REPLAY_BATCH);
        for (TaskEventLog event : events) {
            subscription.emitter().send(SseEmitter.event()
                    .id(String.valueOf(event.getSeqId()))
                    .name(event.getEventType())
                    .data(event.getPayload() == null ? Map.of() : event.getPayload(), MediaType.APPLICATION_JSON));
            subscription.advance(event.getSeqId());
        }
        if (events.size() >= REPLAY_BATCH) {
            return true; // 还有积压，下一轮继续
        }

        TaskRun run = taskRunMapper.selectById(subscription.taskRunId());
        if (run == null) {
            return false;
        }
        if (TERMINAL.contains(run.getStatus())) {
            long latest = eventService.latestSeq(subscription.taskRunId());
            if (subscription.lastSeq() >= latest) {
                subscription.emitter().send(SseEmitter.event()
                        .name("task.stream.end")
                        .data(Map.of("taskRunId", run.getTaskRunId(),
                                "status", String.valueOf(run.getStatus()),
                                "latestSeq", latest), MediaType.APPLICATION_JSON));
                subscription.emitter().complete();
                return false;
            }
        }
        return true;
    }

    /** 一条活跃订阅（lastSeq 由 pump 线程单写，volatile 保证可见性）。 */
    private static final class Subscription {

        private final String id;
        private final String ownerId;
        private final String taskRunId;
        private final SseEmitter emitter;
        private volatile long lastSeq;
        private volatile long lastSendAt;

        private Subscription(String id, String ownerId, String taskRunId, long lastSeq, SseEmitter emitter) {
            this.id = id;
            this.ownerId = ownerId;
            this.taskRunId = taskRunId;
            this.emitter = emitter;
            this.lastSeq = lastSeq;
            this.lastSendAt = System.currentTimeMillis();
        }

        String id() {
            return id;
        }

        @SuppressWarnings("unused")
        String ownerId() {
            return ownerId;
        }

        String taskRunId() {
            return taskRunId;
        }

        SseEmitter emitter() {
            return emitter;
        }

        long lastSeq() {
            return lastSeq;
        }

        void advance(long seq) {
            this.lastSeq = Math.max(this.lastSeq, seq);
            this.lastSendAt = System.currentTimeMillis();
        }

        void markSent() {
            this.lastSendAt = System.currentTimeMillis();
        }

        long lastSendAt() {
            return lastSendAt;
        }
    }
}
