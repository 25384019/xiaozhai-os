package com.xiaozhaios.agent.budget;

import com.xiaozhaios.kernel.util.IdGenerator;
import com.xiaozhaios.provider.entity.AiModelUsage;
import com.xiaozhaios.provider.mapper.AiModelUsageMapper;
import org.springframework.stereotype.Service;

import java.math.BigDecimal;
import java.time.LocalDateTime;
import java.time.ZoneOffset;

/**
 * Agent 模型调用用量落库（AC-AGENT-004 第 4 项：Token 使用量统计）。
 *
 * <p>每次规划阶段真正调用模型后，都会写一条 {@code ai_model_usage} 明细，
 * 带上 {@code task_run_id} 便于按任务追溯；{@code cost_amount / currency}
 * 由 {@link AgentBudgetPolicy#estimateCost} 按配置单价估算（Mock 场景单价为 0，
 * 只记 token 不记费用；真实供应商可通过 {@code allowed_scope_json.budget}
 * 配置 {@code pricePer1kPrompt / pricePer1kCompletion} 得到估算费用）。</p>
 *
 * <p>写用量失败绝不阻断主流程：会计数据缺失不应该让任务失败，
 * 但会由调用方记 warn 日志留痕。</p>
 */
@Service
public class AgentUsageRecorder {

    private final AiModelUsageMapper usageMapper;

    public AgentUsageRecorder(AiModelUsageMapper usageMapper) {
        this.usageMapper = usageMapper;
    }

    /**
     * 记录一次 Agent 规划阶段的模型调用。
     *
     * @return 生成的 {@code req_} 请求 ID
     */
    public String recordModelCall(String ownerId,
                                  String taskRunId,
                                  String providerId,
                                  String modelName,
                                  Long promptTokens,
                                  Long completionTokens,
                                  BigDecimal costAmount,
                                  String currency,
                                  boolean estimated,
                                  long firstTokenLatencyMs,
                                  long totalLatencyMs,
                                  String finishReason) {
        LocalDateTime now = LocalDateTime.now(ZoneOffset.UTC);
        AiModelUsage usage = new AiModelUsage();
        usage.setRequestId(IdGenerator.nextId("req_"));
        usage.setOwnerId(ownerId);
        usage.setProviderId(providerId == null || providerId.isBlank() ? "prv_unknown" : providerId);
        usage.setModelName(modelName == null || modelName.isBlank() ? "unknown-model" : modelName);
        usage.setPromptTokens(promptTokens);
        usage.setCompletionTokens(completionTokens);
        usage.setIsEstimated(estimated);
        usage.setCostAmount(costAmount);
        usage.setCurrency(currency);
        usage.setLatencyFirstTokenMs(firstTokenLatencyMs);
        usage.setLatencyTotalMs(totalLatencyMs);
        usage.setFinishReason(finishReason);
        usage.setTaskRunId(taskRunId);
        usage.setCreatedAt(now);
        usage.setUpdatedAt(now);
        usageMapper.insert(usage);
        return usage.getRequestId();
    }
}
