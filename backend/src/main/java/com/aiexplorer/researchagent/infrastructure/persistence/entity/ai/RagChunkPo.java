package com.aiexplorer.researchagent.infrastructure.persistence.entity.ai;

import java.time.OffsetDateTime;
import java.util.UUID;

import lombok.Data;

/**
 * A9 混合检索 RAG 知识分块持久化 PO（映射 {@code a9_rag_chunk} 表）。
 */
@Data
public class RagChunkPo {

    /** 分块唯一主键 UUID。 */
    private UUID id;

    /** 所属文档业务标识（同文档重新入库时按此覆盖）。 */
    private String docId;

    /** 所属文档标题。 */
    private String docTitle;

    /** 分块在原文档中的顺序编号（从 0 开始）。 */
    private int chunkIndex;

    /** 切片正文内容。 */
    private String content;

    /** 归一化语义向量 JSON 数组（生产切换 pgvector 时对应 vector(N) 列）。 */
    private String embeddingJson;

    /** 本分块估算 Token 数。 */
    private int tokenCount;

    /** 入库时间。 */
    private OffsetDateTime createdAt;
}
