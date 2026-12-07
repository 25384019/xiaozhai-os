package com.xiaozhaios.agent.mapper;

import com.baomidou.mybatisplus.core.mapper.BaseMapper;
import com.xiaozhaios.agent.entity.AuthApproval;
import org.apache.ibatis.annotations.Param;
import org.apache.ibatis.annotations.Update;

/**
 * 高风险审批单 Mapper（仅用于创建 PENDING 审批单；
 * 裁决与消费分别由 Worker-Core 的审批接口与 AuthzPort 负责）。
 */
public interface AuthApprovalMapper extends BaseMapper<AuthApproval> {

    /** 审批超时自动置 EXPIRED（只对 PENDING 生效，已裁决的单子不动）。 */
    @Update("UPDATE auth_approval SET status = 'EXPIRED', updated_at = #{now} "
            + "WHERE approval_id = #{approvalId} AND status = 'PENDING'")
    int expireIfPending(@Param("approvalId") String approvalId, @Param("now") java.time.LocalDateTime now);

    /**
     * 把「已批准但未消费」的审批单置为 INVALIDATED（一次性，不可回滚）。
     *
     * <p>用于执行前闸门把动作挡下的场景（例如 AC-EXT-001 应用被停用、
     * AC-AUTH-003 授权被撤销）。这些情况动作没有执行，审批单不能留着以后被重放。</p>
     */
    @Update("UPDATE auth_approval SET status = 'INVALIDATED', updated_at = #{now} "
            + "WHERE approval_id = #{approvalId} AND status IN ('PENDING', 'APPROVED')")
    int invalidateIfUnconsumed(@Param("approvalId") String approvalId,
                               @Param("now") java.time.LocalDateTime now);
}
