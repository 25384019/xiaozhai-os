package com.xiaozhaios.provider.entity;

import com.baomidou.mybatisplus.annotation.IdType;
import com.baomidou.mybatisplus.annotation.TableId;
import com.baomidou.mybatisplus.annotation.TableName;
import lombok.Data;

import java.math.BigDecimal;
import java.time.LocalDateTime;

/**
 * 模型调用与用量记录实体，对应表 {@code ai_model_usage}。
 */
@Data
@TableName("ai_model_usage")
public class AiModelUsage {

    @TableId(value = "request_id", type = IdType.INPUT)
    private String requestId;

    private String ownerId;

    private String providerId;

    private String modelName;

    private Long promptTokens;

    private Long completionTokens;

    private Boolean isEstimated;

    private BigDecimal costAmount;

    private String currency;

    private Long latencyFirstTokenMs;

    private Long latencyTotalMs;

    private String finishReason;

    private String retryOfRequestId;

    private String taskRunId;

    private String messageId;

    private LocalDateTime createdAt;

    private LocalDateTime updatedAt;
}
