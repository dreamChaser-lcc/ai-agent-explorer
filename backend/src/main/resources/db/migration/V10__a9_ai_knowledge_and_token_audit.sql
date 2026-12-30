-- ============================================================
-- V10：A9 AI + Java Agent 生产化加分项
--   1. a9_rag_chunk       —— 混合检索 RAG 知识分块表（滑动窗口分块 + 向量存储）
--      注：为兼容本地标准 postgres:16-alpine 与 H2 单测，此处使用 TEXT 存储归一化向量数组；
--          生产切换 pgvector 扩展时，仅需将其升级为 embedding vector(1536) 并建 HNSW 索引。
--   2. a9_llm_token_audit —— LLM Token 用量、成本估算与配额限流审计表
-- ============================================================
CREATE TABLE IF NOT EXISTS a9_rag_chunk (
    id             UUID         PRIMARY KEY,
    doc_id         VARCHAR(64)  NOT NULL,
    doc_title      VARCHAR(200) NOT NULL,
    chunk_index    INT          NOT NULL,
    content        TEXT         NOT NULL,
    embedding_json TEXT         NOT NULL,
    token_count    INT          NOT NULL,
    created_at     TIMESTAMP WITH TIME ZONE NOT NULL
);

CREATE UNIQUE INDEX IF NOT EXISTS uk_a9_rag_chunk_doc_idx ON a9_rag_chunk (doc_id, chunk_index);
CREATE INDEX IF NOT EXISTS idx_a9_rag_chunk_created_at ON a9_rag_chunk (created_at);

CREATE TABLE IF NOT EXISTS a9_llm_token_audit (
    id                 UUID             PRIMARY KEY,
    user_id            VARCHAR(64)      NOT NULL,
    trace_id           VARCHAR(64)      NULL,
    requested_model    VARCHAR(64)      NOT NULL,
    actual_model       VARCHAR(64)      NOT NULL,
    degraded           BOOLEAN          NOT NULL DEFAULT FALSE,
    prompt_tokens      INT              NOT NULL,
    completion_tokens  INT              NOT NULL,
    total_tokens       INT              NOT NULL,
    estimated_cost_usd DOUBLE PRECISION NOT NULL,
    status             VARCHAR(32)      NOT NULL,
    created_at         TIMESTAMP WITH TIME ZONE NOT NULL
);

CREATE INDEX IF NOT EXISTS idx_a9_token_audit_user_created ON a9_llm_token_audit (user_id, created_at);
