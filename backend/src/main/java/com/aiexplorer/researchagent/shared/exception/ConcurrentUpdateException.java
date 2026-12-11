package com.aiexplorer.researchagent.shared.exception;

import java.util.UUID;

/**
 * 乐观锁并发更新冲突异常（L4）。
 *
 * <p>当 {@code UPDATE l1_tag ... WHERE id = ? AND version = ?} 影响行数为 0 时抛出，
 * 由 {@code TagExceptionHandler} 捕获 → 返回 409 + {@code ErrorCode.CONCURRENT_CONFLICT}。</p>
 */
public class ConcurrentUpdateException extends RuntimeException {

    private final UUID id;
    private final Integer expectedVersion;

    public ConcurrentUpdateException(UUID id, Integer expectedVersion) {
        super("数据已被其他人修改，请刷新重试（id=" + id + ", version=" + expectedVersion + "）");
        this.id = id;
        this.expectedVersion = expectedVersion;
    }

    public UUID getId() {
        return id;
    }

    public Integer getExpectedVersion() {
        return expectedVersion;
    }
}
