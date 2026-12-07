package com.xiaozhaios.auth.mapper;

import com.baomidou.mybatisplus.core.mapper.BaseMapper;
import com.xiaozhaios.auth.entity.AuthApproval;

/**
 * 审批单 Mapper（注意：类名刻意与 agent 模块的 auth_approval Mapper 区分，
 * 避免 @MapperScan 生成的默认 Bean 名冲突导致应用启动失败）。
 */
public interface AuthApprovalTicketMapper extends BaseMapper<AuthApproval> {
}
