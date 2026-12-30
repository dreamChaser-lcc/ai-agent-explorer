package com.aiexplorer.researchagent.shared.exception;

import com.aiexplorer.researchagent.shared.enums.ErrorCode;

/**
 * A9 AI Agent 生产治理业务异常（统一携带 {@link ErrorCode}，由 {@code A9AiExceptionHandler} 转为标准 {@code ApiError}）。
 */
public class A9AiGovernanceException extends RuntimeException {

    private final ErrorCode errorCode;

    public A9AiGovernanceException(ErrorCode errorCode, String message) {
        super(message);
        this.errorCode = errorCode;
    }

    public ErrorCode getErrorCode() {
        return errorCode;
    }
}
