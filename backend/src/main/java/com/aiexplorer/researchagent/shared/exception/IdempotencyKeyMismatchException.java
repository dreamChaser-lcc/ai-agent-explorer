package com.aiexplorer.researchagent.shared.exception;

/**
 * 幂等键与请求指纹不匹配异常（L4）。
 *
 * <p>使用同一 {@code Idempotency-Key} 提交了不同请求参数时抛出 → 返回 422 +
 * {@code ErrorCode.IDEMPOTENCY_KEY_MISMATCH}。</p>
 */
public class IdempotencyKeyMismatchException extends RuntimeException {

    private final String idempotencyKey;

    public IdempotencyKeyMismatchException(String idempotencyKey) {
        super("幂等键已被其他请求参数占用: " + idempotencyKey);
        this.idempotencyKey = idempotencyKey;
    }

    public String getIdempotencyKey() {
        return idempotencyKey;
    }
}
