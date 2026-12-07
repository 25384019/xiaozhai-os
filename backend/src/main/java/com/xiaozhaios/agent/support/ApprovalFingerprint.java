package com.xiaozhaios.agent.support;

import com.fasterxml.jackson.core.JsonProcessingException;
import com.fasterxml.jackson.databind.ObjectMapper;
import com.xiaozhaios.kernel.exception.BizException;
import com.xiaozhaios.kernel.exception.ErrorCode;
import com.xiaozhaios.kernel.util.IdGenerator;

import java.util.LinkedHashMap;
import java.util.Map;
import java.util.TreeMap;

/**
 * 高风险动作参数规范指纹（canonical params hash）。
 *
 * <p>约定（Worker-Agent 与审批单 auth_approval.canonical_params_hash 的唯一口径）：</p>
 * <pre>
 * canonical json = {
 *   "actionType":   "...",
 *   "targetId":     "...",
 *   "targetVersion": 123 | null,
 *   "params": { 按 key 字典序排列的工具入参 }
 * }
 * canonical_params_hash = SHA-256(compact-json(canonical json)) 的小写十六进制串（64 位）
 * </pre>
 *
 * <p>审批挂起时写入该指纹；审批通过后**重新计算**并与审批单中的值比对，
 * 任一字段（含 step 参数）被篡改都会得到不同指纹，从而触发 APPROVAL_MISMATCH。</p>
 */
public final class ApprovalFingerprint {

    private ApprovalFingerprint() {
    }

    public static String compute(ObjectMapper objectMapper, String actionType, String targetId,
                                 Long targetVersion, Map<String, Object> params) {
        Map<String, Object> canonical = new LinkedHashMap<>();
        canonical.put("actionType", actionType);
        canonical.put("targetId", targetId);
        canonical.put("targetVersion", targetVersion);
        canonical.put("params", params == null ? new TreeMap<>() : new TreeMap<>(params));
        try {
            return IdGenerator.sha256Hex(objectMapper.writeValueAsString(canonical));
        } catch (JsonProcessingException ex) {
            throw new BizException(ErrorCode.INTERNAL_ERROR, "审批指纹计算失败");
        }
    }
}
