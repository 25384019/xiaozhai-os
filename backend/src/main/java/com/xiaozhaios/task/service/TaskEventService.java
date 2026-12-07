package com.xiaozhaios.task.service;

import com.xiaozhaios.kernel.util.IdGenerator;
import com.xiaozhaios.task.entity.TaskEventLog;
import com.xiaozhaios.task.mapper.TaskEventLogMapper;
import org.springframework.dao.DuplicateKeyException;
import org.springframework.stereotype.Service;

import java.time.LocalDateTime;
import java.time.ZoneOffset;
import java.util.LinkedHashMap;
import java.util.List;
import java.util.Map;

/**
 * 任务事件日志服务：为 task_event_log 分配任务内严格递增的 seq_id 并追加写入。
 *
 * <p>seq_id 是 SSE 断线重放（Last-Event-ID）的唯一游标；分配时依赖唯一键
 * (task_run_id, seq_id)，遇到并发冲突就重试，保证不出现空洞或重复。</p>
 */
@Service
public class TaskEventService {

    private final TaskEventLogMapper eventLogMapper;

    public TaskEventService(TaskEventLogMapper eventLogMapper) {
        this.eventLogMapper = eventLogMapper;
    }

    /**
     * 追加一条任务事件，返回分配的 seq_id。
     */
    public synchronized long append(String ownerId, String taskRunId, String eventType, Map<String, Object> payload) {
        Map<String, Object> safePayload = payload == null ? new LinkedHashMap<>() : new LinkedHashMap<>(payload);
        for (int attempt = 0; attempt < 5; attempt++) {
            long nextSeq = eventLogMapper.selectMaxSeq(taskRunId) + 1L;
            TaskEventLog event = new TaskEventLog();
            event.setEventId(IdGenerator.nextId("tev_"));
            event.setOwnerId(ownerId);
            event.setTaskRunId(taskRunId);
            event.setSeqId(nextSeq);
            event.setEventType(eventType);
            event.setPayload(safePayload);
            event.setCreatedAt(LocalDateTime.now(ZoneOffset.UTC));
            try {
                eventLogMapper.insert(event);
                return nextSeq;
            } catch (DuplicateKeyException ignored) {
                // 其它线程刚插入了同一 seq，重试下一号
            }
        }
        throw new IllegalStateException("任务事件序号分配失败：taskRunId=" + taskRunId);
    }

    public List<TaskEventLog> listAfter(String taskRunId, long afterSeq, int limit) {
        return eventLogMapper.selectAfter(taskRunId, afterSeq, limit);
    }

    public long latestSeq(String taskRunId) {
        return eventLogMapper.selectMaxSeq(taskRunId);
    }
}
