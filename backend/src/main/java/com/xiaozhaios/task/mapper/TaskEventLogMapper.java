package com.xiaozhaios.task.mapper;

import com.baomidou.mybatisplus.core.conditions.query.LambdaQueryWrapper;
import com.baomidou.mybatisplus.core.mapper.BaseMapper;
import com.xiaozhaios.task.entity.TaskEventLog;
import org.apache.ibatis.annotations.Param;
import org.apache.ibatis.annotations.Select;

import java.util.List;

/**
 * 任务事件日志 Mapper（只追加，seq_id 任务内严格递增）。
 *
 * <p>注意：{@code selectAfter} 不能写成 {@code @Select("SELECT * ...")} 注解 SQL，
 * 因为注解 SQL 不走 BaseMapper 的 autoResultMap，会让 {@code payload_json}
 * 的 JacksonTypeHandler 失效，SSE 重放出来的事件载荷会变成空 Map。
 * 这里改为 {@code selectList} 走 BaseMapper。</p>
 */
public interface TaskEventLogMapper extends BaseMapper<TaskEventLog> {

    @Select("SELECT COALESCE(MAX(seq_id), 0) FROM task_event_log WHERE task_run_id = #{taskRunId}")
    long selectMaxSeq(@Param("taskRunId") String taskRunId);

    /** SSE 重放：取 seq_id 大于 Last-Event-ID 的事件，按序返回（走 BaseMapper 保证 JSON 正确）。 */
    default List<TaskEventLog> selectAfter(@Param("taskRunId") String taskRunId,
                                           @Param("afterSeq") long afterSeq,
                                           @Param("limit") int limit) {
        return selectList(new LambdaQueryWrapper<TaskEventLog>()
                .eq(TaskEventLog::getTaskRunId, taskRunId)
                .gt(TaskEventLog::getSeqId, afterSeq)
                .orderByAsc(TaskEventLog::getSeqId)
                .last("LIMIT " + Math.max(1, limit)));
    }
}