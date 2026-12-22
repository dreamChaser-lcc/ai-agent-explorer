package com.aiexplorer.researchagent.shared.exception;

import java.util.UUID;

/**
 * A1 机密笔记不存在异常（映射 HTTP 404）。
 */
public class SecureNoteNotFoundException extends RuntimeException {

    public SecureNoteNotFoundException(UUID noteId) {
        super("机密笔记不存在: " + noteId);
    }
}
