package com.aiexplorer.researchagent.api.controller.security;

import com.aiexplorer.researchagent.api.response.ApiError;
import com.aiexplorer.researchagent.shared.enums.ErrorCode;
import com.aiexplorer.researchagent.shared.exception.SecureNoteNotFoundException;
import com.aiexplorer.researchagent.shared.exception.SecurityAuthException;
import jakarta.servlet.http.HttpServletRequest;
import org.springframework.core.Ordered;
import org.springframework.core.annotation.Order;
import org.springframework.http.ResponseEntity;
import org.springframework.security.access.AccessDeniedException;
import org.springframework.web.bind.annotation.ExceptionHandler;
import org.springframework.web.bind.annotation.RestControllerAdvice;

/**
 * A1 安全域专用异常处理器（最高优先级，早于全局兜底 {@code ApiExceptionHandler}）。
 *
 * <p><b>★ 为什么必须在这里显式处理 {@link AccessDeniedException}？（Spring Security 6 经典大坑）</b></p>
 * <p>当 Controller 方法上的 {@code @PreAuthorize} 鉴权失败，或 Service 抛出 {@code AccessDeniedException} 时，
 * 异常发生在 DispatcherServlet 内部——如果项目存在全局 {@code @ExceptionHandler(Exception.class)}，
 * 它会<b>抢在 Spring Security 的 {@code ExceptionTranslationFilter} 之前把 403 吞成 500</b>！
 * 因此必须以更高优先级显式接住 {@link AccessDeniedException} 并规范映射为 HTTP 403。</p>
 */
@Order(Ordered.HIGHEST_PRECEDENCE)
@RestControllerAdvice(basePackages = "com.aiexplorer.researchagent.api.controller.security")
public class SecurityExceptionHandler {

    /** 处理认证业务异常（如账号密码错误、Refresh Token 无效或被重放吊销），按异常内 ErrorCode 返回 401。 */
    @ExceptionHandler(SecurityAuthException.class)
    public ResponseEntity<ApiError> handleSecurityAuthException(
            SecurityAuthException ex, HttpServletRequest request) {
        ErrorCode code = ex.getErrorCode();
        return ResponseEntity.status(code.httpStatus())
                .body(ApiError.of(code, ex.getMessage(), request.getRequestURI()));
    }

    /** 处理授权拒绝异常（@PreAuthorize 垂直越权或 Service 行级校验水平越权），统一返回 403 FORBIDDEN。 */
    @ExceptionHandler(AccessDeniedException.class)
    public ResponseEntity<ApiError> handleAccessDeniedException(
            AccessDeniedException ex, HttpServletRequest request) {
        String message = (ex.getMessage() == null || ex.getMessage().isBlank())
                ? ErrorCode.FORBIDDEN.message()
                : ex.getMessage();
        return ResponseEntity.status(ErrorCode.FORBIDDEN.httpStatus())
                .body(ApiError.of(ErrorCode.FORBIDDEN, message, request.getRequestURI()));
    }

    /** 处理机密笔记不存在异常，统一返回 404 NOTE_NOT_FOUND。 */
    @ExceptionHandler(SecureNoteNotFoundException.class)
    public ResponseEntity<ApiError> handleNoteNotFound(
            SecureNoteNotFoundException ex, HttpServletRequest request) {
        return ResponseEntity.status(ErrorCode.NOTE_NOT_FOUND.httpStatus())
                .body(ApiError.of(ErrorCode.NOTE_NOT_FOUND, ex.getMessage(), request.getRequestURI()));
    }
}
