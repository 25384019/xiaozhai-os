package com.xiaozhaios.provider.entity;

import com.baomidou.mybatisplus.annotation.IdType;
import com.baomidou.mybatisplus.annotation.TableField;
import com.baomidou.mybatisplus.annotation.TableId;
import com.baomidou.mybatisplus.annotation.TableName;
import com.baomidou.mybatisplus.extension.handlers.JacksonTypeHandler;
import lombok.Data;

import java.time.LocalDateTime;
import java.util.Map;

/**
 * 模型供应商配置实体，对应表 {@code ai_provider_config}。
 * 密钥明文不落此表：仅保存 {@code secret_ref_id} 指向 {@code sys_secret_vault}。
 */
@Data
@TableName(value = "ai_provider_config", autoResultMap = true)
public class AiProviderConfig {

    @TableId(value = "provider_id", type = IdType.INPUT)
    private String providerId;

    private String ownerId;

    private String name;

    private String baseUrl;

    private String secretRefId;

    private String defaultModel;

    @TableField("is_mock")
    private Boolean isMock;

    /** 能力探测快照：{"streaming":"VERIFIED","tools":"UNKNOWN","vision":"UNSUPPORTED"} */
    @TableField(value = "capabilities_json", typeHandler = JacksonTypeHandler.class)
    private Map<String, String> capabilities;

    /** UNVERIFIED | AVAILABLE | AUTH_FAILED | RATE_LIMITED | DISABLED */
    private String status;

    private LocalDateTime lastProbedAt;

    private LocalDateTime createdAt;

    private LocalDateTime updatedAt;
}
