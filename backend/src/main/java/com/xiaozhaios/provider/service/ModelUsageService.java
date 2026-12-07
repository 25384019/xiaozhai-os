package com.xiaozhaios.provider.service;

import com.xiaozhaios.kernel.util.IdGenerator;
import com.xiaozhaios.provider.entity.AiModelUsage;
import com.xiaozhaios.provider.mapper.AiModelUsageMapper;
import org.springframework.stereotype.Service;

import java.time.LocalDateTime;
import java.time.ZoneOffset;

/**
 * 模型调用用量记录服务（表 {@code ai_model_usage}）。
 * 每次 streamChat 成功或失败后都落一条用量记录，供费用统计与审计追溯。
 */
@Service
public class ModelUsageService {

    private final AiModelUsageMapper usageMapper;

    public ModelUsageService(AiModelUsageMapper usageMapper) {
        this.usageMapper = usageMapper;
    }

    /**
     * 记录一次模型调用。
     *
     * @return 生成的 {@code req_} 请求 ID
     */
    public String record(String ownerId,
                         String providerId,
                         String modelName,
                         Long promptTokens,
                         Long completionTokens,
                         boolean estimated,
                         long firstTokenLatencyMs,
                         long totalLatencyMs,
                         String finishReason,
                         String messageId,
                         String taskRunId) {
        LocalDateTime now = LocalDateTime.now(ZoneOffset.UTC);
        AiModelUsage usage = new AiModelUsage();
        usage.setRequestId(IdGenerator.nextId("req_"));
        usage.setOwnerId(ownerId);
        usage.setProviderId(providerId != null ? providerId : "prv_unknown");
        usage.setModelName(modelName != null ? modelName : "unknown-model");
        usage.setPromptTokens(promptTokens);
        usage.setCompletionTokens(completionTokens);
        usage.setIsEstimated(estimated);
        usage.setLatencyFirstTokenMs(firstTokenLatencyMs);
        usage.setLatencyTotalMs(totalLatencyMs);
        usage.setFinishReason(finishReason);
        usage.setMessageId(messageId);
        usage.setTaskRunId(taskRunId);
        usage.setCreatedAt(now);
        usage.setUpdatedAt(now);
        usageMapper.insert(usage);
        return usage.getRequestId();
    }
}
