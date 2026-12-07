package com.xiaozhaios.task.mapper;

import com.baomidou.mybatisplus.core.conditions.query.LambdaQueryWrapper;
import com.baomidou.mybatisplus.core.mapper.BaseMapper;
import com.xiaozhaios.task.entity.TaskRun;
import org.apache.ibatis.annotations.Param;
import org.apache.ibatis.annotations.Select;
import org.apache.ibatis.annotations.Update;

import java.time.LocalDateTime;
import java.util.List;

/**
 * 后台任务 Mapper：含 DB 租约抢占的**条件更新**（UPDATE 影响行数 = 1 才算拿到租约）。
 *
 * <p>注意：{@code selectRunnable} 不能写成 {@code @Select("SELECT * ...")} 注解 SQL，
 * 因为注解 SQL 不走 BaseMapper 的 autoResultMap，会让 {@code grant_ids_json} /
 * {@code artifacts_json} 的 JacksonTypeHandler 失效，任务一跑起来授权列表就变成空，
 * Agent 写操作会被误判为「无授权」而挂起。这里改为 {@code selectList} 走 BaseMapper。</p>
 */
public interface TaskRunMapper extends BaseMapper<TaskRun> {

    /** 终态集合（与 task_run.status 枚举一致）。 */
    List<String> TERMINAL_STATUSES = List.of("SUCCEEDED", "PARTIAL", "FAILED", "CANCELLED");

    /**
     * 扫描「已终态但终态通知尚未送达」的任务（终态通知补投）。
     *
     * <p>补投完全基于 DB 状态（{@code notification_delivered_at IS NULL}）：
     * 服务重启、投递失败、通知表短暂不可用都会在下一轮自然续上，
     * 不需要内存队列，也不会因为进程退出而丢通知。</p>
     *
     * <p>按 {@code updated_at} 升序：越早进入终态的任务越先补投，避免长期饿死。</p>
     */
    default List<TaskRun> selectTerminalUndelivered(int limit) {
        return selectList(new LambdaQueryWrapper<TaskRun>()
                .in(TaskRun::getStatus, TERMINAL_STATUSES)
                .isNull(TaskRun::getNotificationDeliveredAt)
                .orderByAsc(TaskRun::getUpdatedAt)
                .last("LIMIT " + Math.max(1, limit)));
    }

    /**
     * 扫描「正在等用户处理」的挂起任务：待审批 / 待澄清补充 / 待人工核对。
     *
     * <p>这类任务不是终态，**不推进** {@code notification_delivered_at}，
     * 否则任务真正走到终态时就发不出第二条终态通知了；
     * 重复投递由 {@code ws_notification} 的 {@code (owner_id, dedupe_key)} 唯一键兜底。</p>
     */
    default List<TaskRun> selectWaitingAttention(int limit) {
        return selectList(new LambdaQueryWrapper<TaskRun>()
                .and(w -> w.and(a -> a.eq(TaskRun::getStatus, "RUNNING")
                                .in(TaskRun::getSubStatus, "WAITING_APPROVAL", "WAITING_CLARIFICATION"))
                        .or(b -> b.eq(TaskRun::getStatus, "PENDING_RECONCILE")))
                .isNull(TaskRun::getNotificationDeliveredAt)
                .orderByDesc(TaskRun::getUpdatedAt)
                .last("LIMIT " + Math.max(1, limit)));
    }

    /**
     * 标记终态通知已送达（条件更新，天然幂等）：
     * 只有仍为 NULL 时才写入，多个节点并发补投也只会有一个真正推进。
     */
    @Update("UPDATE task_run SET notification_delivered_at = #{now} "
            + "WHERE task_run_id = #{taskRunId} AND notification_delivered_at IS NULL")
    int markNotificationDelivered(@Param("taskRunId") String taskRunId,
                                  @Param("now") LocalDateTime now);

