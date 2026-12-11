package com.aiexplorer.researchagent.shared.exception;

/**
 * 幂等键正在处理中异常（L4）。
 *
 * <p>同一 {@code Idempotency-Key} 的前序请求尚处于 {@code IN_PROGRESS} 状态时，
 * 并发重放请求会收到本异常 → 返回 409 + {@code ErrorCode.IDEMPOTENCY_IN_PROGRESS}。</p>
 */
public class IdempotencyInProgressException extends RuntimeException {

    private final String idempotencyKey;

    public IdempotencyInProgressException(String idempotencyKey) {
        super("相同幂等键的请求正在处理中，请稍后重试: " + idempotencyKey);
        this.idempotencyKey = idempotencyKey;
    }

    public String getIdempotencyKey() {
        return idempotencyKey;
    }
}
