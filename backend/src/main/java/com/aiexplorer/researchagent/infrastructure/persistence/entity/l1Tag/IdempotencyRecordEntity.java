package com.aiexplorer.researchagent.infrastructure.persistence.entity.l1Tag;

import java.time.OffsetDateTime;

import lombok.Getter;
import lombok.NoArgsConstructor;
import lombok.Setter;

/**
 * 幂等记录实体（PO，对应表 {@code idempotency_record}，L4）。
 */
@Getter
@Setter
@NoArgsConstructor
public class IdempotencyRecordEntity {

    /** 客户端传入的幂等键（主键）。 */
    private String idemKey;

    /** 请求指纹：SHA-256(method + path + body JSON)。 */
    private String requestFingerprint;

    /** 状态：IN_PROGRESS / COMPLETED。 */
    private String status;

    /** HTTP 响应状态码快照（如 201）。 */
    private Integer responseStatus;

    /** 响应体 JSON 快照。 */
    private String responseBody;

    /** 创建时间。 */
    private OffsetDateTime createTime;

    /** 过期时间。 */
    private OffsetDateTime expireTime;
}
