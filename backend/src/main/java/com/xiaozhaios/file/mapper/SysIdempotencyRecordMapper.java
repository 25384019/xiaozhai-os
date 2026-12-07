package com.xiaozhaios.file.mapper;

import com.baomidou.mybatisplus.core.mapper.BaseMapper;
import com.xiaozhaios.file.entity.SysIdempotencyRecord;
import org.apache.ibatis.annotations.Mapper;

/** 接口幂等记录 Mapper（{@code sys_idempotency_record}）。 */
@Mapper
public interface SysIdempotencyRecordMapper extends BaseMapper<SysIdempotencyRecord> {
}