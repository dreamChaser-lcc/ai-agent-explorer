package com.aiexplorer.researchagent.api.controller.ai;

import org.springframework.core.Ordered;
import org.springframework.core.annotation.Order;
import org.springframework.http.ResponseEntity;
import org.springframework.web.bind.annotation.ExceptionHandler;
import org.springframework.web.bind.annotation.RestControllerAdvice;

import com.aiexplorer.researchagent.api.response.ApiError;
import com.aiexplorer.researchagent.shared.enums.ErrorCode;
import com.aiexplorer.researchagent.shared.exception.A9AiGovernanceException;

import jakarta.servlet.http.HttpServletRequest;

/**
 * A9 AI 生产治理专用异常处理器（将 Prompt 注入 400、Tool 越权 403、Token 超配额 429 转为标准 {@link ApiError}）。
 */
@Order(Ordered.HIGHEST_PRECEDENCE)
@RestControllerAdvice(assignableTypes = A9AiProductionController.class)
public class A9AiExceptionHandler {

    @ExceptionHandler(A9AiGovernanceException.class)
    public ResponseEntity<ApiError> handleAiGovernance(A9AiGovernanceException ex, HttpServletRequest request) {
        ErrorCode code = ex.getErrorCode();
        return ResponseEntity
                .status(code.httpStatus())
                .body(ApiError.of(code, ex.getMessage(), request.getRequestURI()));
    }
}
