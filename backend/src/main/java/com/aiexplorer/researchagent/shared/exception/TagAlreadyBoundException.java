package com.aiexplorer.researchagent.shared.exception;

import java.util.UUID;

/**
 * 标签已绑定到任务异常（L3：重复打标签）。
 *
 * <p>由 {@code TagExceptionHandler} 捕获 → 返回 409 + ErrorCode.TAG_ALREADY_BOUND。</p>
 *
 * <p>★ L4 说明：L3 用"先查后插"检测（有并发窗口）；L4 会依赖 {@code task_tag} 的
 * 复合主键 (task_id, tag_id) 兜底——并发插入时捕获 DuplicateKeyException 再抛本异常。</p>
 */
public class TagAlreadyBoundException extends RuntimeException {

    private final UUID tagId;
    private final UUID taskId;

    public TagAlreadyBoundException(UUID tagId, UUID taskId) {
        super("标签已绑定到该任务: tag=" + tagId + ", task=" + taskId);
        this.tagId = tagId;
        this.taskId = taskId;
    }

    public UUID getTagId() {
        return tagId;
    }

    public UUID getTaskId() {
        return taskId;
    }
}
