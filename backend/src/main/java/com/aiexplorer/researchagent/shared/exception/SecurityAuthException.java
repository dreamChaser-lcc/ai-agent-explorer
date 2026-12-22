package com.aiexplorer.researchagent.shared.exception;

import com.aiexplorer.researchagent.shared.enums.ErrorCode;

/**
 * A1 认证业务异常（如账号密码错误、Refresh Token 已吊销/类型错误）。
 */
public class SecurityAuthException extends RuntimeException {

    private final ErrorCode errorCode;

    public SecurityAuthException(ErrorCode errorCode, String message) {
        super(message);
        this.errorCode = errorCode;
    }

    public ErrorCode getErrorCode() {
        return errorCode;
    }
}
