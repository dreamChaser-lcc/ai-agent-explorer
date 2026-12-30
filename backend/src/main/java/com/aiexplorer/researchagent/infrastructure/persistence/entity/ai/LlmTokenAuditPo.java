package com.aiexplorer.researchagent.infrastructure.persistence.entity.ai;

import java.time.OffsetDateTime;
import java.util.UUID;

import lombok.Data;

/**
 * A9 LLM Token 消耗、成本估算与配额限流审计 PO（映射 {@code a9_llm_token_audit} 表）。
 */
@Data
public class LlmTokenAuditPo {

    /** 审计记录主键 UUID。 */
    private UUID id;

    /** 调用方用户/租户标识。 */
    private String userId;

    /** 关联的分布式链路 TraceId（来自 SLF4J MDC，便于成本异常溯源）。 */
    private String traceId;

    /** 请求指定的首选主模型名。 */
    private String requestedModel;

    /** 实际完成生成的模型名（降级时为备选模型）。 */
    private String actualModel;

    /** 本次调用是否发生了主模型降级切换。 */
    private boolean degraded;

    /** 输入提示词 Token 数。 */
    private int promptTokens;

    /** 模型输出补全 Token 数。 */
    private int completionTokens;

    /** 总 Token 数（promptTokens + completionTokens）。 */
    private int totalTokens;

    /** 估算调用成本（美元 USD）。 */
    private double estimatedCostUsd;

    /** 审计状态（SUCCESS / DEGRADED_SUCCESS / STREAM_CANCELLED / BLOCKED_*）。 */
    private String status;

    /** 记录创建时间。 */
    private OffsetDateTime createdAt;
}