    /**
     * 扫描可执行任务。三类可接管：
     * <ol>
     *   <li>{@code QUEUED}（新任务）；</li>
     *   <li>{@code RUNNING + sub_status IN (WAITING_APPROVAL, RECOVERING)} 且租约过期（正常续跑）；</li>
     *   <li>{@code RUNNING + sub_status IS NULL} 且租约过期（<b>崩溃恢复</b>，见 R2 修复说明）。</li>
     * </ol>
     *
     * <p>缺陷修复（P0 集成验证 R2，中危）：{@code acquireLease} 抢到租约时会把
     * {@code sub_status} 置 NULL；若 JVM 恰在执行中被杀，行会停在
     * {@code RUNNING + sub_status=NULL + 租约过期}，原本永远扫不到 → 任务卡死无人接管。
     * 现把该类也纳入扫描。</p>
     *
     * <p><b>注意必须排除 {@code WAITING_CLARIFICATION} / {@code PAUSED}</b>：
     * 它们是「等人补授权 / 人工暂停」的有意挂起态，不能被调度器反复抢占，
     * 否则会占满批次导致新任务饿死（本修复第一版就踩过这个坑）。</p>
     *
     * <p><b>队列饥饿修复（9 个僵尸任务占满 LIMIT 8 批次）</b>：即使只保留
     * {@code QUEUED} / 崩溃恢复 / {@code WAITING_APPROVAL} 三类，仍可能被一批
     * 老的 {@code WAITING_APPROVAL} 任务填满整个批次（它们每 4s 会被重新扫一次
     * 以检测审批结果），把新入队的 {@code QUEUED} 任务挤出窗口。因此排序改为
     * <b>QUEUED 优先</b>，其余可恢复/待审批任务使用剩余名额：
     * {@code ORDER BY CASE WHEN status='QUEUED' THEN 0 ELSE 1 END, created_at ASC}。</p>
     */
    default List<TaskRun> selectRunnable(@Param("now") LocalDateTime now, @Param("limit") int limit) {
        return selectList(new LambdaQueryWrapper<TaskRun>()
                .and(w -> w.eq(TaskRun::getStatus, "QUEUED")
                        .or(o -> o.eq(TaskRun::getStatus, "RUNNING")
                                .and(r -> r.isNull(TaskRun::getSubStatus)
                                        .or().in(TaskRun::getSubStatus, "WAITING_APPROVAL", "RECOVERING"))))
                .and(w -> w.isNull(TaskRun::getLeaseExpiresAt)
                        .or().le(TaskRun::getLeaseExpiresAt, now))
                .last("ORDER BY CASE WHEN status = 'QUEUED' THEN 0 ELSE 1 END, created_at ASC "
                        + "LIMIT " + Math.max(1, limit)));
    }

    /**
     * 租约抢占（乐观锁）：只有 lease_version 与读到的版本一致、且租约已过期/为空时才更新成功。
     * 影响行数 = 1 表示当前节点拿到执行权；0 表示被别的节点抢走或状态已变化，必须放弃。
     *
     * <p>可接管条件与 {@code selectRunnable} 严格一致（QUEUED / RUNNING+NULL / RUNNING+审批或恢复中），
     * 并排除 {@code WAITING_CLARIFICATION} / {@code PAUSED}。乐观锁条件仍保证同一时刻只有一个执行者。</p>
     */
    @Update("UPDATE task_run SET status = 'RUNNING', lease_owner = #{nodeId}, "
            + "lease_version = lease_version + 1, lease_expires_at = #{expiresAt}, "
            + "sub_status = NULL, updated_at = #{now} "
            + "WHERE task_run_id = #{taskRunId} AND lease_version = #{expectedVersion} "
            + "AND (status = 'QUEUED' "
            + "   OR (status = 'RUNNING' "
            + "       AND (sub_status IS NULL OR sub_status IN ('WAITING_APPROVAL', 'RECOVERING')))) "
            + "AND (lease_expires_at IS NULL OR lease_expires_at <= #{now})")
    int acquireLease(@Param("taskRunId") String taskRunId,
                     @Param("expectedVersion") Long expectedVersion,
                     @Param("nodeId") String nodeId,
                     @Param("expiresAt") LocalDateTime expiresAt,
                     @Param("now") LocalDateTime now);

    /** 续租：仅当本节点仍持有租约时生效（避免替别的节点续租）。 */
    @Update("UPDATE task_run SET lease_expires_at = #{expiresAt}, updated_at = #{now} "
            + "WHERE task_run_id = #{taskRunId} AND lease_owner = #{nodeId} AND status = 'RUNNING'")
    int renewLease(@Param("taskRunId") String taskRunId,
                   @Param("nodeId") String nodeId,
                   @Param("expiresAt") LocalDateTime expiresAt,
                   @Param("now") LocalDateTime now);

    /** 主动释放租约（挂起等待审批/澄清/核对时调用），保持 status 不变。 */
    @Update("UPDATE task_run SET lease_expires_at = #{now}, lease_owner = NULL, updated_at = #{now} "
            + "WHERE task_run_id = #{taskRunId}")
    int releaseLease(@Param("taskRunId") String taskRunId, @Param("now") LocalDateTime now);

    /** 仅当本节点仍持有租约时释放，避免误清掉其它节点抢到的租约。 */
    @Update("UPDATE task_run SET lease_expires_at = #{now}, lease_owner = NULL, updated_at = #{now} "
            + "WHERE task_run_id = #{taskRunId} AND lease_owner = #{nodeId}")
    int releaseLeaseIfOwner(@Param("taskRunId") String taskRunId,
                            @Param("nodeId") String nodeId,
                            @Param("now") LocalDateTime now);

    /** 统计当前用户各状态任务数（列表接口使用）。 */
    @Select("SELECT COUNT(*) FROM task_run WHERE owner_id = #{ownerId}")
    long countByOwner(@Param("ownerId") String ownerId);
}
